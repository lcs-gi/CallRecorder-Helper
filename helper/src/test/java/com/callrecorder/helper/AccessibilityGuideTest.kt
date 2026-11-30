package com.callrecorder.helper

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.ui.CallRecorderTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Tutoriel d'activation du service : affiché tant que le service est inactif, premier texte visible au repos. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w393dp-h1200dp")
class AccessibilityGuideTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun visibleTantQueLeServiceEstInactif() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_title)).assertIsDisplayed()
    }

    @Test
    fun premierTexteVisibleEnModeImmobile() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_step_restricted)).assertIsDisplayed()
    }

    @Test
    fun disparaitQuandLeServiceDevientActif() {
        var enabled by mutableStateOf(false)
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = enabled, still = true) } }
        compose.onNodeWithText(text(R.string.guide_title)).assertIsDisplayed()
        enabled = true
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.guide_title)).assertDoesNotExist()
    }

    @Test
    fun toucherPasseALEtapeSuivante() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_step_restricted)).performClick()
        compose.onNodeWithText(text(R.string.guide_step_menu)).assertIsDisplayed()
    }
}
