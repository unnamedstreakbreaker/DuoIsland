package com.sivamani.duoisland

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private val IosGreen = Color(0xFF30D158)
private val IosGray = Color(0xFF8E8E93)
private val TrackGray = Color(0xFF3A3A3C)

object IslandSpec {
    val IDLE = DpSize(120.dp, 36.dp)
    val COMPACT = DpSize(206.dp, 36.dp)
    val SIDE_MARGIN = 12.dp
    val BOTTOM_MARGIN = 24.dp
    const val SETTLE_MS = 650L
    private val MAX_WIDE = 400.dp

    fun size(s: IslandUiState, screenW: Dp, scale: Float): DpSize {
        val wide = minOf(screenW - SIDE_MARGIN * 2 - 8.dp, MAX_WIDE)
        val base = when (s.content) {
            IslandContent.Idle -> IDLE
            is IslandContent.Charging -> COMPACT
            is IslandContent.Media -> if (s.expanded) DpSize(wide, 184.dp) else COMPACT
            is IslandContent.Call -> if (s.expanded) DpSize(wide, 88.dp) else COMPACT
            is IslandContent.Banner -> DpSize(wide, 80.dp)
        }
        return if (base.height <= COMPACT.height) DpSize(base.width * scale, base.height * scale) else base
    }

    fun corner(size: DpSize): Dp = if (size.height <= 48.dp) size.height / 2 else 42.dp
}

/** iOS-like spring: quick, with a hint of overshoot, no wobble. */
private fun <T> islandSpring() = spring<T>(dampingRatio = 0.76f, stiffness = 340f)

@Composable
fun IslandHost(geometry: StateFlow<Geometry>, onAction: (IslandAction) -> Unit) {
    val state by IslandBus.state.collectAsState()
    val geo by geometry.collectAsState()
    val prefs by Prefs.state.collectAsState()
    IslandPill(state, geo.widthDp.dp, prefs, prefs.hideInLandscape && geo.landscape, onAction)
}

@Composable
fun IslandPill(
    state: IslandUiState,
    screenW: Dp,
    prefs: IslandPrefs,
    forceHidden: Boolean,
    onAction: (IslandAction) -> Unit,
) {
    val hidden = forceHidden || (state.content is IslandContent.Idle && !prefs.showIdle)
    val target = IslandSpec.size(state, screenW, prefs.scale)
    val w by animateDpAsState(target.width, islandSpring(), label = "w")
    val h by animateDpAsState(target.height, islandSpring(), label = "h")
    val corner by animateDpAsState(IslandSpec.corner(target), islandSpring(), label = "r")
    val shadow by animateDpAsState(if (target.height > 48.dp) 20.dp else 0.dp, tween(300), label = "s")
    val alpha by animateFloatAsState(if (hidden) 0f else 1f, tween(220), label = "a")
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        if (pressed) 0.95f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "p",
    )
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(minOf(corner, h / 2))

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .graphicsLayer {
                    this.alpha = alpha
                    scaleX = press * (if (hidden) 0.85f else 1f)
                    scaleY = press * (if (hidden) 0.85f else 1f)
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .size(w, h)
                .shadow(shadow, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = { onAction(IslandAction.Tap) },
                        onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAction(IslandAction.LongPress)
                        },
                    )
                }
                .pointerInput(Unit) {
                    var dy = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dy = 0f },
                        onDragEnd = { if (dy < -24.dp.toPx()) onAction(IslandAction.SwipeUp) },
                    ) { _, delta -> dy += delta }
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedContent(
                targetState = state,
                contentKey = { it.content.key + if (it.expanded) "+x" else "" },
                transitionSpec = {
                    (fadeIn(tween(220, delayMillis = 110)) +
                        scaleIn(tween(360, delayMillis = 50, easing = FastOutSlowInEasing), initialScale = 0.88f))
                        .togetherWith(fadeOut(tween(90)) + scaleOut(tween(160), targetScale = 0.92f))
                        .using(SizeTransform(clip = false))
                },
                contentAlignment = Alignment.TopCenter,
                label = "content",
            ) { s ->
                // Lay content out at its final size so it never reflows while the pill springs open.
                Box(Modifier.requiredSize(IslandSpec.size(s, screenW, prefs.scale))) {
                    when (val c = s.content) {
                        IslandContent.Idle -> Unit
                        is IslandContent.Media -> if (s.expanded) MediaExpanded(c.info, onAction) else MediaCompact(c.info)
                        is IslandContent.Call -> if (s.expanded) CallExpanded(c.info) else CallCompact(c.info)
                        is IslandContent.Banner -> BannerView(c.info)
                        is IslandContent.Charging -> ChargingCompact(c.level)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ media

@Composable
private fun MediaCompact(info: MediaInfo) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(info.art, 22.dp, 6.dp)
        Spacer(Modifier.weight(1f)) // camera lives in the middle
        Waveform(Color(info.accent), info.isPlaying, Modifier.padding(end = 4.dp))
    }
}

@Composable
private fun MediaExpanded(info: MediaInfo, onAction: (IslandAction) -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(info.art, 52.dp, 12.dp, Modifier.clickable { onAction(IslandAction.OpenMediaApp) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(info.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(info.artist, color = IosGray, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Waveform(Color(info.accent), info.isPlaying)
        }
        Spacer(Modifier.height(14.dp))
        Progress(info)
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(44.dp, { onAction(IslandAction.Previous) }) { SkipGlyph(forward = false) }
            RoundButton(52.dp, { onAction(IslandAction.PlayPause) }) {
                if (info.isPlaying) PauseGlyph(26.dp) else PlayGlyph(26.dp)
            }
            RoundButton(44.dp, { onAction(IslandAction.Next) }) { SkipGlyph(forward = true) }
        }
    }
}

@Composable
private fun Progress(info: MediaInfo) {
    val now by produceState(SystemClock.elapsedRealtime(), info) {
        while (true) {
            value = SystemClock.elapsedRealtime(); delay(500)
        }
    }
    val pos = info.livePosition(now)
    val frac = if (info.durationMs > 0) pos.toFloat() / info.durationMs else 0f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(fmt(pos), color = IosGray, fontSize = 11.sp)
        Box(
            Modifier.weight(1f).padding(horizontal = 8.dp).height(5.dp)
                .clip(RoundedCornerShape(50)).background(TrackGray),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0f, 1f)).background(Color.White))
        }
        Text(if (info.durationMs > 0) "-" + fmt(info.durationMs - pos) else "", color = IosGray, fontSize = 11.sp)
    }
}

@Composable
private fun Waveform(color: Color, playing: Boolean, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "wave")
    val offsets = intArrayOf(0, 160, 300, 90, 220)
    Row(
        modifier.height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        offsets.forEachIndexed { i, off ->
            val v by t.animateFloat(
                initialValue = 0.25f, targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(380 + i * 70, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(off),
                ),
                label = "bar$i",
            )
            val level by animateFloatAsState(if (playing) v else 0.22f, tween(120), label = "lvl$i")
            Box(Modifier.width(3.dp).fillMaxHeight(level).clip(RoundedCornerShape(50)).background(color))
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
private fun CallCompact(info: CallInfo) {
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        PhoneGlyph(IosGreen, 18.dp)
        Spacer(Modifier.weight(1f))
        Text(
            if (info.incoming) "Incoming" else callTimer(info.startedAt),
            color = IosGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CallExpanded(info: CallInfo) {
    Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(IosGreen), contentAlignment = Alignment.Center) {
            PhoneGlyph(Color.White, 24.dp)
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
        Art(info.appIcon, 44.dp, 12.dp)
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
private fun ChargingCompact(level: Int) {
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BoltGlyph(IosGreen, 16.dp)
        Spacer(Modifier.weight(1f))
        Text("$level%", color = IosGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        BatteryRing(level, IosGreen, 16.dp)
    }
}

// ------------------------------------------------------------------ glyphs (drawn, no icon library)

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
    val p = Path().apply {
        moveTo(w * 0.22f, 0f); lineTo(w, hh / 2f); lineTo(w * 0.22f, hh); close()
    }
    drawPath(p, Color.White)
}

@Composable
private fun PauseGlyph(size: Dp) = Canvas(Modifier.size(size)) {
    val bw = this.size.width * 0.28f
    val r = androidx.compose.ui.geometry.CornerRadius(bw / 3f)
    drawRoundRect(Color.White, Offset(this.size.width * 0.12f, 0f), androidx.compose.ui.geometry.Size(bw, this.size.height), r)
    drawRoundRect(Color.White, Offset(this.size.width * 0.60f, 0f), androidx.compose.ui.geometry.Size(bw, this.size.height), r)
}

@Composable
private fun SkipGlyph(forward: Boolean) = Canvas(Modifier.size(width = 26.dp, height = 16.dp)) {
    val w = size.width
    val hgt = size.height
    fun tri(x0: Float, x1: Float) = Path().apply {
        moveTo(x0, 0f); lineTo(x1, hgt / 2f); lineTo(x0, hgt); close()
    }
    if (forward) {
        drawPath(tri(0f, w / 2f), Color.White); drawPath(tri(w / 2f, w), Color.White)
    } else {
        drawPath(tri(w / 2f, 0f), Color.White); drawPath(tri(w, w / 2f), Color.White)
    }
}

@Composable
private fun PhoneGlyph(color: Color, size: Dp) = Canvas(Modifier.size(size)) {
    val stroke = this.size.width * 0.22f
    drawArc(
        color, startAngle = 110f, sweepAngle = 140f, useCenter = false,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke),
        style = Stroke(stroke, cap = StrokeCap.Round),
    )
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
    val arcSize = androidx.compose.ui.geometry.Size(this.size.width - s, this.size.height - s)
    drawArc(TrackGray, 0f, 360f, false, Offset(s / 2, s / 2), arcSize, style = Stroke(s))
    drawArc(color, -90f, 360f * level.coerceIn(0, 100) / 100f, false, Offset(s / 2, s / 2), arcSize, style = Stroke(s, cap = StrokeCap.Round))
}

private fun fmt(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
