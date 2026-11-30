package com.callrecorder.helper

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.callrecorder.core.ui.CallRecorderTheme
import com.callrecorder.core.ui.RestrictedSettingsHint
import com.callrecorder.core.ui.SetupStep
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Étape 2 : le bouton d'action vient avant l'encart « Option grisée ? ». */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w393dp-h1200dp")
class SetupStepOrderTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun boutonAvantEncartOptionGrisee() {
        compose.setContent {
            CallRecorderTheme {
                SetupStep(
                    2, Icons.Filled.AccessibilityNew, "Titre", "Texte", done = false, action = "Ouvrir", onAction = {},
                    extra = { androidx.compose.material3.Text("Tutoriel") },
                ) { RestrictedSettingsHint("Option grisée ?", "Détail", "Fiche", {}) }
            }
        }
        val tutorial = compose.onNodeWithText("Tutoriel").fetchSemanticsNode().positionInRoot.y
        val button = compose.onNodeWithText("Ouvrir").fetchSemanticsNode().positionInRoot.y
        val hint = compose.onNodeWithText("Option grisée ?").fetchSemanticsNode().positionInRoot.y
        assertTrue("tutoriel $tutorial avant bouton $button", tutorial < button)
        assertTrue("bouton $button avant encart $hint", button < hint)
    }
}
