// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.media

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class NowPlayingController(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val sessionManager = appContext.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(appContext, KumiMediaListenerService::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val labelCache = HashMap<String, String>()

    private val _state = MutableStateFlow(NowPlayingState(volumePercent = currentVolumePercent()))
    val state: StateFlow<NowPlayingState> = _state.asStateFlow()

    private var registered = false
    private var activeController: MediaController? = null
    private var lastArtTrackKey: String? = null
    @Volatile
    private var lastPlayingAtMs: Long = 0L

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishCurrent(metadataChanged = true)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishCurrent(metadataChanged = false)
        }

        override fun onSessionDestroyed() {
            refresh()
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers.orEmpty())
    }

    fun hasSessionAccess(): Boolean = runCatching {
        notificationManager?.isNotificationListenerAccessGranted(listenerComponent) == true
    }.getOrDefault(false)

    fun listenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun refresh() {
        val granted = hasSessionAccess()
        if (!granted) {
            detachListener()
            detachController()
            lastArtTrackKey = null
            val active = audioManager?.isMusicActive == true
            if (active) lastPlayingAtMs = SystemClock.elapsedRealtime()
            _state.value = NowPlayingState(
                hasSessionAccess = false,
                isPlaying = active,
                volumePercent = currentVolumePercent(),
            )
            return
        }
        val manager = sessionManager ?: return
        if (!registered) {
            runCatching {
                manager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, mainHandler)
                registered = true
            }
        }
        val controllers = runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull()
        if (controllers == null) {
            detachListener()
            detachController()
            lastArtTrackKey = null
            _state.value = NowPlayingState(
                hasSessionAccess = false,
                isPlaying = audioManager?.isMusicActive == true,
                volumePercent = currentVolumePercent(),
            )
            return
        }
        bindBestController(controllers)
    }

    fun pause() {
        detachListener()
        detachController()
        lastArtTrackKey = null
        val cur = _state.value
        if (cur.art != null) {
            _state.value = cur.copy(art = null)
        }
    }

    fun playPause() {
        val ctrl = activeController
        if (ctrl != null) {
            if (isPlayingState(ctrl.playbackState?.state)) ctrl.transportControls.pause() else ctrl.transportControls.play()
        } else {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
        refreshVolume()
    }

    fun resumePlayback() {
        val ctrl = activeController
        if (ctrl != null) {
            if (!isPlayingState(ctrl.playbackState?.state)) {
                ctrl.transportControls.play()
            }
        } else {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    fun next() {
        val ctrl = activeController
        if (ctrl != null) ctrl.transportControls.skipToNext() else dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun previous() {
        val ctrl = activeController
        if (ctrl != null) ctrl.transportControls.skipToPrevious() else dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun seekTo(positionMs: Long) {
        activeController?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun stepVolume(delta: Int) {
        val am = audioManager ?: return
        val dir = when {
            delta > 0 -> AudioManager.ADJUST_RAISE
            delta < 0 -> AudioManager.ADJUST_LOWER
            else -> return
        }
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) }
        refreshVolume()
    }

    fun refreshVolume() {
        val vol = currentVolumePercent()
        val cur = _state.value
        val activePlaying = if (cur.hasSessionAccess) cur.isPlaying else (audioManager?.isMusicActive == true)
        if (activePlaying) lastPlayingAtMs = SystemClock.elapsedRealtime()
        if (cur.volumePercent != vol || cur.isPlaying != activePlaying) {
            _state.value = cur.copy(volumePercent = vol, isPlaying = activePlaying)
        }
    }

    fun isPlaybackActive(): Boolean {
        if (isPlayingState(activeController?.playbackState?.state)) return true
        if (audioManager?.isMusicActive == true) return true
        val last = lastPlayingAtMs
        return last > 0L && (SystemClock.elapsedRealtime() - last) in 0L..RECENT_PLAYING_GRACE_MS
    }

    fun close() {
        pause()
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val candidates = controllers.map { ctrl ->
            val pbState = ctrl.playbackState?.state ?: PlaybackState.STATE_NONE
            val meta = ctrl.metadata
            val hasMeta = !meta?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
                !meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).isNullOrBlank()
            SessionCandidate(
                isPlaying = isPlayingState(pbState),
                isActiveState = pbState == PlaybackState.STATE_PAUSED || isPlayingState(pbState),
                hasMetadata = hasMeta,
            )
        }
        val idx = NowPlayingMath.pickPreferredControllerIndex(candidates)
        val next = controllers.getOrNull(idx)
        val controllerChanged = next?.sessionToken != activeController?.sessionToken
        if (controllerChanged) {
            detachController()
            activeController = next
            lastArtTrackKey = null
            next?.registerCallback(controllerCallback, mainHandler)
        }
        publishCurrent(metadataChanged = controllerChanged)
    }

    private fun publishCurrent(metadataChanged: Boolean) {
        val ctrl = activeController
        val meta = ctrl?.metadata
        val pb = ctrl?.playbackState
        val pkg = ctrl?.packageName
        val label = pkg?.let { resolveAppLabel(it) }
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
        val trackKey = "$pkg|$title|$artist|$album"
        val cur = _state.value
        val art = if (metadataChanged || trackKey != lastArtTrackKey || cur.art == null) {
            lastArtTrackKey = trackKey
            meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        } else {
            cur.art
        }
        val playing = isPlayingState(pb?.state)
        if (playing) lastPlayingAtMs = SystemClock.elapsedRealtime()
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val pos = pb?.position?.coerceAtLeast(0L) ?: 0L
        val speed = pb?.playbackSpeed ?: 1f
        val updatedAt = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        _state.value = NowPlayingState(
            hasSessionAccess = true,
            title = title,
            artist = artist,
            album = album,
            appLabel = label,
            packageName = pkg,
            art = art,
            isPlaying = playing,
            positionMs = pos,
            durationMs = duration,
            playbackSpeed = speed,
            positionUpdatedAtMs = updatedAt,
            volumePercent = currentVolumePercent(),
        )
    }

    private fun resolveAppLabel(packageName: String): String? =
        labelCache[packageName] ?: runCatching {
            val pm = appContext.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
        }.getOrNull()?.also { labelCache[packageName] = it }

    private fun currentVolumePercent(): Int {
        val am = audioManager ?: return 0
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 0
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100) / max).coerceIn(0, 100)
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val am = audioManager ?: return
        val now = SystemClock.uptimeMillis()
        runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }

    private fun detachListener() {
        if (!registered) return
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
        registered = false
    }

    private fun detachController() {
        activeController?.let { runCatching { it.unregisterCallback(controllerCallback) } }
        activeController = null
    }

    private companion object {
        private const val RECENT_PLAYING_GRACE_MS = 1_500L

        private fun isPlayingState(state: Int?): Boolean =
            state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
    }
}
