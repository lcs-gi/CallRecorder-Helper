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
    private val main = Finalize.LogEntry("+33611111111", CallLog.Calls.INCOMING_TYPE, start)
    private val second = Finalize.LogEntry("+33622222222", CallLog.Calls.OUTGOING_TYPE, start + 30_000)

    @Test fun secondParticipantWrittenRightAfterMainIsStillRead() = runBlocking {
        var calls = 0
        val r = CallLogPoll.participants(start, end, pause = {}) {
            calls++
            if (calls == 1) listOf(main) else listOf(main, second)
        }
        assertEquals(listOf("+33611111111", "+33622222222"), r.map { it.number })
    }

    @Test fun noMainEntryGivesEmptyAfterRetries() = runBlocking {
        var calls = 0
        val r = CallLogPoll.participants(start, end, pause = {}) { calls++; emptyList() }
        assertEquals(emptyList<Finalize.LogEntry>(), r)
        assertEquals(5, calls)
    }

    private fun sure(vararg entries: Finalize.LogEntry, direction: Direction = Direction.INCOMING) =
        CallLogPoll.sureParticipants(entries.toList(), start, end, direction).map { it.number }

    @Test fun aLaReprise_uneSeuleLigneDuBonSensAuBonMoment() {
        assertEquals(listOf("+33611111111"), sure(main.copy(date = start - 40_000)))
        assertEquals(listOf("+33611111111", "+33622222222"), sure(main, second))
    }

    @Test fun aLaReprise_rienDeSurRienDuTout() {
        assertEquals("autre sens", emptyList<String>(), sure(main, direction = Direction.OUTGOING))
        assertEquals("sens inconnu", emptyList<String>(), sure(main, direction = Direction.UNKNOWN))
        assertEquals("trop tôt", emptyList<String>(), sure(main.copy(date = start - 100_000)))
        assertEquals("trop tard", emptyList<String>(), sure(main.copy(date = start + 20_000)))
        assertEquals("deux candidats", emptyList<String>(), sure(main, main.copy(number = "+33633333333", date = start - 30_000)))
        // Un appel sortant est écrit au moment où il est composé, pas une minute avant.
        val dialed = Finalize.LogEntry("+33611111111", CallLog.Calls.OUTGOING_TYPE, start - 40_000)
        assertEquals("sortant trop ancien", emptyList<String>(), sure(dialed, direction = Direction.OUTGOING))
    }
}
