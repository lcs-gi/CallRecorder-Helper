package com.callrecorder.helper

import android.provider.CallLog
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
}
