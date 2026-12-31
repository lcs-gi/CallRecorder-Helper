package com.callrecorder.helper

import android.provider.CallLog
import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Lecture du journal d'appels après le raccroché : numéros fictifs. */
class CallLogPollTest {
    private val start = 1_000_000L
    private val end = start + 60_000
    private val main = Finalize.LogEntry("+33639980001", CallLog.Calls.INCOMING_TYPE, start)
    private val second = Finalize.LogEntry("+33639980002", CallLog.Calls.OUTGOING_TYPE, start + 30_000)

    @Test fun secondParticipantWrittenRightAfterMainIsStillRead() = runBlocking {
        var calls = 0
        val r = CallLogPoll.participants(start, end, after = 0, pause = {}) {
            calls++
            if (calls == 1) listOf(main) else listOf(main, second)
        }
        assertEquals(listOf("+33639980001", "+33639980002"), r.map { it.number })
    }

    @Test fun noMainEntryGivesEmptyAfterRetries() = runBlocking {
        var calls = 0
        val r = CallLogPoll.participants(start, end, after = 0, pause = {}) { calls++; emptyList() }
        assertEquals(emptyList<Finalize.LogEntry>(), r)
        assertEquals(5, calls)
    }

    private fun sure(vararg entries: Finalize.LogEntry, direction: Direction = Direction.INCOMING, after: Long? = 0) =
        CallLogPoll.sureParticipants(entries.toList(), start, end, direction, after).map { it.number }

    @Test fun aLaReprise_uneSeuleLigneDuBonSensAuBonMoment() {
        assertEquals(listOf("+33639980001"), sure(main.copy(date = start - 40_000)))
        assertEquals(listOf("+33639980001", "+33639980002"), sure(main, second))
    }

    @Test fun aLaReprise_rienDeSurRienDuTout() {
        assertEquals("autre sens", emptyList<String>(), sure(main, direction = Direction.OUTGOING))
        assertEquals("sens inconnu", emptyList<String>(), sure(main, direction = Direction.UNKNOWN))
        assertEquals("trop tôt", emptyList<String>(), sure(main.copy(date = start - 130_000)))
        assertEquals("trop tard", emptyList<String>(), sure(main.copy(date = start + 20_000)))
        assertEquals("deux candidats", emptyList<String>(), sure(main, main.copy(number = "+33639980003", date = start - 30_000)))
        assertEquals("avant le retour au repos", emptyList<String>(), sure(main.copy(date = start - 30_000), after = start - 20_000))
        assertEquals("repos inconnu", emptyList<String>(), sure(main, after = null))
    }

    private fun read(callEnd: Long = end, after: Long? = start - 60_000, log: (Int) -> List<Finalize.LogEntry>) = runBlocking {
        var calls = 0
        CallLogPoll.participants(start, callEnd, after, pause = {}) { log(++calls) }.map { it.number }
    }

    private val previous = Finalize.LogEntry("+33639980009", CallLog.Calls.INCOMING_TYPE, start - 30_000)

    @Test fun previousCallEndedBeforeIdleIsNeverTaken() =
        assertEquals(emptyList<String>(), read(after = start - 20_000) { listOf(previous) })

    @Test fun ownLineAtThirdReadIsFound() = assertEquals(
        listOf("+33639980001"),
        read(after = start - 20_000) { if (it < 3) listOf(previous) else listOf(main, previous) },
    )

    @Test fun missedRejectedBlockedAndVoicemailAreNotTheCall() {
        for (type in listOf(
            CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE, CallLog.Calls.VOICEMAIL_TYPE,
        )) assertEquals("type $type", emptyList<String>(), read { listOf(main.copy(type = type, date = start - 5_000)) })
        assertEquals("type de fabricant gardé", listOf("+33639980001"), read { listOf(main.copy(type = 100)) })
    }

    @Test fun fortySecondsOfRingingAccepted() =
        assertEquals(listOf("+33639980001"), read { listOf(main.copy(date = start - 40_000)) })

    @Test fun lineDialedAfterAShortCallRefused() =
        assertEquals(emptyList<String>(), read(callEnd = start + 5_000) { listOf(main.copy(date = start + 8_000)) })

    @Test fun serviceStartedDuringTheCallKnowsNothing() =
        assertEquals(emptyList<String>(), read(after = null) { listOf(main) })
}
