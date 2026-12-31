package com.callrecorder.helper

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.ContactRule
import com.callrecorder.core.Contract
import com.callrecorder.core.Direction
import com.callrecorder.core.LiveCall
import com.callrecorder.core.RuleKeep
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Fournisseur de l'application : échoue [failures] fois avant de répondre. */
class FakeAppSettings : ReadOnlyProvider() {
    companion object {
        var failures = 0
        var reads = 0
        var json = ""

        fun install(settings: AppSettings, failures: Int = 0) {
            json = settings.toJson()
            this.failures = failures
            reads = 0
            Robolectric.buildContentProvider(FakeAppSettings::class.java).create(Contract.AUTHORITY)
        }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        // Application d'avant la correction, interrogée pendant son démarrage.
        if (++reads <= failures) throw UninitializedPropertyAccessException("lateinit property settings")
        return MatrixCursor(arrayOf(Contract.COLUMN_JSON)).apply { addRow(arrayOf<Any>(json)) }
    }
}

/** Lecture des réglages : une règle « Jamais » récente ne se perd pas parce que l'application démarrait. */
@RunWith(RobolectricTestRunner::class)
class ReglagesAppliTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val never = AppSettings(rules = listOf(ContactRule("+33639980001", "Essai", null, RuleKeep.NEVER)))
    private val caller = CallInfo("+33639980001", Direction.INCOMING, null, false)

    @Before fun setUp() {
        AppLink.restart()
        AppLink.port = AppLink.Port(trusted = { true }, send = { _, _, _ -> }, insert = { _, _ -> })
    }

    @After fun tearDown() = AppLink.restart()

    private fun journal() = File(context.filesDir, "journal.txt").let { if (it.exists()) it.readText() else "" }

    @Test fun echecPuisSuccesDonneLesReglagesDeLApplication() {
        FakeAppSettings.install(never, failures = 1)

        assertEquals(never.rules, AppLink.settings(context).rules)
        assertFalse(journal(), "derniers connus" in journal())
    }

    @Test fun echecDurableSertLeCacheApresUnNombreBorneDEssaisEtLeDit() {
        FakeAppSettings.install(never)
        AppLink.settings(context)
        FakeAppSettings.install(AppSettings(), failures = 100)

        assertEquals(never.rules, AppLink.settings(context).rules)
        assertTrue("essais : ${FakeAppSettings.reads}", FakeAppSettings.reads in 2..5)
        assertTrue(journal(), "derniers connus" in journal())
        assertFalse(journal(), "639980001" in journal() || "Essai" in journal())
    }

    private fun finish(atStart: AppSettings): File {
        val call = LiveCall(1_700_000_000_000L, Direction.INCOMING)
        val part = File(AppLink.pendingDir(context), "recording_${call.startedAt}.m4a.part").apply { writeText("audio") }
        runBlocking {
            CallSession.finish(context, call, part, ByteArray(0), false, null, call.startedAt + 8_000, atStart, call.startedAt - 60_000) { _, _ -> listOf(caller) }
        }
        return part
    }

    @Test fun laRegleEstReluAvantDeJuger() {
        FakeAppSettings.install(never)

        val part = finish(AppSettings())

        assertFalse(part.exists())
        assertEquals(0, AppLink.pendingCount(context))
    }

    @Test fun leJournalDitQuandLaRegleNeVientQueDeLaRelecture() {
        FakeAppSettings.install(never)
        finish(never)
        assertFalse(journal(), "différents de ceux du décroché" in journal())

        finish(AppSettings())
        assertTrue(journal(), "différents de ceux du décroché" in journal())
        assertFalse(journal(), "639980001" in journal() || "Essai" in journal())
    }

    @Test fun relectureImpossibleLesDerniersReglagesConnusSAppliquent() {
        FakeAppSettings.install(never)
        AppLink.settings(context)
        FakeAppSettings.install(AppSettings(), failures = 100)

        finish(AppSettings())

        assertEquals(0, AppLink.pendingCount(context))
        assertTrue(journal(), "derniers connus" in journal())
    }
}
