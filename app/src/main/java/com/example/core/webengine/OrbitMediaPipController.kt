package com.example.core.webengine

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession
import java.lang.ref.WeakReference
import java.util.UUID

data class OrbitMediaPipState(
    val activeTabId: String? = null,
    val isMediaActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isFullscreenVideo: Boolean = false,
    val hasVideoTrack: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val aspectWidth: Int = 16,
    val aspectHeight: Int = 9,
    val isInPipMode: Boolean = false
) {
    val canEnterPip: Boolean
        get() = isFullscreenVideo || (isMediaActive && hasVideoTrack && isPlaying)
}

/**
 * Tracks GeckoView HTML5 [MediaSession] playback and fullscreen video geometry so Android
 * Picture-in-Picture (PiP) auto-enters smoothly with native Play/Pause controls.
 */
object OrbitMediaPipController {

    const val ACTION_PIP_PLAY_PAUSE = "com.example.orbit.ACTION_PIP_PLAY_PAUSE"
    private const val EXTRA_PIP_NONCE = "orbit_pip_nonce"
    private const val REQUEST_CODE_PLAY_PAUSE = 9101
    private const val MIN_ASPECT_RATIO = 0.42f
    private const val MAX_ASPECT_RATIO = 2.38f

    private val actionNonce: String = UUID.randomUUID().toString()
    private val lock = Any()
    private val _state = MutableStateFlow(OrbitMediaPipState())
    val state: StateFlow<OrbitMediaPipState> = _state.asStateFlow()

    @Volatile
    private var activeMediaSessionRef: WeakReference<MediaSession>? = null

    fun createMediaSessionDelegate(tabId: String): MediaSession.Delegate = object : MediaSession.Delegate {
        override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
            onMediaActivated(tabId, mediaSession)
        }

        override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
            onMediaDeactivated(tabId, mediaSession)
        }

        override fun onMetadata(
            session: GeckoSession,
            mediaSession: MediaSession,
            meta: MediaSession.Metadata
        ) {
            synchronized(lock) {
                if (_state.value.activeTabId != tabId) return
                _state.value = _state.value.copy(
                    title = meta.title.orEmpty(),
                    artist = meta.artist.orEmpty()
                )
            }
        }

        override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
            synchronized(lock) {
                activeMediaSessionRef = WeakReference(mediaSession)
                _state.value = _state.value.copy(
                    activeTabId = tabId,
                    isMediaActive = true,
                    isPlaying = true
                )
            }
        }

        override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
            synchronized(lock) {
                if (_state.value.activeTabId == tabId) {
                    _state.value = _state.value.copy(isPlaying = false)
                }
            }
        }

        override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
            synchronized(lock) {
                if (_state.value.activeTabId == tabId) {
                    _state.value = _state.value.copy(isPlaying = false)
                }
            }
        }

        override fun onFullscreen(
            session: GeckoSession,
            mediaSession: MediaSession,
            enabled: Boolean,
            meta: MediaSession.ElementMetadata?
        ) {
            synchronized(lock) {
                if (enabled) {
                    activeMediaSessionRef = WeakReference(mediaSession)
                }
                val (w, h) = clampVideoDimensions(meta?.width ?: 16L, meta?.height ?: 9L)
                val hasVideo = meta == null || meta.videoTrackCount > 0 || (meta.width > 0 && meta.height > 0)
                _state.value = _state.value.copy(
                    activeTabId = if (enabled) tabId else _state.value.activeTabId,
                    isMediaActive = if (enabled) true else _state.value.isMediaActive,
                    isFullscreenVideo = enabled,
                    hasVideoTrack = if (enabled) hasVideo else _state.value.hasVideoTrack,
                    aspectWidth = if (enabled) w else _state.value.aspectWidth,
                    aspectHeight = if (enabled) h else _state.value.aspectHeight
                )
            }
        }
    }

    internal fun onMediaActivated(tabId: String, mediaSession: MediaSession) {
        synchronized(lock) {
            activeMediaSessionRef = WeakReference(mediaSession)
            _state.value = _state.value.copy(
                activeTabId = tabId,
                isMediaActive = true
            )
        }
    }

    internal fun onMediaDeactivated(tabId: String, mediaSession: MediaSession) {
        synchronized(lock) {
            if (activeMediaSessionRef?.get() === mediaSession) {
                activeMediaSessionRef = null
            }
            if (_state.value.activeTabId == tabId) {
                _state.value = OrbitMediaPipState(isInPipMode = _state.value.isInPipMode)
            }
        }
    }

    fun setInPipMode(inPip: Boolean) {
        synchronized(lock) {
            _state.value = _state.value.copy(isInPipMode = inPip)
        }
    }

    fun setFullscreenFallback(tabId: String, fullscreen: Boolean) {
        synchronized(lock) {
            if (fullscreen) {
                _state.value = _state.value.copy(
                    activeTabId = tabId,
                    isFullscreenVideo = true,
                    hasVideoTrack = true
                )
            } else if (_state.value.activeTabId == tabId) {
                _state.value = _state.value.copy(isFullscreenVideo = false)
            }
        }
    }

    fun togglePlayPause(): Boolean {
        val session = activeMediaSessionRef?.get() ?: return false
        val currentlyPlaying = _state.value.isPlaying
        if (currentlyPlaying) {
            session.pause()
        } else {
            session.play()
        }
        return true
    }

    fun clearTab(tabId: String) {
        synchronized(lock) {
            if (_state.value.activeTabId == tabId) {
                activeMediaSessionRef = null
                _state.value = OrbitMediaPipState(isInPipMode = _state.value.isInPipMode)
            }
        }
    }

    fun clearIfNotTab(activeTabId: String?) {
        synchronized(lock) {
            val current = _state.value
            if (current.isInPipMode) return
            if (current.activeTabId != null && current.activeTabId != activeTabId) {
                activeMediaSessionRef = null
                _state.value = OrbitMediaPipState()
            }
        }
    }

    fun isValidPipActionIntent(intent: Intent?): Boolean {
        return intent?.action == ACTION_PIP_PLAY_PAUSE &&
            intent.getStringExtra(EXTRA_PIP_NONCE) == actionNonce
    }

    fun isPipSupported(context: Context): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    fun reset() {
        synchronized(lock) {
            activeMediaSessionRef = null
            _state.value = OrbitMediaPipState()
        }
    }

    /**
     * Clamps raw video dimensions into Android's safe Picture-in-Picture ratio bounds
     * (`~1:2.39` to `~2.39:1`) so `PictureInPictureParams.Builder` never throws.
     */
    fun clampVideoDimensions(rawWidth: Long, rawHeight: Long): Pair<Int, Int> {
        if (rawWidth <= 0L || rawHeight <= 0L) return 16 to 9
        val ratio = rawWidth.toFloat() / rawHeight.toFloat()
        if (!ratio.isFinite() || ratio <= 0f) return 16 to 9
        val clamped = ratio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        return (clamped * 100f).toInt().coerceAtLeast(1) to 100
    }

    fun buildPipParams(context: Context, state: OrbitMediaPipState): PictureInPictureParams {
        val (w, h) = clampVideoDimensions(state.aspectWidth.toLong(), state.aspectHeight.toLong())
        val iconRes = if (state.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val label = if (state.isPlaying) {
            context.getString(R.string.pip_action_pause)
        } else {
            context.getString(R.string.pip_action_play)
        }
        val intent = Intent(ACTION_PIP_PLAY_PAUSE)
            .setPackage(context.packageName)
            .putExtra(EXTRA_PIP_NONCE, actionNonce)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PLAY_PAUSE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleAction = RemoteAction(
            Icon.createWithResource(context, iconRes),
            label,
            label,
            pendingIntent
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(listOf(toggleAction))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(state.canEnterPip)
            builder.setSeamlessResizeEnabled(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (state.title.isNotBlank()) builder.setTitle(state.title)
            if (state.artist.isNotBlank()) builder.setSubtitle(state.artist)
        }
        return builder.build()
    }
}
