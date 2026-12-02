package com.sivamani.duoisland

import android.app.PendingIntent
import android.graphics.Bitmap
import android.media.session.MediaController
import android.os.SystemClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MediaInfo(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val accent: Int,
    val isPlaying: Boolean,
    val durationMs: Long,
    val positionMs: Long,
    /** PlaybackState.lastPositionUpdateTime (elapsedRealtime base). */
    val positionUpdatedAt: Long,
    val speed: Float,
) {
    fun livePosition(nowElapsed: Long = SystemClock.elapsedRealtime()): Long {
        val p = if (isPlaying && positionUpdatedAt > 0) {
            positionMs + ((nowElapsed - positionUpdatedAt) * speed).toLong()
        } else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p.coerceAtLeast(0)
    }
}

data class CallInfo(
    val name: String,
    /** Wall-clock start (System.currentTimeMillis) for an active call; null while ringing. */
    val startedAt: Long?,
    val incoming: Boolean,
    val intent: PendingIntent?,
)

data class BannerInfo(
    val id: Long,
    val appIcon: Bitmap?,
    val title: String,
    val text: String,
    val intent: PendingIntent?,
)

sealed interface IslandContent {
    val key: String

    data object Idle : IslandContent {
        override val key: String get() = "idle"
    }

    data class Media(val info: MediaInfo) : IslandContent {
        override val key: String get() = "media"
    }

    data class Call(val info: CallInfo) : IslandContent {
        override val key: String get() = "call"
    }

    data class Banner(val info: BannerInfo) : IslandContent {
        override val key: String get() = "banner-${info.id}"
    }

    data class Charging(val level: Int) : IslandContent {
        override val key: String get() = "charging"
    }
}

data class IslandUiState(
    val content: IslandContent = IslandContent.Idle,
    val expanded: Boolean = false,
) {
    val canExpand: Boolean
        get() = content is IslandContent.Media || content is IslandContent.Call
}

/**
 * In-memory hub. Live activities (call > media) persist; transient events (banner, charging)
 * temporarily take over and then fall back. Nothing here is ever written to disk.
 */
object IslandBus {
    private val scope = MainScope()
    private var media: MediaInfo? = null
    private var call: CallInfo? = null
    private var transient: IslandContent? = null
    private var transientJob: Job? = null
    private var expanded = false
    private var lastKey = IslandContent.Idle.key

    @Volatile
    var mediaController: MediaController? = null

    private val _state = MutableStateFlow(IslandUiState())
    val state: StateFlow<IslandUiState> = _state.asStateFlow()

    /** Set by debug demos so the real media listener can't overwrite the demo track. */
    var demoPinned = false

    fun setMedia(info: MediaInfo?, fromDemo: Boolean = false) {
        if (demoPinned && !fromDemo) return
        media = info; publish()
    }

    fun setCall(info: CallInfo?) {
        call = info; publish()
    }

    fun showTransient(content: IslandContent, durationMs: Long) {
        transientJob?.cancel()
        transient = content
        publish()
        transientJob = scope.launch {
            delay(durationMs)
            transient = null
            publish()
        }
    }

    fun dismissTransient() {
        transientJob?.cancel()
        transient = null
        publish()
    }

    fun setExpanded(value: Boolean) {
        expanded = value; publish()
    }

    fun toggleExpanded() = setExpanded(!_state.value.expanded)

    private fun publish() {
        val content = transient
            ?: call?.let { IslandContent.Call(it) }
            ?: media?.let { IslandContent.Media(it) }
            ?: IslandContent.Idle
        if (content.key != lastKey) {
            expanded = false
            lastKey = content.key
        }
        val next = IslandUiState(content)
        expanded = expanded && next.canExpand
        _state.value = next.copy(expanded = expanded)
    }
}
