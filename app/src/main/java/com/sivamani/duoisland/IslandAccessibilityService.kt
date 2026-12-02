package com.sivamani.duoisland

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

data class Geometry(
    val widthPx: Int = 1080,
    val heightPx: Int = 2400,
    val density: Float = 2.625f,
    val cameraX: Int = 540,
    val cameraY: Int = 40,
    val landscape: Boolean = false,
) {
    val widthDp: Float get() = widthPx / density
}

sealed interface IslandAction {
    data object Tap : IslandAction
    data object LongPress : IslandAction
    data object SwipeUp : IslandAction
    data object PlayPause : IslandAction
    data object Next : IslandAction
    data object Previous : IslandAction
    data object OpenMediaApp : IslandAction
}

/**
 * Hosts the island in a TYPE_ACCESSIBILITY_OVERLAY window that sits on top of the status bar,
 * centred on the punch-hole camera of whichever screen (cover or inner) is active.
 */
class IslandAccessibilityService : AccessibilityService() {

    private val scope = MainScope()
    private lateinit var wm: WindowManager
    private val owner = OverlayLifecycleOwner()
    private var root: OverlayRoot? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shrinkJob: Job? = null
    private val geometry = MutableStateFlow(Geometry())
    private var maxRefreshHz = 120f

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_POWER_CONNECTED) {
                val level = getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                IslandBus.showTransient(IslandContent.Charging(level), 3_000)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.init(this)
        wm = getSystemService(WindowManager::class.java)
        geometry.value = measureGeometry()
        maxRefreshHz = runCatching {
            getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
                .supportedModes.maxOf { it.refreshRate }
        }.getOrDefault(120f)
        owner.start()
        attachOverlay()
        ContextCompat.registerReceiver(
            this, powerReceiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            combine(IslandBus.state, geometry, Prefs.state) { s, g, p -> Triple(s, g, p) }
                .collect { (s, g, p) -> layout(s, g, p) }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Fold / unfold / rotate: re-find the camera. Metrics settle a moment after the change.
        geometry.value = measureGeometry()
        scope.launch { delay(350); geometry.value = measureGeometry() }
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(powerReceiver) }
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        owner.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- window

    private fun attachOverlay() {
        val compose = ComposeView(this).apply {
            setContent { IslandHost(geometry, ::handle) }
        }
        val r = OverlayRoot(this) {
            if (IslandBus.state.value.expanded) IslandBus.setExpanded(false)
        }
        r.setViewTreeLifecycleOwner(owner)
        r.setViewTreeSavedStateRegistryOwner(owner)
        r.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val g = geometry.value
        val params = WindowManager.LayoutParams(
            px(IslandSpec.IDLE.width + IslandSpec.SIDE_MARGIN * 2, g),
            px(IslandSpec.IDLE.height + IslandSpec.BOTTOM_MARGIN, g),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "DuoIsland"
        }
        lp = params
        wm.addView(r, params)
        root = r
    }

    /**
     * Window grows instantly (so the spring animation is never clipped) and shrinks only after
     * the collapse animation has settled — that's what keeps it buttery.
     */
    private fun layout(s: IslandUiState, g: Geometry, p: IslandPrefs) {
        val params = lp ?: return
        val hidden = (p.hideInLandscape && g.landscape) || (s.content is IslandContent.Idle && !p.showIdle)
        val size = IslandSpec.size(s, g.widthDp.dp, p.scale)
        val wantW = px(size.width + IslandSpec.SIDE_MARGIN * 2, g)
        val wantH = px(size.height + IslandSpec.BOTTOM_MARGIN, g)
        val touchable = !hidden && s.content !is IslandContent.Idle

        shrinkJob?.cancel()
        val growW = max(params.width, wantW)
        val growH = max(params.height, wantH)
        // Run at the panel's top refresh rate (120 Hz on Fold7) only while the island is moving.
        params.preferredRefreshRate = maxRefreshHz
        place(params, growW, growH, g, p, touchable)
        shrinkJob = scope.launch {
            delay(IslandSpec.SETTLE_MS)
            params.preferredRefreshRate = 0f // back to system default (adaptive) to save battery
            place(params, wantW, wantH, g, p, touchable)
        }
    }

    private fun place(params: WindowManager.LayoutParams, w: Int, h: Int, g: Geometry, p: IslandPrefs, touchable: Boolean) {
        val centerX = g.cameraX + (p.xOffsetDp * g.density).roundToInt()
        val idleHalf = (IslandSpec.IDLE.height.value * p.scale * g.density / 2f).roundToInt()
        params.width = w
        params.height = h
        params.x = (centerX - w / 2).coerceIn(0, max(0, g.widthPx - w))
        params.y = (g.cameraY - idleHalf + (p.yOffsetDp * g.density).roundToInt()).coerceAtLeast(0)
        params.flags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        root?.let { if (it.isAttachedToWindow) runCatching { wm.updateViewLayout(it, params) } }
    }

    private fun measureGeometry(): Geometry = runCatching {
        val m = wm.currentWindowMetrics
        val b = m.bounds
        val density = resources.displayMetrics.density
        val insets = m.windowInsets
        val rect = insets.displayCutout?.boundingRects
            ?.filter { it.top < b.height() / 4 && it.width() < b.width() / 2 }
            ?.minByOrNull { it.top }
        val statusBar = insets.getInsets(WindowInsets.Type.statusBars()).top
        Geometry(
            widthPx = b.width(),
            heightPx = b.height(),
            density = density,
            cameraX = rect?.centerX() ?: (b.width() / 2),
            cameraY = rect?.centerY() ?: if (statusBar > 0) statusBar / 2 else (20 * density).roundToInt(),
            landscape = b.width() > b.height(),
        )
    }.getOrElse {
        val dm = resources.displayMetrics
        Geometry(dm.widthPixels, dm.heightPixels, dm.density, dm.widthPixels / 2, (20 * dm.density).roundToInt(), dm.widthPixels > dm.heightPixels)
    }

    private fun px(dp: Dp, g: Geometry): Int = (dp.value * g.density).roundToInt()

    // ---------------------------------------------------------------- actions

    private fun handle(action: IslandAction) {
        val s = IslandBus.state.value
        val controller = IslandBus.mediaController
        when (action) {
            IslandAction.Tap -> when (val c = s.content) {
                is IslandContent.Banner -> {
                    send(c.info.intent); IslandBus.dismissTransient()
                }
                is IslandContent.Media -> IslandBus.toggleExpanded()
                is IslandContent.Call -> if (s.expanded) send(c.info.intent) else IslandBus.setExpanded(true)
                is IslandContent.Charging -> IslandBus.dismissTransient()
                IslandContent.Idle -> Unit
            }
            IslandAction.LongPress -> if (s.canExpand) IslandBus.setExpanded(true)
            IslandAction.SwipeUp -> when {
                s.expanded -> IslandBus.setExpanded(false)
                s.content is IslandContent.Banner || s.content is IslandContent.Charging -> IslandBus.dismissTransient()
            }
            IslandAction.PlayPause -> controller?.let {
                if (it.playbackState?.state == PlaybackState.STATE_PLAYING) it.transportControls.pause()
                else it.transportControls.play()
            }
            IslandAction.Next -> controller?.transportControls?.skipToNext()
            IslandAction.Previous -> controller?.transportControls?.skipToPrevious()
            IslandAction.OpenMediaApp -> {
                send(controller?.sessionActivity); IslandBus.setExpanded(false)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun send(pi: PendingIntent?) {
        pi ?: return
        runCatching {
            val opts: Bundle? = if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
            } else null
            pi.send(this, 0, null, null, null, null, opts)
        }
    }
}

/** Collapses the expanded island when you touch anywhere else. */
private class OverlayRoot(context: Context, private val onOutside: () -> Unit) : FrameLayout(context) {
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutside(); return false
        }
        return super.dispatchTouchEvent(ev)
    }
}

/** Compose needs a lifecycle + saved-state owner; a Service doesn't have one, so we provide it. */
private class OverlayLifecycleOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    fun start() {
        controller.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
