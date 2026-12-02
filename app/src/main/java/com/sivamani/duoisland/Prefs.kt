package com.sivamani.duoisland

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class IslandPrefs(
    /** false = idle island is just a dot over the camera (invisible), true = small black pill. */
    val showIdle: Boolean = false,
    /** Hide while an app is fullscreen (video, games) or the phone is in landscape. */
    val hideInFullscreen: Boolean = true,
    /** iOS doesn't put normal notifications in the island; off by default to avoid double alerts. */
    val showAlerts: Boolean = false,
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
        val p = context.applicationContext.getSharedPreferences("island_prefs_v2", Context.MODE_PRIVATE)
        sp = p
        val d = IslandPrefs()
        _state.value = IslandPrefs(
            showIdle = p.getBoolean("showIdle", d.showIdle),
            hideInFullscreen = p.getBoolean("hideInFullscreen", d.hideInFullscreen),
            showAlerts = p.getBoolean("showAlerts", d.showAlerts),
            privateOnLock = p.getBoolean("privateOnLock", d.privateOnLock),
            scale = p.getFloat("scale", d.scale),
            xOffsetDp = p.getFloat("xOffsetDp", d.xOffsetDp),
            yOffsetDp = p.getFloat("yOffsetDp", d.yOffsetDp),
            bannerSeconds = p.getFloat("bannerSeconds", d.bannerSeconds),
        )
    }

    fun update(block: (IslandPrefs) -> IslandPrefs) {
        val n = block(_state.value)
        _state.value = n
        sp?.edit()
            ?.putBoolean("showIdle", n.showIdle)
            ?.putBoolean("hideInFullscreen", n.hideInFullscreen)
            ?.putBoolean("showAlerts", n.showAlerts)
            ?.putBoolean("privateOnLock", n.privateOnLock)
            ?.putFloat("scale", n.scale)
            ?.putFloat("xOffsetDp", n.xOffsetDp)
            ?.putFloat("yOffsetDp", n.yOffsetDp)
            ?.putFloat("bannerSeconds", n.bannerSeconds)
            ?.apply()
    }
}
