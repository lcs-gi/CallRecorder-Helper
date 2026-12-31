package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.provider.CallLog
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.AppSettings
import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import com.callrecorder.core.LiveCall
import com.callrecorder.core.Recording
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Helper relancé en plein appel : retour au repos inconnu, seule la ligne d'un appel alors en cours est sûre. */
@RunWith(RobolectricTestRunner::class)
class RelanceEnPleinAppelTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val start = 1_700_000_000_000L
    private val end = start + 30_000
    private val incoming = CallLog.Calls.INCOMING_TYPE

    /** Commencé avant la relance, encore en cours à ce moment. */
    private val ongoing = Finalize.LogEntry("+33639980001", incoming, start - 20_000, durationS = 45)

    @Before fun setUp() {
        AppLink.restart()
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
    }

    @After fun tearDown() = AppLink.restart()

    private fun read(log: (Int) -> List<Finalize.LogEntry>) = runBlocking {
        var calls = 0
        CallLogPoll.participants(start, end, after = null, pause = {}) { log(++calls) }.map { it.number }
    }

    @Test fun ligneDeLAppelEnCoursAcceptee() =
        assertEquals(listOf("+33639980001"), read { listOf(ongoing) })

    @Test fun appelLongCommenceBienAvant() = assertEquals(
        listOf("+33639980001"), read { listOf(ongoing.copy(date = start - 1_800_000, durationS = 1_900)) },
    )

    @Test fun appelFiniAvantLaRelanceRefuse() {
        assertEquals(emptyList<String>(), read { listOf(ongoing.copy(durationS = 15)) })
        // La durée est arrondie à la seconde : moins d'une seconde de dépassement ne prouve rien.
        assertEquals(emptyList<String>(), read { listOf(ongoing.copy(date = start - 20_000, durationS = 21)) })
        assertEquals(listOf("+33639980001"), read { listOf(ongoing.copy(date = start - 20_000, durationS = 22)) })
    }

    @Test fun ligneDateeApresLaRelanceRefusee() =
        assertEquals(emptyList<String>(), read { listOf(ongoing.copy(date = start + 2_000)) })

    @Test fun manqueRefuse() =
        assertEquals(emptyList<String>(), read { listOf(ongoing.copy(type = CallLog.Calls.MISSED_TYPE)) })

    @Test fun doubleAppelLesDeuxEnCoursResteInconnu() {
        val second = ongoing.copy(number = "+33639980002", date = start - 5_000)
        assertEquals(emptyList<String>(), read { listOf(ongoing, second) })
        // La seconde ligne écrite juste après la première : toujours inconnu.
        assertEquals(emptyList<String>(), read { if (it == 1) listOf(ongoing) else listOf(ongoing, second) })
    }

    @Test fun appelArriveApresLaRelanceAjouteAuxParticipants() {
        val later = Finalize.LogEntry("+33639980002", incoming, start + 5_000, durationS = 10)
        assertEquals(listOf("+33639980001", "+33639980002"), read { listOf(ongoing, later) })
    }

    @Test fun repriseSensInconnuSeuleLaLigneEnCoursEstPrise() {
        val entries = listOf(ongoing)
        fun sure(direction: Direction) =
            CallLogPoll.sureParticipants(entries, start, end, direction, after = null).map { it.number }
        assertEquals(listOf("+33639980001"), sure(Direction.UNKNOWN))
        assertEquals(listOf("+33639980001"), sure(Direction.INCOMING))
        assertEquals(emptyList<String>(), sure(Direction.OUTGOING))
    }

    /** A dure depuis 60 min ; B, pris en attente, a fini avant la relance : il n'est pas dans l'enregistrement. */
    private val long = Finalize.LogEntry("+33639980001", incoming, start - 1_800_000, durationS = 1_900)
    private fun waiting(endedBeforeS: Long) = Finalize.LogEntry(
        "+33639980002", incoming, start - (endedBeforeS + 600) * 1000, durationS = 600,
    )

    @Test fun appelEnAttenteFiniBienAvantLaRelanceIgnore() {
        assertEquals(listOf("+33639980001"), read { listOf(long, waiting(endedBeforeS = 600)) })
        assertEquals(
            listOf("+33639980001"),
            CallLogPoll.sureParticipants(listOf(long, waiting(600)), start, end, Direction.UNKNOWN, after = null).map { it.number },
        )
    }

    /** La sonnerie n'est pas dans la durée : impossible de prouver que B n'était pas encore là. */
    @Test fun appelFiniPeuAvantLaRelanceCorrespondantInconnu() {
        assertEquals(emptyList<String>(), read { listOf(long, waiting(endedBeforeS = 5)) })
        assertEquals(
            emptyList<String>(),
            CallLogPoll.sureParticipants(listOf(long, waiting(5)), start, end, Direction.INCOMING, after = null).map { it.number },
        )
    }

    /** A sortant : 30 s de tonalité hors durée, commencé avant B ; il raccroche peu après la relance. */
    @Test fun ligneAnterieureALaPrincipaleNonProuveeCorrespondantInconnu() {
        val dialed = Finalize.LogEntry("+33639980001", CallLog.Calls.OUTGOING_TYPE, start - 100_000, durationS = 90)
        val taken = Finalize.LogEntry("+33639980002", incoming, start - 40_000, durationS = 70)
        assertEquals(emptyList<String>(), read { listOf(dialed, taken) })
        assertEquals(
            emptyList<Finalize.LogEntry>(),
            CallLogPoll.sureParticipants(listOf(dialed, taken), start, end, Direction.UNKNOWN, after = null),
        )
    }

    @Test fun retourAuReposConnuLAutreLigneResteAjoutee() = runBlocking {
        // La principale est la plus proche du décroché : la ligne antérieure, datée avant lui, ne change rien ici.
        val found = CallLogPoll.participants(start, end, after = start - 2_000_000, pause = {}) {
            listOf(
                Finalize.LogEntry("+33639980003", incoming, start - 1_000),
                Finalize.LogEntry("+33639980001", incoming, start + 100),
                Finalize.LogEntry("+33639980002", incoming, start + 5_000),
            )
        }
        assertEquals(listOf("+33639980001", "+33639980002"), found.map { it.number })
    }

    @Test fun deuxLignesEnCoursDeSensOpposesRienDeSur() {
        val outgoing = ongoing.copy(number = "+33639980002", type = CallLog.Calls.OUTGOING_TYPE, date = start - 5_000)
        for (direction in listOf(Direction.INCOMING, Direction.OUTGOING)) {
            assertEquals(
                direction.name, emptyList<Finalize.LogEntry>(),
                CallLogPoll.sureParticipants(listOf(ongoing, outgoing), start, end, direction, after = null),
            )
        }
    }

    @Test fun finDAppelRetrouveSensEtNumero() {
        FakeCallLog.install(arrayOf("+33639980001", incoming, start - 20_000, 45L))
        val received = mutableListOf<Recording>()
        AppLink.port = AppLink.Port({ true }, { _, _, _ -> }, { _, json -> received += Recording.fromJson(JSONObject(json)) })
        val part = File(AppLink.pendingDir(context), "recording_$start.m4a.part").apply { writeText("audio") }

        runBlocking {
            CallSession.finish(context, LiveCall(start, Direction.UNKNOWN), part, ByteArray(0), false, null, end, AppSettings(), after = null)
        }

        assertEquals(listOf(Direction.INCOMING to "+33639980001"), received.map { it.direction to it.number })
    }
}
