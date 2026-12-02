package com.sivamani.duoisland

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap

/**
 * Feeds the island with media sessions, calls and new notifications.
 * Everything stays in memory; nothing is stored, logged or sent anywhere.
 */
class IslandNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private val component by lazy { ComponentName(this, IslandNotificationListener::class.java) }
    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val watched = LinkedHashMap<MediaSession.Token, MediaController>()
    private var callKey: String? = null
    private val alerted = HashSet<String>()
    private var lastArt: Bitmap? = null
    private var lastAccent = DEFAULT_ACCENT
    private var bannerSeq = 0L

    private val sessionsChanged =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list.orEmpty()) }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = pushMedia()
        override fun onMetadataChanged(metadata: MediaMetadata?) = pushMedia()
        override fun onSessionDestroyed() = refreshSessions()
    }

    override fun onListenerConnected() {
        Prefs.init(this)
        val msm = getSystemService(MediaSessionManager::class.java)
        sessions = msm
        runCatching { msm.addOnActiveSessionsChangedListener(sessionsChanged, component, handler) }
        refreshSessions()
        runCatching { activeNotifications }.getOrNull()?.forEach { if (isCall(it)) updateCall(it) }
    }

    override fun onListenerDisconnected() {
        runCatching { sessions?.removeOnActiveSessionsChangedListener(sessionsChanged) }
        watched.values.forEach { it.unregisterCallback(mediaCallback) }
        watched.clear()
        controller = null
        IslandBus.mediaController = null
        IslandBus.setMedia(null)
        IslandBus.setCall(null)
    }

    // ---------------------------------------------------------------- media

    private fun refreshSessions() {
        val list = runCatching { sessions?.getActiveSessions(component) }.getOrNull().orEmpty()
        pick(list)
    }

    /** Watch every active player, so whichever one starts playing takes the island. */
    private fun pick(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        watched.keys.filter { it !in tokens }.forEach { watched.remove(it)?.unregisterCallback(mediaCallback) }
        list.forEach {
            if (it.sessionToken !in watched) {
                it.registerCallback(mediaCallback, handler)
                watched[it.sessionToken] = it
            }
        }
        pushMedia()
    }

    private fun pushMedia() {
        handler.removeCallbacksAndMessages(PAUSE_TOKEN)
        val playing0 = watched.values.firstOrNull {
            val st = it.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        }
        controller = playing0 ?: controller?.takeIf { cur -> watched.containsKey(cur.sessionToken) }
        IslandBus.mediaController = controller
        val c = controller
        val st = c?.playbackState
        val md = c?.metadata
        if (c == null || st == null || md == null || st.state in DEAD_STATES) {
            IslandBus.setMedia(null)
            return
        }
        val playing = st.state == PlaybackState.STATE_PLAYING || st.state == PlaybackState.STATE_BUFFERING
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (art !== lastArt) {
            lastArt = art
            lastAccent = art?.let(::accentOf) ?: DEFAULT_ACCENT
        }
        IslandBus.setMedia(
            MediaInfo(
                title = md.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
                artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: appLabel(c.packageName),
                art = art,
                accent = lastAccent,
                isPlaying = playing,
                durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION),
                positionMs = st.position,
                positionUpdatedAt = st.lastPositionUpdateTime,
                speed = if (playing) st.playbackSpeed.takeIf { it > 0f } ?: 1f else 0f,
            )
        )
        if (!playing) {
            // Keep a paused track visible briefly (like iOS), then fold back to idle.
            handler.postAtTime(
                Runnable {
                    if (controller?.playbackState?.state != PlaybackState.STATE_PLAYING) IslandBus.setMedia(null)
                },
                PAUSE_TOKEN,
                SystemClock.uptimeMillis() + PAUSED_LINGER_MS,
            )
        }
    }

    // ---------------------------------------------------------------- notifications

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (isCall(sbn)) {
            updateCall(sbn); return
        }
        if (!Prefs.state.value.showAlerts) return
        val n = sbn.notification ?: return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return
        if (n.category in QUIET_CATEGORIES) return

        val ranking = Ranking()
        val ranked = runCatching { currentRanking?.getRanking(sbn.key, ranking) == true }.getOrDefault(false)
        if (ranked && (ranking.importance < NotificationManager.IMPORTANCE_DEFAULT || !ranking.matchesInterruptionFilter())) return

        if ((n.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0 && sbn.key in alerted) return
        alerted += sbn.key

        val ex = n.extras
        val label = appLabel(sbn.packageName)
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val hideContent = locked && Prefs.state.value.privateOnLock
        val title = if (hideContent) label
        else ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: label
        val text = if (hideContent) "New notification"
        else (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString().orEmpty()
        val icon = (if (hideContent) null else runCatching {
            n.getLargeIcon()?.loadDrawable(this)?.toBitmap(96, 96)
        }.getOrNull()) ?: appIcon(sbn.packageName)

        IslandBus.showTransient(
            IslandContent.Banner(BannerInfo(++bannerSeq, icon, title, text, n.contentIntent)),
            (Prefs.state.value.bannerSeconds * 1000).toLong(),
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        alerted.remove(sbn.key)
        if (sbn.key == callKey) {
            callKey = null
            IslandBus.setCall(null)
        }
    }

    private fun isCall(sbn: StatusBarNotification): Boolean =
        sbn.notification?.category == Notification.CATEGORY_CALL &&
            (sbn.isOngoing || sbn.notification?.fullScreenIntent != null)

    private fun updateCall(sbn: StatusBarNotification) {
        val n = sbn.notification
        val ex = n.extras
        val type = ex.getInt(Notification.EXTRA_CALL_TYPE, 0)
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val incoming = type == Notification.CallStyle.CALL_TYPE_INCOMING ||
            type == Notification.CallStyle.CALL_TYPE_SCREENING ||
            (type == 0 && !chrono && n.fullScreenIntent != null)
        val name = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: "Call"
        callKey = sbn.key
        IslandBus.setCall(CallInfo(name, if (incoming) null else n.`when`, incoming, n.contentIntent))
    }

    companion object {
        private val PAUSE_TOKEN = Any()
        private const val PAUSED_LINGER_MS = 8_000L
        private val DEFAULT_ACCENT = Color.rgb(255, 255, 255)
        private val DEAD_STATES = setOf(
            PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR,
        )
        private val QUIET_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM,
        )

        /** Average colour of the album art, pushed bright enough to read on black. */
        private fun accentOf(src: Bitmap): Int = runCatching {
            val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
            val px = Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(px, hsv)
            hsv[1] = hsv[1].coerceAtLeast(0.45f)
            hsv[2] = hsv[2].coerceAtLeast(0.85f)
            Color.HSVToColor(hsv)
        }.getOrDefault(DEFAULT_ACCENT)
    }
}

fun Context.appLabel(pkg: String): String = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

fun Context.appIcon(pkg: String): Bitmap? = runCatching {
    packageManager.getApplicationIcon(pkg).toBitmap(96, 96)
}.getOrNull()
