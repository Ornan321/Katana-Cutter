package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KatanaUiRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `main activity launches finishes splash and navigates across all primary tabs and modals`() {
        // Avancer le looper & l'horloge Compose pour laisser l'écran de démarrage (et repli JVM sans codec) se fermer proprement
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(250))
            composeRule.mainClock.advanceTimeBy(250L)
            composeRule.onAllNodesWithTag("splash_overlay").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()

        // 1. Vérifier les éléments clés de l'Atelier (y compris dossier sortie et bascule rapide CBZ/Dossier)
        composeRule.onNodeWithTag("header_grouping_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("studio_export_folder_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("studio_export_cbz_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("action_add_files_button").assertIsDisplayed()
        composeRule.onNodeWithTag("action_extract_folder_button").assertIsDisplayed()
        composeRule.onNodeWithTag("action_cut_button").assertIsDisplayed()

        // 2. Basculer le regroupement dans le header et le mode CBZ dans l'atelier
        composeRule.onNodeWithTag("header_grouping_toggle").performClick()
        composeRule.onNodeWithTag("studio_export_cbz_toggle").performClick()
        composeRule.waitForIdle()

        // 3. Ouvrir le guide d'aide puis le fermer
        composeRule.onNodeWithTag("header_help_button").performClick()
        composeRule.onNodeWithText("GUIDE & AIDE UTILISATEUR").assertIsDisplayed()
        composeRule.onNodeWithText("Fermer").performClick()

        // 4. Naviguer vers Projets & Historique
        composeRule.onNodeWithTag("nav_projects").performClick()
        composeRule.onNodeWithText("PROJETS SAUVEGARDÉS").assertIsDisplayed()

        // 5. Naviguer vers Moniteur (et scroller jusqu'au partage des logs)
        composeRule.onNodeWithTag("nav_monitor").performClick()
        composeRule.onNodeWithText("STATUT DU TRAITEMENT").assertIsDisplayed()
        composeRule.onNodeWithTag("share_logs_button").performScrollTo().assertIsDisplayed()

        // 6. Naviguer vers Paramètres et vérifier les nouvelles sections (CBZ, Doubles pages, Threads CPU, Enregistrer)
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.onNodeWithText("PROFILS DE DÉCOUPE").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list").performScrollToIndex(1)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting_font_OTAKU_MODERN").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list").performScrollToIndex(5)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting_export_cbz_switch").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list").performScrollToIndex(6)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting_cut_mode_MANUAL").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("setting_double_page_RTL").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list").performScrollToIndex(7)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting_threads_4").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list").performScrollToIndex(9)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_save_button").performScrollTo().assertIsDisplayed()

        // 7. Revenir à l'Atelier
        composeRule.onNodeWithTag("nav_studio").performClick()
        composeRule.onNodeWithTag("action_cut_button").assertIsDisplayed()
    }
}
