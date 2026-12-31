package com.callrecorder.helper

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Helper tué pendant un appel : il reste un `.part` (MP4 sans index, illisible). Au redémarrage il n'est ni remis
 * ni compté comme en attente, il est effacé après 6 h, et ce qui attendait à côté n'est pas touché.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PartEssaiTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun file(name: String, ageHours: Long): File = File(AppLink.pendingDir(context), name).apply {
        writeText("x")
        assertTrue(setLastModified(System.currentTimeMillis() - ageHours * 3_600_000))
    }

    @Test fun resteDUnHelperTue() {
        val old = file("recording_1.m4a.part", 7)
        val recent = file("recording_2.m4a.part", 1) // peut être l'appel en cours : gardé
        val waiting = listOf("abc.m4a", "abc.wave", "abc.json").map { file(it, 48) }

        assertEquals(1, AppLink.pendingCount(context))
        AppLink.cleanup(context)

        assertFalse("reste de plus de 6 h effacé", old.exists())
        assertTrue("reste récent gardé", recent.exists())
        waiting.forEach { assertTrue("${it.name} attend toujours", it.exists()) }
        assertEquals(1, AppLink.pendingCount(context))
    }
}
