package com.callrecorder.helper

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr")
class TypographieTest {
    @Test fun deuxPointsPrecedesDUneEspaceInsecable() {
        val text = ApplicationProvider.getApplicationContext<Context>().getString(R.string.setup_call_log_warning)
        assertTrue(text, "inconnu\u00a0:" in text)
    }
}
