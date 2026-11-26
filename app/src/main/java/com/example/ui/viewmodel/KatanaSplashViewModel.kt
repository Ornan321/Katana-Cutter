package com.example.ui.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SplashStage {
    ICON_ZOOM,
    VIDEO_PLAYING,
    EXITING,
    COMPLETED
}

data class KatanaSplashUiState(
    val stage: SplashStage = SplashStage.ICON_ZOOM,
    val iconAnimationFinished: Boolean = false,
    val isVideoReady: Boolean = false,
    val hasFirstFrameRendered: Boolean = false,
    val hasVideoAsset: Boolean = false,
    val videoAspectRatio: Float = 1080f / 1920f
)

/**
 * Gère le cycle de vie complet de l'écran de démarrage en deux étapes :
 * 1. Agrandissement fluide x2 de l'icône officielle (avec préchargement silencieux du lecteur).
 * 2. Lecture plein écran intégrale de la vidéo officielle Katana Cutter.
 * 3. Transition fluide vers l'application principale.
 *
 * Survivant aux rotations d'écran (Configuration Changes) et ne rejouant pas lors d'un simple retour arrière-plan.
 */
class KatanaSplashViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(KatanaSplashUiState())
    val uiState: StateFlow<KatanaSplashUiState> = _uiState.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var attachedTextureView: TextureView? = null
    private var pausedByLifecycle = false
    private var safetyTimeoutStarted = false

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    _uiState.update { it.copy(isVideoReady = true) }
                    maybeStartVideoStage()
                }
                Player.STATE_ENDED -> {
                    _uiState.update { state ->
                        if (state.stage == SplashStage.VIDEO_PLAYING || state.stage == SplashStage.ICON_ZOOM) {
                            state.copy(stage = SplashStage.EXITING)
                        } else {
                            state
                        }
                    }
                }
                else -> Unit
            }
        }

        override fun onRenderedFirstFrame() {
            _uiState.update { it.copy(hasFirstFrameRendered = true, isVideoReady = true) }
            maybeStartVideoStage()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                    videoSize.height.toFloat()
                if (ratio > 0f) {
                    _uiState.update { it.copy(videoAspectRatio = ratio) }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Repli sûr sans bloquer l'utilisateur si un décodeur matériel fait défaut (ex. JVM de test)
            if (_uiState.value.stage != SplashStage.COMPLETED) {
                _uiState.update { it.copy(stage = SplashStage.EXITING) }
            }
        }
    }

    init {
        prepareIntroPlayer()
    }

    @SuppressLint("DiscouragedApi")
    private fun resolveIntroVideoUri(): Uri? {
        val context = getApplication<Application>()
        val rawResId = context.resources.getIdentifier("katana_intro", "raw", context.packageName)
        if (rawResId != 0) {
            return Uri.parse("android.resource://${context.packageName}/$rawResId")
        }
        val assetExists = runCatching {
            context.assets.list("")?.contains("katana_intro.mp4") == true
        }.getOrDefault(false)
        if (assetExists) {
            return Uri.parse("asset:///katana_intro.mp4")
        }
        return null
    }

    @OptIn(UnstableApi::class)
    private fun prepareIntroPlayer() {
        if (exoPlayer != null) return
        val context = getApplication<Application>()
        val videoUri = resolveIntroVideoUri()
        if (videoUri == null) {
            _uiState.update { it.copy(hasVideoAsset = false) }
            return
        }

        _uiState.update { it.copy(hasVideoAsset = true) }

        runCatching {
            val renderersFactory = DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)

            val audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()

            val player = ExoPlayer.Builder(context, renderersFactory)
                .setAudioAttributes(audioAttributes, false)
                .setUsePlatformDiagnostics(false)
                .build().apply {
                    repeatMode = Player.REPEAT_MODE_OFF
                    playWhenReady = false
                    addListener(playerListener)
                    setMediaItem(MediaItem.fromUri(videoUri))
                    prepare()
                }
            exoPlayer = player
        }.onFailure {
            _uiState.update { it.copy(isVideoReady = false) }
        }
    }

    fun attachTextureView(textureView: TextureView) {
        if (attachedTextureView === textureView) return
        attachedTextureView = textureView
        exoPlayer?.setVideoTextureView(textureView)
    }

    fun detachTextureView(textureView: TextureView) {
        if (attachedTextureView === textureView) {
            exoPlayer?.clearVideoTextureView(textureView)
            attachedTextureView = null
        }
    }

    fun onIconZoomFinished() {
        if (_uiState.value.iconAnimationFinished) return
        _uiState.update { it.copy(iconAnimationFinished = true) }
        if (exoPlayer == null) {
            _uiState.update { it.copy(stage = SplashStage.EXITING) }
            return
        }
        maybeStartVideoStage()

        // Délai généreux (4.5 s) pour laisser les décodeurs logiciels d'émulateur préparer la 1ère frame
        if (!safetyTimeoutStarted) {
            safetyTimeoutStarted = true
            viewModelScope.launch {
                delay(4500L)
                val current = _uiState.value
                if (current.stage == SplashStage.ICON_ZOOM) {
                    if (current.isVideoReady) {
                        maybeStartVideoStage()
                    } else {
                        _uiState.update { it.copy(stage = SplashStage.EXITING) }
                    }
                }
            }
        }
    }

    private fun maybeStartVideoStage() {
        val current = _uiState.value
        if (current.stage != SplashStage.ICON_ZOOM) return
        if (!current.iconAnimationFinished) return
        if (!current.isVideoReady && !current.hasFirstFrameRendered) return

        _uiState.update { it.copy(stage = SplashStage.VIDEO_PLAYING) }
        exoPlayer?.play()
    }

    fun onHostPaused() {
        val player = exoPlayer ?: return
        if (_uiState.value.stage == SplashStage.VIDEO_PLAYING && player.isPlaying) {
            pausedByLifecycle = true
            player.pause()
        }
    }

    fun onHostResumed() {
        val player = exoPlayer ?: return
        if (pausedByLifecycle && _uiState.value.stage == SplashStage.VIDEO_PLAYING) {
            pausedByLifecycle = false
            player.play()
        }
    }

    fun onExitAnimationFinished() {
        _uiState.update { it.copy(stage = SplashStage.COMPLETED) }
        releasePlayer()
    }

    private fun releasePlayer() {
        exoPlayer?.let { player ->
            player.removeListener(playerListener)
            attachedTextureView?.let { player.clearVideoTextureView(it) }
            player.release()
        }
        exoPlayer = null
        attachedTextureView = null
    }

    override fun onCleared() {
        releasePlayer()
        super.onCleared()
    }
}
