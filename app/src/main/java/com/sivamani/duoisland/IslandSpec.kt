package com.sivamani.duoisland

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** Screen + camera facts, measured from the real display cutout and status bar. */
data class Geometry(
    val widthPx: Int = 1080,
    val heightPx: Int = 2400,
    val density: Float = 2.625f,
    val cameraX: Int = 540,
    val cameraY: Int = 40,
    val cutoutWDp: Float = 0f,
    val cutoutHDp: Float = 0f,
    val statusBarDp: Float = 32f,
    val landscape: Boolean = false,
) {
    val widthDp: Float get() = widthPx / density
}

/** Every size the island uses, derived from the actual camera hole and status bar. */
data class PillMetrics(
    val bar: Dp,       // compact height — fits inside the status bar
    val hole: Dp,      // camera hole diameter
    val compactW: Dp,
    val wide: Dp,
    val idle: DpSize,
)

object IslandSpec {
    const val SETTLE_MS = 700L
    val MEDIA_H = 176.dp
    val CALL_H = 84.dp
    val BANNER_H = 76.dp

    fun metrics(g: Geometry, p: IslandPrefs): PillMetrics {
        val hole = max(g.cutoutWDp, g.cutoutHDp).takeIf { it > 0f }?.dp ?: 12.dp
        val bar = maxOf(minOf(g.statusBarDp.dp - 5.dp, 34.dp), hole + 10.dp) * p.scale
        val wide = minOf(g.widthDp.dp - 16.dp, 420.dp)
        val compactW = minOf(g.widthDp.dp * 0.46f, 196.dp) * p.scale
        val idle = if (p.showIdle) DpSize(bar * 2.9f, bar) else DpSize(hole + 2.dp, hole + 2.dp)
        return PillMetrics(bar, hole, compactW, wide, idle)
    }

    fun size(s: IslandUiState, m: PillMetrics): DpSize = when (s.content) {
        IslandContent.Idle -> m.idle
        is IslandContent.Charging -> DpSize(m.compactW, m.bar)
        is IslandContent.Media -> if (s.expanded) DpSize(m.wide, MEDIA_H) else DpSize(m.compactW, m.bar)
        is IslandContent.Call -> if (s.expanded) DpSize(m.wide, CALL_H) else DpSize(m.compactW, m.bar)
        is IslandContent.Banner -> DpSize(m.wide, BANNER_H)
    }

    fun corner(size: DpSize, m: PillMetrics): Dp =
        if (size.height <= m.bar + 0.5.dp) size.height / 2 else 40.dp

    /** True when the island shows as a small pill in the status bar (taps go to the catcher window). */
    fun isCompact(s: IslandUiState): Boolean = !s.expanded && when (s.content) {
        is IslandContent.Media, is IslandContent.Call, is IslandContent.Charging -> true
        else -> false
    }

    /** Height of the always-same-size render window. */
    fun windowHeightPx(g: Geometry): Int =
        (g.cameraY + (MEDIA_H + 40.dp).value * g.density).toInt()
}
