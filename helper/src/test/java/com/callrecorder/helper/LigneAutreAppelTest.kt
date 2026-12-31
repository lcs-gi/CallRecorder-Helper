package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.provider.CallLog
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.AppSettings
import com.callrecorder.core.ContactRule
import com.callrecorder.core.Direction
import com.callrecorder.core.LiveCall
import com.callrecorder.core.Recording
import com.callrecorder.core.RuleKeep
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * A, réglé sur « Jamais », raccroche 20 s avant que B soit pris ; la ligne de B n'est pas écrite. La ligne de A ne
 * doit pas passer pour celle de B : B serait effacé. Numéros de fiction, avec le vrai lecteur du journal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LigneAutreAppelTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val dir get() = AppLink.pendingDir(context)
    private val b = LiveCall(1_700_000_000_000, Direction.INCOMING)
    private val idle = b.startedAt - 20_000
    private val a = "+33639980001"
    private val never = AppSettings(rules = listOf(ContactRule(a, null, null, RuleKeep.NEVER)))

    private fun line(date: Long, type: Int = CallLog.Calls.INCOMING_TYPE) = arrayOf<Any?>(a, type, date)

    @Before fun setUp() {
        AppLink.restart()
        AppLink.port = AppLink.Port({ false }, { _, _, _ -> }, { _, _ -> })
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
    }

    @After fun tearDown() = AppLink.restart()

    private fun part() = File(dir, "recording_${b.startedAt}.m4a.part").apply { writeText("audio") }

    private fun queued(): List<Recording> =
        dir.listFiles { f -> f.name.endsWith(".json") }!!.map { Recording.fromJson(JSONObject(it.readText())) }

    /** Fin d'appel normale, ou secours si la lecture du correspondant échoue. */
    private fun finish(after: Long?, fails: Boolean) = runBlocking {
        val resolver = CallInfoResolver(context)
        CallSession.finish(context, b, part(), ByteArray(0), false, null, b.startedAt + 8_000, never, after) { from, to ->
            if (fails) error("panne") else resolver.resolve(from, to, after)
        }
    }

    private fun resume(after: Long?) {
        CallNotes.write(part(), CallNote(b.startedAt, b.direction, never, after = after))
        AppLink.readDurationMs = { 8_000 }
        part().setLastModified(System.currentTimeMillis() - 7 * 3_600_000L)
        AppLink.cleanup(context)
    }

    private fun assertKeptUnknown() {
        val rec = queued().single()
        assertNull(rec.number)
        assertEquals(Direction.INCOMING, rec.direction)
        assertEquals(0, dir.list()!!.count { it.endsWith(".part") })
    }

    @Test fun ligneDeLAppelPrecedentIgnoreeEnFinDAppel() {
        FakeCallLog.install(line(b.startedAt - 40_000))
        finish(idle, fails = false)
        assertKeptUnknown()
    }

    @Test fun ligneDeLAppelPrecedentIgnoreeAuSecours() {
        FakeCallLog.install(line(b.startedAt - 40_000))
        finish(idle, fails = true)
        assertKeptUnknown()
    }

    @Test fun ligneDeLAppelPrecedentIgnoreeALaReprise() {
        FakeCallLog.install(line(b.startedAt - 40_000))
        resume(idle)
        assertKeptUnknown()
    }

    @Test fun appelManqueJusteAvantIgnore() {
        FakeCallLog.install(line(b.startedAt - 5_000, CallLog.Calls.MISSED_TYPE))
        resume(idle)
        assertKeptUnknown()
    }

    @Test fun serviceDemarreEnPleinAppelCorrespondantInconnu() {
        FakeCallLog.install(line(b.startedAt))
        resume(null)
        assertKeptUnknown()
    }

    @Test fun sonneriePropreAcceptee_jamaisRespecte() {
        FakeCallLog.install(line(b.startedAt - 15_000))
        for (fails in listOf(true, false)) {
            finish(idle, fails)
            assertEquals(emptyList<String>(), dir.list()!!.toList())
        }
        resume(idle)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }
}
