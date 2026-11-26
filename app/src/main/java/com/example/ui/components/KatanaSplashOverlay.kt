package com.example.ui.components

import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.ui.viewmodel.KatanaSplashUiState
import com.example.ui.viewmodel.SplashStage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val SplashObsidianBg = Color(0xFF050508)
private val SplashCrimsonGlow = Color(0xFFE63946)
private val SplashVioletGlow = Color(0xFF9D4EDD)

/**
 * Écran de démarrage natif en deux étapes :
 * 1. Agrandissement fluide (x1 -> x2) de l'icône officielle Katana Cutter avec halo lumineux subtil.
 * 2. Lecture intégrale en plein écran (proportions exactes préservées) de la vidéo officielle du logo.
 * 3. Fondu fluide sans écran noir/blanc vers l'interface principale.
 */
@Composable
fun KatanaSplashOverlay(
    state: KatanaSplashUiState,
    onIconZoomFinished: () -> Unit,
    onAttachTextureView: (TextureView) -> Unit,
    onDetachTextureView: (TextureView) -> Unit,
    onHostPaused: () -> Unit,
    onHostResumed: () -> Unit,
    onExitAnimationFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> onHostPaused()
                Lifecycle.Event.ON_RESUME -> onHostResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Étape 1 : Agrandissement fluide de 1x à 2x (ne se relance pas après rotation si déjà terminé)
    val iconScale = remember {
        Animatable(if (state.iconAnimationFinished || state.stage != SplashStage.ICON_ZOOM) 2.0f else 1.0f)
    }
    val glowAlpha = remember {
        Animatable(if (state.iconAnimationFinished || state.stage != SplashStage.ICON_ZOOM) 0.80f else 0.18f)
    }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(state.iconAnimationFinished) {
        if (!state.iconAnimationFinished && state.stage == SplashStage.ICON_ZOOM) {
            coroutineScope {
                launch {
                    iconScale.animateTo(
                        targetValue = 2.0f,
                        animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing)
                    )
                }
                launch {
                    glowAlpha.animateTo(
                        targetValue = 0.80f,
                        animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing)
                    )
                }
            }
            onIconZoomFinished()
        }
    }

    LaunchedEffect(state.stage) {
        if (state.stage == SplashStage.EXITING) {
            overlayAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
            )
            onExitAnimationFinished()
        }
    }

    val isVideoStage = state.stage == SplashStage.VIDEO_PLAYING || state.stage == SplashStage.EXITING

    // L'étape 1 (fond #050508 + icône) est au-dessus du TextureView actif et disparaît en fondu :
    // ainsi la TextureView reste toujours à alpha = 1f pour que la SurfaceTexture soit créée immédiatement.
    val iconLayerAlpha by animateFloatAsState(
        targetValue = if (isVideoStage) 0f else 1f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "splash_icon_stage_alpha"
    )

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .testTag("splash_overlay")
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        val minDimension = min(maxWidth, maxHeight)
        // Taille initiale alignée sur l'icône du SplashScreen système ; à x2 elle reste parfaitement visible et centrée
        val initialIconSize = (minDimension * 0.36f).coerceIn(132.dp, 180.dp)

        // Proportions exactes plein écran sans déformation pour la vidéo officielle
        val containerAspectRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
        val videoAspectRatio = state.videoAspectRatio.coerceIn(0.2f, 5f)
        val (fittedVideoWidth, fittedVideoHeight) = if (containerAspectRatio > videoAspectRatio) {
            (maxHeight * videoAspectRatio) to maxHeight
        } else {
            maxWidth to (maxWidth / videoAspectRatio)
        }

        // Surface vidéo toujours active à alpha = 1f dessous pour garantir l'initialisation immédiate de SurfaceTexture
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        onAttachTextureView(tv)
                    }
                },
                update = { tv ->
                    onAttachTextureView(tv)
                },
                onRelease = { tv ->
                    onDetachTextureView(tv)
                },
                modifier = Modifier
                    .size(width = fittedVideoWidth, height = fittedVideoHeight)
                    .testTag("splash_video")
            )
        }

        // Couche Étape 1 opaque par-dessus la surface vidéo (disparaît en fondu vers la vidéo déjà prête)
        if (iconLayerAlpha > 0.01f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = iconLayerAlpha }
                    .background(SplashObsidianBg)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val glowRadius = (initialIconSize.toPx() * iconScale.value * 0.95f).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                SplashVioletGlow.copy(alpha = 0.26f * glowAlpha.value),
                                SplashCrimsonGlow.copy(alpha = 0.22f * glowAlpha.value),
                                Color.Transparent
                            ),
                            center = Offset(size.width / 2f, size.height / 2f),
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = Offset(size.width / 2f, size.height / 2f)
                    )
                }

                Image(
                    painter = painterResource(id = R.drawable.ic_katana_official_fg),
                    contentDescription = stringResource(R.string.cd_katana_icon),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(initialIconSize)
                        .testTag("splash_icon")
                        .graphicsLayer {
                            val extraExitScale = if (isVideoStage) 1.06f else 1.0f
                            val scale = iconScale.value * extraExitScale
                            scaleX = scale
                            scaleY = scale
                        }
                )
            }
        }
    }
}
