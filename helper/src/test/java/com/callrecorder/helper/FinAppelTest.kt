package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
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
            CallSession.finish(context, call, part, ByteArray(0), false, null, call.startedAt + 8_000, settings, call.startedAt - 60_000) { _, _ -> resolve() }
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

    @Test fun reglesImpossiblesAVerifierAudioRemisCommeRecupere() {
        for (settings in listOf(never, AppSettings(filter = RecordFilter.CONTACTS))) {
            val part = finish(settings) { error("panne") }

            assertEquals("rien de connu : gardé sans certitude", "Recovered call", queued().single().contactName)
            assertTrue(!part.exists())
            assertEquals(0, notes().size)
            dir.listFiles()!!.forEach { it.delete() }
        }
    }

    private val restrictive = AppSettings(filter = RecordFilter.CONTACTS)

    private fun notes() = dir.list()!!.filter { it.contains(".info") }

    private fun part(text: String = "audio") =
        File(dir, "recording_${call.startedAt}.m4a.part").apply { writeText(text) }

    private fun note(settings: AppSettings = AppSettings()) = CallNote(call.startedAt, Direction.INCOMING, settings)

    /** Le Helper redémarre bien plus tard : la mémoire est perdue, le disque reste. */
    private fun resume(log: (Context, Long, Long, Direction, Long?) -> List<CallInfo> = { _, _, _, _, _ -> emptyList() }): List<Recording> {
        AppLink.restart()
        AppLink.readLog = log
        val received = mutableListOf<Recording>()
        AppLink.port = AppLink.Port({ true }, { _, _, _ -> }, { _, json -> received += Recording.fromJson(JSONObject(json)) })
        AppLink.readDurationMs = { if (it.readText().startsWith("audio")) 8_000 else null }
        dir.listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 7 * 3_600_000L) }
        AppLink.cleanup(context)
        AppLink.deliver(context)
        return received
    }

    private fun assertEmptyQueue() = assertEquals(emptyList<String>(), dir.list()!!.toList())

    /** L'état du disque est photographié à chaque étape, puis repris comme après un arrêt à ce moment. */
    private fun statesDuringFinish(settings: AppSettings): Map<String, Map<String, ByteArray>> {
        val states = mutableMapOf<String, Map<String, ByteArray>>()
        CallNotes.write(part(), note(settings))
        AppLink.checkpoint = { step -> states[step] = dir.listFiles()!!.associate { it.name to it.readBytes() } }
        finish(settings) { listOf(known) }
        AppLink.checkpoint = {}
        return states
    }

    private fun restore(state: Map<String, ByteArray>) {
        dir.listFiles()!!.forEach { it.delete() }
        state.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
    }

    @Test fun arretAChaqueEtapeAppelAGarder() {
        val states = statesDuringFinish(AppSettings())
        assertEquals(setOf("correspondant", "decision", "draft", "wave", "audio", "card"), states.keys)

        for ((step, state) in states) {
            restore(state)
            val received = resume()

            assertEquals(step, listOf("0199000001"), received.map { it.number })
            assertEquals(step, Direction.INCOMING, received.single().direction)
            assertEquals(step, call.startedAt, received.single().startedAt)
            assertEmptyQueue()
        }
    }

    @Test fun jamaisApresLectureDuCorrespondantNeReapparaitPas() {
        val states = statesDuringFinish(never)
        assertEquals(setOf("correspondant", "decision"), states.keys)

        for ((step, state) in states) {
            restore(state)
            assertEquals(step, emptyList<Recording>(), resume())
            assertEmptyQueue()
        }
    }

    @Test fun jamaisAvantLectureDuCorrespondantAudioGarde() {
        CallNotes.write(part(), note(never))

        val got = resume().single()

        assertNull(got.number)
        assertEquals("Recovered call", got.contactName)
        assertEquals(Direction.INCOMING, got.direction)
        assertEquals(call.startedAt, got.startedAt)
        assertEmptyQueue()
    }

    @Test fun appelEcarteIllisibleEffaceCommeLesAutres() {
        CallNotes.write(part("???"), note(never).copy(participants = listOf(known), keep = false))

        assertEquals(emptyList<Recording>(), resume())
        assertEmptyQueue()
    }

    @Test fun ficheDAppelAbimee() {
        part()
        File(dir, "recording_${call.startedAt}.m4a.part.info").writeText("{\"start\":")
        File(dir, "recording_${call.startedAt}.m4a.part.info.new").writeText("{")

        assertEquals("Recovered call", resume().single().contactName)
        assertEmptyQueue()
    }

    @Test fun ficheSeuleNettoyeeSansToucherALAppelEnCours() {
        CallNotes.write(File(dir, "recording_1.m4a.part"), note())
        val current = part("en cours")
        CallNotes.write(current, note(restrictive))

        AppLink.cleanup(context)

        assertEquals(listOf(current.name, current.name + ".info"), dir.list()!!.sorted())
        assertEquals(restrictive.filter, CallNotes.read(current)!!.settings.filter)
    }

    @Test fun ficheDAppelImpossibleAEcrire() {
        val part = part()
        CallNotes.write(part, note())
        AppLink.openOutput = { throw java.io.IOException("open failed: ENOSPC (No space left on device)") }

        CallNotes.write(part, note().copy(keep = true))

        assertNull("la version précédente reste", CallNotes.read(part)!!.keep)
    }

    @Test fun correspondantInconnuJamaisEfface() {
        for (settings in listOf(never, restrictive, AppSettings(filter = RecordFilter.ONLY_LIST))) {
            val part = finish(settings) { emptyList() }

            val rec = queued().single()
            assertEquals("Number unavailable", rec.contactName)
            assertNull(rec.number)
            assertEquals(Direction.INCOMING, rec.direction)
            assertEquals(call.startedAt, rec.startedAt)
            assertTrue(!part.exists())
            dir.listFiles()!!.forEach { it.delete() }
        }
    }

    @Test fun laFicheDistingueCorrespondantInconnuEtPasEncoreLu() {
        val part = part()
        CallNotes.write(part, note())
        assertNull(CallNotes.read(part)!!.participants)
        CallNotes.write(part, note().copy(participants = emptyList()))
        assertEquals(emptyList<CallInfo>(), CallNotes.read(part)!!.participants)
    }

    @Test fun aLaRepriseLeJournalReluFaitRespecterJamais() {
        for (participants in listOf(null, emptyList<CallInfo>())) {
            var asked: Long? = null
            CallNotes.write(part(), note(never).copy(participants = participants, keep = participants?.let { true }))

            val received = resume { _, start, _, _, _ -> asked = start; listOf(known) }

            assertEquals(emptyList<Recording>(), received)
            assertEquals(call.startedAt, asked)
            assertEmptyQueue()
        }
    }

    @Test fun aLaRepriseLeJournalReluRendLeNumero() {
        CallNotes.write(part(), note())

        val got = resume { _, _, _, _, _ -> listOf(known) }.single()

        assertEquals("0199000001", got.number)
        assertNull(got.contactName)
        assertEquals(Direction.INCOMING, got.direction)
    }

    @Test fun leDernierReposSuitLAppelDansSaFiche() {
        var noted: CallNote? = null
        val part = part()
        AppLink.checkpoint = { if (it == "correspondant") noted = CallNotes.read(part) }
        finish { listOf(known) }

        assertEquals(call.startedAt - 60_000, noted!!.after)
    }

    @Test fun contactIllisibleNeChangeRienACeQuiEstEnvoye() {
        finish { listOf(known.copy(contactUnreadable = true)) }
        val withFlag = JSONObject(dir.listFiles { f -> f.name.endsWith(".json") }!!.single().readText()).keys().asSequence().toSet()
        dir.listFiles()!!.forEach { it.delete() }
        finish { listOf(known) }
        val without = JSONObject(dir.listFiles { f -> f.name.endsWith(".json") }!!.single().readText()).keys().asSequence().toSet()

        assertEquals(without, withFlag)
    }

    @Test fun laFicheGardeContactIllisible() {
        val part = part()
        CallNotes.write(part, note().copy(participants = listOf(known.copy(contactUnreadable = true)), after = 5))

        assertTrue(CallNotes.read(part)!!.participants!!.single().contactUnreadable)
        assertEquals(5L, CallNotes.read(part)!!.after)
    }

    @Test fun disquePleinNotificationPropre() {
        AppLink.openOutput = { throw java.io.IOException("open failed: ENOSPC (No space left on device)") }
        finish { listOf(known) }

        assertEquals(context.getString(R.string.notif_pending_space_text), notification())
    }
}
