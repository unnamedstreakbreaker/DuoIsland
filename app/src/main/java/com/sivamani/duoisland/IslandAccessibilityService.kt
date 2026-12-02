package com.sivamani.duoisland

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed interface IslandAction {
    data object Tap : IslandAction
    data object LongPress : IslandAction
    data object SwipeUp : IslandAction
    data object Outside : IslandAction
    data object PlayPause : IslandAction
    data object Next : IslandAction
    data object Previous : IslandAction
    data object OpenMediaApp : IslandAction
}

/** Press state from the touch-catcher window, so the drawn pill can "squish" like iOS. */
object IslandTouch {
    val pressed = MutableStateFlow(false)
}

/**
 * Two windows:
 *  - render window: full width, fixed height, never resized while animating (resizing is what caused stutter).
 *    It only takes touches while the island is expanded or showing an alert.
 *  - catcher window: a small invisible window exactly over the compact pill, so the status bar
 *    around it stays usable.
 */
class IslandAccessibilityService : AccessibilityService() {

    private val scope = MainScope()
    private lateinit var wm: WindowManager
    private val owner = OverlayLifecycleOwner()
    private var renderRoot: OverlayRoot? = null
    private var renderLp: WindowManager.LayoutParams? = null
    private var catcher: View? = null
    private var catcherLp: WindowManager.LayoutParams? = null
    private val geometry = MutableStateFlow(Geometry())
    // Fullscreen detection via overlay insets is unverified on Samsung, so it stays logged-only for now.
    private val statusBarVisible = MutableStateFlow(true)
    private var rawStatusBarVisible = true

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_POWER_CONNECTED) {
                val level = getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                IslandBus.showTransient(IslandContent.Charging(level), 3_000)
            }
        }
    }

    private val demoReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            android.util.Log.d("DuoIsland", "demo ${intent.getStringExtra("demo")}")
            intent.getStringExtra("demo")?.let { Demo.apply(it, 60_000) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        android.util.Log.d("DuoIsland", "service connected")
        Prefs.init(this)
        wm = getSystemService(WindowManager::class.java)
        geometry.value = measureGeometry()
        owner.start()
        attachRenderWindow()
        attachCatcherWindow()
        ContextCompat.registerReceiver(
            this, powerReceiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Debug builds only: lets the CI script drive demo states with `am broadcast`. Never in release.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            ContextCompat.registerReceiver(
                this, demoReceiver, IntentFilter("com.sivamani.duoisland.DEMO"), ContextCompat.RECEIVER_EXPORTED,
            )
        }
        scope.launch {
            combine(IslandBus.state, geometry, Prefs.state, statusBarVisible) { s, g, p, bar ->
                Snapshot(s, g, p, bar)
            }.collect { applyWindows(it) }
        }
    }

    private data class Snapshot(val s: IslandUiState, val g: Geometry, val p: IslandPrefs, val barVisible: Boolean)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Fold / unfold / rotate: re-find the camera. Metrics settle a moment after the change.
        geometry.value = measureGeometry()
        scope.launch {
            delay(300); geometry.value = measureGeometry()
            delay(500); geometry.value = measureGeometry()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(powerReceiver) }
        runCatching { unregisterReceiver(demoReceiver) }
        renderRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        catcher?.let { runCatching { wm.removeViewImmediate(it) } }
        renderRoot = null
        catcher = null
        owner.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- windows

    private fun baseFlags() =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

    private fun overlayParams(w: Int, h: Int, extraFlags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        baseFlags() or extraFlags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
    }

    private fun attachRenderWindow() {
        val compose = ComposeView(this).apply {
            setContent { IslandHost(geometry, statusBarVisible, ::handle) }
        }
        val root = OverlayRoot(this) { handle(IslandAction.Outside) }
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        root.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Fullscreen detection: when an app hides the status bar, hide the island too.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val visible = insets.isVisible(WindowInsets.Type.statusBars())
            android.util.Log.d("DuoIsland", "insets statusBarVisible=$visible")
            rawStatusBarVisible = visible
            v.onApplyWindowInsets(insets)
        }
        val g = geometry.value
        val lp = overlayParams(
            g.widthPx, IslandSpec.windowHeightPx(g),
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        ).apply { title = "DuoIsland" }
        renderLp = lp
        wm.addView(root, lp)
        renderRoot = root
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachCatcherWindow() {
        val view = View(this)
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                handle(IslandAction.Tap); return true
            }
            override fun onLongPress(e: MotionEvent) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                handle(IslandAction.LongPress)
            }
        })
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> IslandTouch.pressed.value = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> IslandTouch.pressed.value = false
            }
            detector.onTouchEvent(ev)
        }
        val lp = overlayParams(1, 1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { title = "DuoIslandTouch" }
        catcherLp = lp
        wm.addView(view, lp)
        catcher = view
    }

    private fun applyWindows(snap: Snapshot) {
        val (s, g, p, barVisible) = snap
        android.util.Log.d("DuoIsland", "apply content=${s.content.key} expanded=${s.expanded} geo=$g bar=$barVisible")
        val hidden = p.hideInFullscreen && (g.landscape || !barVisible)

        // Render window: only size changes with the screen (fold/unfold), never with the animation.
        renderLp?.let { lp ->
            val w = g.widthPx
            val h = IslandSpec.windowHeightPx(g)
            val touchable = !hidden && (s.expanded || s.content is IslandContent.Banner)
            val flags = setTouchable(lp.flags, touchable)
            if (lp.width != w || lp.height != h || lp.flags != flags) {
                lp.width = w; lp.height = h; lp.x = 0; lp.y = 0; lp.flags = flags
                renderRoot?.let { runCatching { wm.updateViewLayout(it, lp) } }
            }
        }

        // Catcher: sits exactly on the compact pill.
        catcherLp?.let { lp ->
            val m = IslandSpec.metrics(g, p)
            val pad = (6 * g.density).roundToInt()
            val w = (m.compactW.value * g.density).roundToInt() + pad * 2
            val h = (m.bar.value * g.density).roundToInt() + pad * 2
            val cx = g.cameraX + (p.xOffsetDp * g.density).roundToInt()
            val cy = g.cameraY + (p.yOffsetDp * g.density).roundToInt()
            val touchable = !hidden && IslandSpec.isCompact(s)
            val flags = setTouchable(lp.flags, touchable)
            val x = (cx - w / 2).coerceAtLeast(0)
            val y = (cy - h / 2).coerceAtLeast(0)
            if (lp.width != w || lp.height != h || lp.x != x || lp.y != y || lp.flags != flags) {
                lp.width = w; lp.height = h; lp.x = x; lp.y = y; lp.flags = flags
                catcher?.let { runCatching { wm.updateViewLayout(it, lp) } }
            }
            if (!touchable) IslandTouch.pressed.value = false
        }
    }

    private fun setTouchable(flags: Int, touchable: Boolean) =
        if (touchable) flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

    private fun measureGeometry(): Geometry = runCatching {
        val m = wm.currentWindowMetrics
        val b = m.bounds
        val density = resources.displayMetrics.density
        val insets = m.windowInsets
        val rect = insets.displayCutout?.boundingRects
            ?.filter { it.top < b.height() / 4 && it.width() < b.width() / 2 }
            ?.minByOrNull { it.top }
        val statusBarPx = insets.getInsets(WindowInsets.Type.statusBars()).top
        val sbDp = if (statusBarPx > 0) statusBarPx / density else 32f
        Geometry(
            widthPx = b.width(),
            heightPx = b.height(),
            density = density,
            cameraX = rect?.centerX() ?: (b.width() / 2),
            cameraY = rect?.centerY() ?: (sbDp * density / 2).roundToInt(),
            cutoutWDp = (rect?.width() ?: 0) / density,
            cutoutHDp = (rect?.height() ?: 0) / density,
            statusBarDp = sbDp,
            landscape = b.width() > b.height(),
        )
    }.getOrElse {
        val dm = resources.displayMetrics
        Geometry(
            widthPx = dm.widthPixels, heightPx = dm.heightPixels, density = dm.density,
            cameraX = dm.widthPixels / 2, cameraY = (16 * dm.density).roundToInt(),
            landscape = dm.widthPixels > dm.heightPixels,
        )
    }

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
            IslandAction.SwipeUp, IslandAction.Outside -> when {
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

/** Collapses the expanded island when you touch anywhere outside the render window. */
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
