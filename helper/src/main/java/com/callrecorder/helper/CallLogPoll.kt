package com.callrecorder.helper

import com.callrecorder.core.Finalize
import kotlinx.coroutines.delay

/** Lecture du journal d'appels après le raccroché, avec les retards d'écriture du téléphone. */
object CallLogPoll {
    private const val ATTEMPTS = 5
    private const val PAUSE_MS = 800L

    /**
     * Participants, principal en premier. Le journal est écrit avec un peu de retard : on attend la ligne principale
     * (5 essais), puis on relit une dernière fois, car la ligne d'un autre participant peut arriver juste après.
     */
    suspend fun participants(
        callStart: Long,
        callEnd: Long,
        pause: suspend () -> Unit = { delay(PAUSE_MS) },
        query: () -> List<Finalize.LogEntry>,
    ): List<Finalize.LogEntry> {
        var entries = emptyList<Finalize.LogEntry>()
        var main: Finalize.LogEntry? = null
        for (attempt in 0 until ATTEMPTS) {
            pause()
            entries = query()
            main = Finalize.pickLogEntry(entries, callStart)
            if (main != null) break
        }
        if (main == null) return emptyList()
        pause()
        val later = query()
        val laterMain = Finalize.pickLogEntry(later, callStart)
        if (laterMain != null) { entries = later; main = laterMain }
        return Finalize.pickParticipants(entries, main, callEnd)
    }
}
