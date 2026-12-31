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
 * ni compté comme en attente, il est effacé après 7 jours (6 h s'il est vide), et ce qui attendait à côté n'est pas touché.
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
        // Illisible : peut n'être qu'une panne passagère du service média, gardé 7 jours.
        val old = file("recording_1.m4a.part", 7 * 24 + 1)
        val unreadable = file("recording_3.m4a.part", 7)
        val empty = file("recording_4.m4a.part", 7).apply { writeText(""); setLastModified(System.currentTimeMillis() - 7 * 3_600_000) }
        val recent = file("recording_2.m4a.part", 1) // peut être l'appel en cours : gardé
        val waiting = listOf("abc.m4a", "abc.wave", "abc.json").map { file(it, 48) }

        assertEquals(1, AppLink.pendingCount(context))
        AppLink.cleanup(context)

        assertFalse("illisible de plus de 7 jours effacé", old.exists())
        assertTrue("illisible plus récent gardé", unreadable.exists())
        assertFalse("vide de plus de 6 h effacé", empty.exists())
        assertTrue("reste récent gardé", recent.exists())
        waiting.forEach { assertTrue("${it.name} attend toujours", it.exists()) }
        assertEquals(1, AppLink.pendingCount(context))
    }
}
