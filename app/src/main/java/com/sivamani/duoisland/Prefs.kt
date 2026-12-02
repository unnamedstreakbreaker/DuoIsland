package com.sivamani.duoisland

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class IslandPrefs(
    val showIdle: Boolean = true,
    val hideInLandscape: Boolean = true,
    val privateOnLock: Boolean = true,
    val scale: Float = 1f,
    val xOffsetDp: Float = 0f,
    val yOffsetDp: Float = 0f,
    val bannerSeconds: Float = 4f,
)

/** Local-only settings (private SharedPreferences, excluded from backup). */
object Prefs {
    private var sp: SharedPreferences? = null
    private val _state = MutableStateFlow(IslandPrefs())
    val state: StateFlow<IslandPrefs> = _state.asStateFlow()

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences("island_prefs", Context.MODE_PRIVATE)
        sp = p
        _state.value = IslandPrefs(
            showIdle = p.getBoolean("showIdle", true),
            hideInLandscape = p.getBoolean("hideInLandscape", true),
            privateOnLock = p.getBoolean("privateOnLock", true),
            scale = p.getFloat("scale", 1f),
            xOffsetDp = p.getFloat("xOffsetDp", 0f),
            yOffsetDp = p.getFloat("yOffsetDp", 0f),
            bannerSeconds = p.getFloat("bannerSeconds", 4f),
        )
    }

    fun update(block: (IslandPrefs) -> IslandPrefs) {
        val n = block(_state.value)
        _state.value = n
        sp?.edit()
            ?.putBoolean("showIdle", n.showIdle)
            ?.putBoolean("hideInLandscape", n.hideInLandscape)
            ?.putBoolean("privateOnLock", n.privateOnLock)
            ?.putFloat("scale", n.scale)
            ?.putFloat("xOffsetDp", n.xOffsetDp)
            ?.putFloat("yOffsetDp", n.yOffsetDp)
            ?.putFloat("bannerSeconds", n.bannerSeconds)
            ?.apply()
    }
}
