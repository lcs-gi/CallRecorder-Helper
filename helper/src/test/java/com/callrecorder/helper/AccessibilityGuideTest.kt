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

/** Tutoriel d'activation du service : affiché tant que le service est inactif, étape 1 au repos. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w393dp-h1200dp")
class AccessibilityGuideTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private val appName get() = text(R.string.app_name)

    @Test
    fun visibleTantQueLeServiceEstInactif() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_title)).assertIsDisplayed()
    }

    @Test
    fun etapeUnSurQuatreEtSaLegendeAuRepos() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_progress, 1, 4)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.guide_step_1)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.guide_mock_installed)).assertIsDisplayed()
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
    fun toucherPasseALEtapeDeux() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        compose.onNodeWithText(text(R.string.guide_step_1)).performClick()
        compose.onNodeWithText(text(R.string.guide_progress, 2, 4)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.guide_step_2, appName)).assertIsDisplayed()
    }

    @Test
    fun quatreEtapesPuisRetourALEtapeUn() {
        compose.setContent { CallRecorderTheme { AccessibilityGuideSection(accessibilityEnabled = false, still = true) } }
        repeat(3) { compose.onNodeWithText(text(R.string.guide_progress, it + 1, 4)).performClick() }
        compose.onNodeWithText(text(R.string.guide_step_4)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.guide_mock_deny)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.guide_progress, 4, 4)).performClick()
        compose.onNodeWithText(text(R.string.guide_progress, 1, 4)).assertIsDisplayed()
    }
}
