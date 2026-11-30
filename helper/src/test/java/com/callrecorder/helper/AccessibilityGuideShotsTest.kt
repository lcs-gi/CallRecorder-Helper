package com.callrecorder.helper

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.callrecorder.core.ui.CallRecorderTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Captures PNG des 4 étapes du tutoriel (clair, plus l'étape 4 en sombre) pour relecture visuelle.
 * N'écrit rien sauf si la variable d'environnement GUIDE_SHOTS_DIR est fournie.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "en-w393dp-h1200dp")
class AccessibilityGuideShotsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun capturesDesQuatreEtapes() {
        val dir = System.getenv("GUIDE_SHOTS_DIR")
        assumeTrue("GUIDE_SHOTS_DIR absent", !dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        var dark by mutableStateOf(false)
        var step by mutableIntStateOf(0)
        compose.setContent {
            CallRecorderTheme(darkTheme = dark) {
                Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    // key : chaque capture repart d'un guide neuf à l'étape voulue, sans ondulation de toucher.
                    key(step) { AccessibilityGuideSection(accessibilityEnabled = false, still = true, initialStep = step) }
                }
            }
        }
        fun shot(name: String) {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(out, name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (i in 0..3) {
            step = i
            shot("etape${i + 1}-clair.png")
        }
        dark = true
        shot("etape4-sombre.png")
    }
}
