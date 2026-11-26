package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.KatanaSplashOverlay
import com.example.ui.viewmodel.KatanaSplashUiState
import com.example.ui.viewmodel.KatanaSplashViewModel
import com.example.ui.viewmodel.SplashStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KatanaSplashRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `two stage splash scales icon 2x then switches to video stage then exits`() {
        composeRule.mainClock.autoAdvance = false
        var iconZoomDone = false
        var exitDone = false
        var splashState by mutableStateOf(KatanaSplashUiState(stage = SplashStage.ICON_ZOOM))

        composeRule.setContent {
            if (splashState.stage != SplashStage.COMPLETED) {
                KatanaSplashOverlay(
                    state = splashState,
                    onIconZoomFinished = {
                        iconZoomDone = true
                        splashState = splashState.copy(
                            stage = SplashStage.VIDEO_PLAYING,
                            iconAnimationFinished = true,
                            isVideoReady = true
                        )
                    },
                    onAttachTextureView = {},
                    onDetachTextureView = {},
                    onHostPaused = {},
                    onHostResumed = {},
                    onExitAnimationFinished = {
                        exitDone = true
                        splashState = splashState.copy(stage = SplashStage.COMPLETED)
                    }
                )
            }
        }

        // Étape 1 : Icône officielle visible pendant l'agrandissement x1 -> x2
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.onNodeWithTag("splash_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("splash_icon").assertIsDisplayed()

        // Fin de l'agrandissement x2 (~850 ms) -> bascule automatique vers l'étape vidéo
        composeRule.mainClock.advanceTimeBy(750L)
        composeRule.waitForIdle()
        assertTrue("L'étape d'agrandissement x2 doit être terminée", iconZoomDone)

        // Laisser le fondu croisé (280 ms) s'achever vers la vidéo plein écran
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.onNodeWithTag("splash_icon").assertDoesNotExist()
        composeRule.onNodeWithTag("splash_video").assertIsDisplayed()

        // Fin de la vidéo -> transition fluide vers l'application
        splashState = splashState.copy(stage = SplashStage.EXITING)
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertTrue("La transition de sortie doit se terminer", exitDone)
        composeRule.onNodeWithTag("splash_overlay").assertDoesNotExist()
    }

    @Test
    fun `splash overlay during video stage does not replay icon zoom after rotation`() {
        composeRule.mainClock.autoAdvance = false
        var iconZoomCalls = 0
        val rotatedState = KatanaSplashUiState(
            stage = SplashStage.VIDEO_PLAYING,
            iconAnimationFinished = true,
            isVideoReady = true
        )

        composeRule.setContent {
            KatanaSplashOverlay(
                state = rotatedState,
                onIconZoomFinished = { iconZoomCalls++ },
                onAttachTextureView = {},
                onDetachTextureView = {},
                onHostPaused = {},
                onHostResumed = {},
                onExitAnimationFinished = {}
            )
        }

        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.onNodeWithTag("splash_video").assertIsDisplayed()
        composeRule.onNodeWithTag("splash_icon").assertDoesNotExist()
        assertEquals(0, iconZoomCalls)
    }

    @Test
    fun `splash view model stays completed across lifecycle resume without replaying`() {
        val app = ApplicationProvider.getApplicationContext<KatanaCutterApp>()
        val vm = KatanaSplashViewModel(app)

        assertEquals(SplashStage.ICON_ZOOM, vm.uiState.value.stage)
        assertFalse(vm.uiState.value.iconAnimationFinished)

        vm.onExitAnimationFinished()
        assertEquals(SplashStage.COMPLETED, vm.uiState.value.stage)

        // Un retour d'arrière-plan (pause/resume) ne doit jamais relancer le splash
        vm.onHostPaused()
        vm.onHostResumed()
        assertEquals(SplashStage.COMPLETED, vm.uiState.value.stage)
    }
}
