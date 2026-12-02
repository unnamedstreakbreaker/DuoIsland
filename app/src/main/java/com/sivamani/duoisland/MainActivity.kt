package com.sivamani.duoisland

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF0A84FF))) { SettingsScreen() }
        }
        handleDemo(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDemo(intent)
    }

    /** Debug builds only: `am start ... --es demo media` drives the island for screenshots. */
    private fun handleDemo(intent: Intent?) {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val demo = intent?.getStringExtra("demo") ?: return
        if (!debuggable) return
        Demo.apply(demo, 60_000)
        if (intent.getBooleanExtra("background", false)) moveTaskToBack(true)
    }
}

object Demo {
    private val art: Bitmap by lazy {
        val b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint().apply {
            shader = LinearGradient(0f, 0f, 160f, 160f, 0xFFFF375F.toInt(), 0xFF5E5CE6.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, 160f, 160f, p)
        b
    }

    fun media(playing: Boolean = true) = MediaInfo(
        title = "Midnight Drive", artist = "Duo Island Demo", art = art, accent = 0xFFFF6482.toInt(),
        isPlaying = playing, durationMs = 214_000, positionMs = 71_000,
        positionUpdatedAt = SystemClock.elapsedRealtime(), speed = 1f,
    )

    fun apply(name: String, ms: Long) {
        IslandBus.demoPinned = name.startsWith("media")
        IslandBus.setCall(null); IslandBus.setMedia(null, fromDemo = true); IslandBus.dismissTransient()
        when (name) {
            "media" -> IslandBus.setMedia(media(), fromDemo = true)
            "media_expanded" -> { IslandBus.setMedia(media(), fromDemo = true); IslandBus.setExpanded(true) }
            "call" -> IslandBus.setCall(CallInfo("Amma", System.currentTimeMillis() - 83_000, false, null))
            "call_expanded" -> {
                IslandBus.setCall(CallInfo("Amma", System.currentTimeMillis() - 83_000, false, null)); IslandBus.setExpanded(true)
            }
            "banner" -> IslandBus.showTransient(
                IslandContent.Banner(BannerInfo(System.nanoTime(), null, "Team standup", "Moved to 10:30 — same Teams link", null)), ms,
            )
            "charging" -> IslandBus.showTransient(IslandContent.Charging(82), ms)
            else -> Unit // "idle"
        }
    }
}

private fun isAccessibilityOn(ctx: Context): Boolean {
    val me = ComponentName(ctx, IslandAccessibilityService::class.java)
    val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
}

@Composable
private fun SettingsScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val listenerOn = remember(tick) { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }
    val a11yOn = remember(tick) { isAccessibilityOn(ctx) }
    val prefs by Prefs.state.collectAsState()
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text("Duo Island", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text(
            "Private build · no internet permission · nothing leaves this phone",
            color = Color(0xFF8E8E93), fontSize = 13.sp,
        )
        Spacer(Modifier.height(18.dp))
        PreviewCard()
        Spacer(Modifier.height(18.dp))

        Section("Setup") {
            StepRow(
                "1. Notification access", "Media, calls and alerts for the island", listenerOn,
            ) { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            StepRow(
                "2. Accessibility service", "Draws the island over the status bar. Cannot read your screen.", a11yOn,
            ) { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            Text(
                "Greyed out? Open App info → ⋮ → Allow restricted settings, then try again.",
                color = Color(0xFF8E8E93), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
            )
            OutlinedButton(
                onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                    )
                },
                modifier = Modifier.padding(top = 6.dp),
            ) { Text("Open App info") }
        }

        Section("Look") {
            Toggle("Show idle pill (off = just the camera)", prefs.showIdle) { v -> Prefs.update { it.copy(showIdle = v) } }
            Toggle("Hide in fullscreen & landscape", prefs.hideInFullscreen) { v -> Prefs.update { it.copy(hideInFullscreen = v) } }
            Toggle("Show notification alerts in island", prefs.showAlerts) { v -> Prefs.update { it.copy(showAlerts = v) } }
            Toggle("Hide alert content on lock screen", prefs.privateOnLock) { v -> Prefs.update { it.copy(privateOnLock = v) } }
            SliderRow("Size", prefs.scale, 0.8f..1.3f, "%.2fx") { v -> Prefs.update { it.copy(scale = v) } }
            SliderRow("Nudge left / right", prefs.xOffsetDp, -40f..40f, "%.0f dp") { v -> Prefs.update { it.copy(xOffsetDp = v) } }
            SliderRow("Nudge up / down", prefs.yOffsetDp, -20f..20f, "%.0f dp") { v -> Prefs.update { it.copy(yOffsetDp = v) } }
            SliderRow("Alert duration", prefs.bannerSeconds, 2f..8f, "%.0f s") { v -> Prefs.update { it.copy(bannerSeconds = v) } }
        }

        Section("Try it on the real island") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TestButton("Alert") { Demo.apply("banner", (prefs.bannerSeconds * 1000).toLong()) }
                TestButton("Charging") { Demo.apply("charging", 3_000) }
                TestButton("Call") {
                    Demo.apply("call", 0)
                    scope.launch { delay(8_000); IslandBus.setCall(null) }
                }
            }
            Text(
                "For music, just play something in Spotify / YT Music — tap the island to expand it.",
                color = Color(0xFF8E8E93), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(40.dp))
    }
}

/** In-app preview that cycles through every island state — works before any permission is granted. */
@Composable
private fun PreviewCard() {
    val states = remember {
        listOf(
            IslandUiState(IslandContent.Idle),
            IslandUiState(IslandContent.Media(Demo.media())),
            IslandUiState(IslandContent.Media(Demo.media()), expanded = true),
            IslandUiState(IslandContent.Banner(BannerInfo(1, null, "Team standup", "Moved to 10:30 — same Teams link", null))),
            IslandUiState(IslandContent.Call(CallInfo("Amma", System.currentTimeMillis() - 83_000, false, null))),
            IslandUiState(IslandContent.Charging(82)),
        )
    }
    var i by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    LaunchedEffect(paused) {
        while (!paused) {
            delay(2_200); i = (i + 1) % states.size
        }
    }
    val prefs by Prefs.state.collectAsState()
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF1C1C1E)),
    ) {
        val d = LocalDensity.current.density
        val wPx = constraints.maxWidth
        // Pretend the preview card is a phone screen with the camera at top-centre.
        val geo = Geometry(
            widthPx = wPx, heightPx = constraints.maxHeight, density = d,
            cameraX = wPx / 2, cameraY = (22 * d).toInt(), cutoutWDp = 11f, cutoutHDp = 11f, statusBarDp = 34f,
        )
        IslandPill(states[i], geo, prefs.copy(xOffsetDp = 0f, yOffsetDp = 0f), false, false) { a ->
            if (a == IslandAction.Tap) paused = !paused
        }
        Text(
            if (paused) "Paused — tap the island to resume" else "Live preview — tap the island to pause",
            color = Color(0xFF8E8E93), fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title.uppercase(), color = Color(0xFF8E8E93), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1C1C1E)).padding(16.dp),
    ) { content() }
}

@Composable
private fun StepRow(title: String, sub: String, done: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Color(0xFF8E8E93), fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        if (done) {
            Text("On ✓", color = Color(0xFF30D158), fontWeight = FontWeight.SemiBold)
        } else {
            Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0A84FF))) { Text("Turn on") }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF30D158)))
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, fmt: String, onChange: (Float) -> Unit) {
    Column(Modifier.padding(top = 6.dp)) {
        Row {
            Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(fmt.format(value), color = Color(0xFF8E8E93), fontSize = 13.sp)
        }
        Slider(value, onChange, valueRange = range)
    }
}

@Composable
private fun TestButton(label: String, onClick: () -> Unit) {
    Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2C2E))) {
        Text(label, color = Color.White)
    }
}
