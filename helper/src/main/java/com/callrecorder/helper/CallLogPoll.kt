package com.callrecorder.helper

import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import kotlinx.coroutines.delay

/** Lecture du journal d'appels après le raccroché, avec les retards d'écriture du téléphone. */
object CallLogPoll {
    private const val ATTEMPTS = 5
    private const val PAUSE_MS = 800L

    /** Écart sûr entre la ligne du journal et le décroché : un entrant est écrit au début de la sonnerie. */
    private const val SURE_BEFORE_INCOMING_MS = 90_000L
    private const val SURE_BEFORE_OUTGOING_MS = 15_000L

    /**
     * Reprise longtemps après l'appel : une ligne n'est acceptée que si elle est la seule du même sens à la bonne
     * heure. Sans certitude (sens inconnu, aucune ligne, plusieurs candidates), rien.
     */
    fun sureParticipants(
        entries: List<Finalize.LogEntry>, callStart: Long, callEnd: Long, direction: Direction,
    ): List<Finalize.LogEntry> {
        val before = when (direction) {
            Direction.INCOMING -> SURE_BEFORE_INCOMING_MS
            Direction.OUTGOING -> SURE_BEFORE_OUTGOING_MS
            Direction.UNKNOWN -> return emptyList()
        }
        val main = entries.singleOrNull {
            Finalize.direction(it.type) == direction && it.date in (callStart - before)..(callStart + Finalize.LOG_AFTER_MS)
        } ?: return emptyList()
        return Finalize.pickParticipants(entries, main, callEnd)
    }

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
