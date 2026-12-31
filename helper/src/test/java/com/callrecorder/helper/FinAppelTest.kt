package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.ContactRule
import com.callrecorder.core.Direction
import com.callrecorder.core.LiveCall
import com.callrecorder.core.RecordFilter
import com.callrecorder.core.Recording
import com.callrecorder.core.RuleKeep
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Fin d'appel en échec avant la mise en file, et notification d'une remise en attente. Données inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FinAppelTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val dir get() = AppLink.pendingDir(context)
    private val call = LiveCall(1_700_000_000_000, Direction.INCOMING)
    private val known = CallInfo("0199000001", Direction.INCOMING, null, false)

    @Before fun setUp() {
        AppLink.restart()
        AppLink.port = AppLink.Port(trusted = { false }, send = { _, _, _ -> }, insert = { _, _ -> })
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() = AppLink.restart()

    private fun finish(settings: AppSettings = AppSettings(), resolve: () -> List<CallInfo>): File {
        val part = File(dir, "recording_${call.startedAt}.m4a.part").apply { writeText("audio") }
        runBlocking {
            CallSession.finish(context, call, part, ByteArray(0), false, null, call.startedAt + 8_000, settings) { _, _ -> resolve() }
        }
        return part
    }

    private fun queued(): List<Recording> =
        dir.listFiles { f -> f.name.endsWith(".json") }!!.map { Recording.fromJson(JSONObject(it.readText())) }

    private fun notification() = shadowOf(context.getSystemService(NotificationManager::class.java))
        .allNotifications.map { shadowOf(it).contentText.toString() }.singleOrNull()

    private val never = AppSettings(rules = listOf(ContactRule("0199000001", null, null, RuleKeep.NEVER)))

    @Test fun correspondantIllisibleEnregistreAvecLeSensEtLeDebut() {
        val part = finish { error("journal d'appels en panne") }

        val rec = queued().single()
        assertEquals(Direction.INCOMING, rec.direction)
        assertEquals(call.startedAt, rec.startedAt)
        assertEquals(8_000, rec.durationMs)
        assertNull(rec.number)
        assertEquals("Recovered call", rec.contactName)
        assertTrue(!part.exists())
        assertEquals(context.getString(R.string.notif_pending_text), notification())
    }

    @Test fun erreurApresLeCorrespondantGardeLeNumero() {
        AppLink.checkpoint = { if (it == "draft") { AppLink.checkpoint = {}; error("panne") } }
        finish { listOf(known) }

        assertEquals("0199000001", queued().single().number)
        assertEquals(1, AppLink.pendingCount(context))
    }

    @Test fun appelExcluParUneRegleJamaisMisEnFile() {
        var reads = 0
        val flaky = object : AbstractList<CallInfo>() {
            override val size = 1
            override fun get(index: Int): CallInfo = if (reads++ == 0) error("panne") else known
        }
        val part = finish(never) { flaky }

        assertEquals(0, AppLink.pendingCount(context))
        assertTrue(!part.exists())
    }

    @Test fun reglesImpossiblesAVerifierRienNEstMisEnFile() {
        for (settings in listOf(never, AppSettings(filter = RecordFilter.CONTACTS))) {
            val part = finish(settings) { error("panne") }

            assertEquals(0, AppLink.pendingCount(context))
            assertTrue("gardé, rien n'est effacé sans certitude", part.exists())
        }
    }

    @Test fun disquePleinNotificationPropre() {
        AppLink.openOutput = { throw java.io.IOException("open failed: ENOSPC (No space left on device)") }
        finish { listOf(known) }

        assertEquals(context.getString(R.string.notif_pending_space_text), notification())
    }
}
