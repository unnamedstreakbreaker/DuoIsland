package com.sivamani.duoisland

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import kotlin.math.sin

private val IosGreen = Color(0xFF30D158)
private val IosGray = Color(0xFF8E8E93)
private val TrackGray = Color(0xFF3A3A3C)

/*
 * iOS-matched springs. SwiftUI spring(response, dampingFraction) → stiffness = (2π/response)², ratio = damping.
 * Expand ≈ response 0.45 s, damping 0.76 (soft, small overshoot). Collapse ≈ 0.38 s, damping 0.9.
 */
private val ExpandSpring = spring<Dp>(dampingRatio = 0.76f, stiffness = 195f, visibilityThreshold = 0.2.dp)
private val CollapseSpring = spring<Dp>(dampingRatio = 0.9f, stiffness = 275f, visibilityThreshold = 0.2.dp)

@Composable
fun IslandHost(
    geometry: StateFlow<Geometry>,
    statusBarVisible: StateFlow<Boolean>,
    onAction: (IslandAction) -> Unit,
) {
    val state by IslandBus.state.collectAsState()
    val geo by geometry.collectAsState()
    val prefs by Prefs.state.collectAsState()
    val barVisible by statusBarVisible.collectAsState()
    val pressed by IslandTouch.pressed.collectAsState()
    val hidden = prefs.hideInFullscreen && (geo.landscape || !barVisible)
    IslandPill(state, geo, prefs, hidden, pressed, onAction)
}

/**
 * Draws the island at the camera position inside a window that never changes size.
 * Size, corner and position are read only in the layout/draw phases, so animating never recomposes.
 */
@Composable
fun IslandPill(
    state: IslandUiState,
    geo: Geometry,
    prefs: IslandPrefs,
    forceHidden: Boolean,
    externalPress: Boolean,
    onAction: (IslandAction) -> Unit,
) {
    val m = remember(geo, prefs) { IslandSpec.metrics(geo, prefs) }
    val target = IslandSpec.size(state, m)

    val previous = remember { arrayOf(target) }
    val spec = remember(target) {
        val growing = target.height > previous[0].height || target.width > previous[0].width
        previous[0] = target
        if (growing) ExpandSpring else CollapseSpring
    }
    val wState = animateDpAsState(target.width, spec, label = "w")
    val hState = animateDpAsState(target.height, spec, label = "h")
    val rState = animateDpAsState(IslandSpec.corner(target, m), spec, label = "r")
    val alphaState = animateFloatAsState(if (forceHidden) 0f else 1f, tween(200), label = "a")
    val pressState = animateFloatAsState(
        if (externalPress) 0.94f else 1f, spring(dampingRatio = 0.6f, stiffness = 600f), label = "p",
    )
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(state.expanded) {
        if (state.expanded) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val tapOutside = state.expanded || state.content is IslandContent.Banner
    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (tapOutside) Modifier.pointerInput(state.content.key) {
                    detectTapGestures { onAction(IslandAction.Outside) }
                } else Modifier,
            ),
    ) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val w = wState.value.roundToPx()
                    val h = hState.value.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(w, h))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val bar = m.bar.roundToPx()
                        val cx = geo.cameraX + (prefs.xOffsetDp * density).roundToInt()
                        val cy = geo.cameraY + (prefs.yOffsetDp * density).roundToInt()
                        // Small shapes stay centred on the camera; bigger ones grow downward from the bar.
                        val top = if (h <= bar) cy - h / 2 else cy - bar / 2
                        val margin = 8.dp.roundToPx()
                        val left = (cx - w / 2).coerceIn(margin, maxOf(margin, constraints.maxWidth - w - margin))
                        placeable.place(left, top)
                    }
                }
                .graphicsLayer {
                    val hide = alphaState.value
                    val s = pressState.value * (0.8f + 0.2f * hide)
                    alpha = hide
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    shape = RoundedCornerShape(minOf(rState.value.toPx(), hState.value.toPx() / 2f))
                    clip = true
                }
                .background(Color.Black)
                .pointerInput(state.content.key) {
                    detectTapGestures(
                        onTap = { onAction(IslandAction.Tap) },
                        onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAction(IslandAction.LongPress)
                        },
                    )
                }
                .pointerInput(state.content.key) {
                    var dy = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dy = 0f },
                        onDragEnd = { if (dy < -20.dp.toPx()) onAction(IslandAction.SwipeUp) },
                    ) { _, delta -> dy += delta }
                },
        ) {
            AnimatedContent(
                targetState = state,
                contentKey = { it.content.key + if (it.expanded) "+x" else "" },
                transitionSpec = {
                    (fadeIn(tween(200, delayMillis = 70)) + scaleIn(tween(300, easing = FastOutSlowInEasing), initialScale = 0.9f))
                        .togetherWith(fadeOut(tween(90)) + scaleOut(tween(150), targetScale = 0.94f))
                },
                contentAlignment = Alignment.TopCenter,
                label = "content",
            ) { s ->
                // Laid out at its final size so nothing reflows while the pill springs.
                Box(Modifier.requiredSize(IslandSpec.size(s, m)), contentAlignment = Alignment.Center) {
                    when (val c = s.content) {
                        IslandContent.Idle -> Unit
                        is IslandContent.Media ->
                            if (s.expanded) MediaExpanded(c.info, onAction) else MediaCompact(c.info, m.bar)
                        is IslandContent.Call -> if (s.expanded) CallExpanded(c.info) else CallCompact(c.info, m.bar)
                        is IslandContent.Banner -> BannerView(c.info)
                        is IslandContent.Charging -> ChargingCompact(c.level, m.bar)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ media

@Composable
private fun MediaCompact(info: MediaInfo, bar: Dp) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = bar * 0.18f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(info.art, bar - 9.dp, (bar - 9.dp) * 0.28f)
        Spacer(Modifier.weight(1f)) // camera sits in the middle
        Waveform(Color(info.accent), info.isPlaying, Modifier.size(width = bar * 0.8f, height = bar * 0.45f))
    }
}

@Composable
private fun MediaExpanded(info: MediaInfo, onAction: (IslandAction) -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(info.art, 50.dp, 12.dp, Modifier.clickable { onAction(IslandAction.OpenMediaApp) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(info.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(info.artist, color = IosGray, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Waveform(Color(info.accent), info.isPlaying, Modifier.size(width = 26.dp, height = 16.dp))
        }
        Spacer(Modifier.height(14.dp))
        Progress(info)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(44.dp, { onAction(IslandAction.Previous) }) { SkipGlyph(forward = false) }
            RoundButton(52.dp, { onAction(IslandAction.PlayPause) }) {
                if (info.isPlaying) PauseGlyph(24.dp) else PlayGlyph(24.dp)
            }
            RoundButton(44.dp, { onAction(IslandAction.Next) }) { SkipGlyph(forward = true) }
        }
    }
}

@Composable
private fun Progress(info: MediaInfo) {
    val now by produceState(SystemClock.elapsedRealtime(), info) {
        while (true) {
            value = SystemClock.elapsedRealtime(); delay(1000)
        }
    }
    val pos = info.livePosition(now)
    val frac = if (info.durationMs > 0) (pos.toFloat() / info.durationMs).coerceIn(0f, 1f) else 0f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(fmt(pos), color = IosGray, fontSize = 11.sp)
        Canvas(Modifier.weight(1f).padding(horizontal = 8.dp).height(5.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(TrackGray, cornerRadius = r)
            drawRoundRect(Color.White, size = Size(size.width * frac, size.height), cornerRadius = r)
        }
        Text(if (info.durationMs > 0) "-" + fmt(info.durationMs - pos) else "", color = IosGray, fontSize = 11.sp)
    }
}

/** Five bars drawn in one Canvas; the phase is read in the draw phase, so there's no recomposition per frame. */
@Composable
private fun Waveform(color: Color, playing: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "wave")
    val phase = t.animateFloat(
        0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val amp = animateFloatAsState(if (playing) 1f else 0f, tween(250), label = "amp")
    Canvas(modifier) {
        val n = 5
        val gap = size.width / (n * 2 - 1)
        val minH = size.height * 0.2f
        for (i in 0 until n) {
            val wave = (sin(phase.value * (1f + i * 0.37f) + i * 1.3f) + 1f) / 2f
            val h = minH + (size.height - minH) * wave * amp.value
            drawRoundRect(color, Offset(i * gap * 2, (size.height - h) / 2), Size(gap, h), CornerRadius(gap / 2))
        }
    }
}

@Composable
private fun Art(art: Bitmap?, size: Dp, radius: Dp, modifier: Modifier = Modifier) {
    val m = modifier.size(size).clip(RoundedCornerShape(radius))
    if (art != null) {
        val img = remember(art) { art.asImageBitmap() }
        Image(img, null, m, contentScale = ContentScale.Crop)
    } else {
        Box(m.background(Color(0xFF2C2C2E)), contentAlignment = Alignment.Center) {
            Text("♪", color = Color.White, fontSize = (size.value * 0.5f).sp)
        }
    }
}

// ------------------------------------------------------------------ call

@Composable
private fun CallCompact(info: CallInfo, bar: Dp) {
    Row(Modifier.fillMaxSize().padding(horizontal = bar * 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Call, null, tint = IosGreen, modifier = Modifier.size(bar * 0.55f))
        Spacer(Modifier.weight(1f))
        Text(
            if (info.incoming) "Incoming" else callTimer(info.startedAt),
            color = IosGreen, fontSize = (bar.value * 0.45f).sp, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CallExpanded(info: CallInfo) {
    Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(IosGreen), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Call, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(info.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (info.incoming) "Incoming call" else callTimer(info.startedAt), color = IosGray, fontSize = 13.sp)
        }
        Text("Open", color = IosGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun callTimer(startedAt: Long?): String {
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis(); delay(1000)
        }
    }
    return if (startedAt == null || startedAt <= 0) "0:00" else fmt(now - startedAt)
}

// ------------------------------------------------------------------ banner & charging

@Composable
private fun BannerView(info: BannerInfo) {
    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(info.appIcon, 42.dp, 11.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(info.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (info.text.isNotBlank()) {
                Text(info.text, color = Color(0xFFD1D1D6), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text("now", color = IosGray, fontSize = 12.sp)
    }
}

@Composable
private fun ChargingCompact(level: Int, bar: Dp) {
    Row(Modifier.fillMaxSize().padding(horizontal = bar * 0.35f), verticalAlignment = Alignment.CenterVertically) {
        BoltGlyph(IosGreen, bar * 0.5f)
        Spacer(Modifier.weight(1f))
        Text("$level%", color = IosGreen, fontSize = (bar.value * 0.45f).sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(5.dp))
        BatteryRing(level, IosGreen, bar * 0.5f)
    }
}

// ------------------------------------------------------------------ glyphs

@Composable
private fun RoundButton(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun PlayGlyph(size: Dp) = Canvas(Modifier.size(size)) {
    val w = this.size.width
    val hh = this.size.height
    drawPath(Path().apply { moveTo(w * 0.22f, 0f); lineTo(w, hh / 2f); lineTo(w * 0.22f, hh); close() }, Color.White)
}

@Composable
private fun PauseGlyph(size: Dp) = Canvas(Modifier.size(size)) {
    val bw = this.size.width * 0.28f
    val r = CornerRadius(bw / 3f)
    drawRoundRect(Color.White, Offset(this.size.width * 0.12f, 0f), Size(bw, this.size.height), r)
    drawRoundRect(Color.White, Offset(this.size.width * 0.60f, 0f), Size(bw, this.size.height), r)
}

@Composable
private fun SkipGlyph(forward: Boolean) = Canvas(Modifier.size(width = 26.dp, height = 16.dp)) {
    val w = size.width
    val hh = size.height
    fun tri(x0: Float, x1: Float) = Path().apply { moveTo(x0, 0f); lineTo(x1, hh / 2f); lineTo(x0, hh); close() }
    if (forward) {
        drawPath(tri(0f, w / 2f), Color.White); drawPath(tri(w / 2f, w), Color.White)
    } else {
        drawPath(tri(w / 2f, 0f), Color.White); drawPath(tri(w, w / 2f), Color.White)
    }
}

@Composable
private fun BoltGlyph(color: Color, size: Dp) = Canvas(Modifier.size(size)) {
    val w = this.size.width
    val hh = this.size.height
    val p = Path().apply {
        moveTo(w * 0.62f, 0f); lineTo(w * 0.12f, hh * 0.58f); lineTo(w * 0.48f, hh * 0.58f)
        lineTo(w * 0.38f, hh); lineTo(w * 0.88f, hh * 0.42f); lineTo(w * 0.52f, hh * 0.42f); close()
    }
    drawPath(p, color)
}

@Composable
private fun BatteryRing(level: Int, color: Color, size: Dp) = Canvas(Modifier.size(size)) {
    val s = this.size.width * 0.16f
    val arc = Size(this.size.width - s, this.size.height - s)
    drawArc(TrackGray, 0f, 360f, false, Offset(s / 2, s / 2), arc, style = Stroke(s))
    drawArc(color, -90f, 360f * level.coerceIn(0, 100) / 100f, false, Offset(s / 2, s / 2), arc, style = Stroke(s, cap = StrokeCap.Round))
}

private fun fmt(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
