package com.callrecorder.helper

import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import kotlinx.coroutines.delay

/** Lecture du journal d'appels après le raccroché, avec les retards d'écriture du téléphone. */
object CallLogPoll {
    private const val ATTEMPTS = 5
    private const val PAUSE_MS = 800L

    /**
     * Reprise longtemps après l'appel : mêmes bornes qu'en fin d'appel, et la ligne doit être la seule du même sens.
     * Sans certitude (sens inconnu, aucune ligne, plusieurs candidates), rien.
     */
    fun sureParticipants(
        entries: List<Finalize.LogEntry>, callStart: Long, callEnd: Long, direction: Direction, after: Long?,
    ): List<Finalize.LogEntry> {
        // Sans retour au repos connu, la ligne est prouvée par son chevauchement : le sens n'est pas nécessaire.
        if (direction == Direction.UNKNOWN && after != null) return emptyList()
        val found = Finalize.candidates(entries, callStart, after, callEnd)
        // Retour au repos inconnu : une seule ligne en cours, tous sens confondus, avant de regarder le sens.
        val main = if (after == null) {
            found.singleOrNull()?.takeIf { direction == Direction.UNKNOWN || Finalize.direction(it.type) == direction }
        } else {
            found.singleOrNull { Finalize.direction(it.type) == direction }
        } ?: return emptyList()
        return Finalize.pickParticipants(entries, main, callEnd, resumedAt = callStart.takeIf { after == null })
    }

    /**
     * Participants, principal en premier. Le journal est écrit avec un peu de retard : on attend la ligne principale
     * (5 essais), puis on relit une dernière fois, car la ligne d'un autre participant peut arriver juste après.
     */
    suspend fun participants(
        callStart: Long,
        callEnd: Long,
        after: Long?,
        pause: suspend () -> Unit = { delay(PAUSE_MS) },
        query: () -> List<Finalize.LogEntry>,
    ): List<Finalize.LogEntry> {
        var entries = emptyList<Finalize.LogEntry>()
        var main: Finalize.LogEntry? = null
        for (attempt in 0 until ATTEMPTS) {
            pause()
            entries = query()
            main = Finalize.pickLogEntry(entries, callStart, after, callEnd)
            if (main != null) break
        }
        if (main == null) return emptyList()
        pause()
        val later = query()
        val laterMain = Finalize.pickLogEntry(later, callStart, after, callEnd)
        if (laterMain != null) { entries = later; main = laterMain }
        // Retour au repos inconnu : une seconde ligne en cours apparue entre-temps enlève toute certitude.
        else if (after == null) return emptyList()
        return Finalize.pickParticipants(entries, main, callEnd, resumedAt = callStart.takeIf { after == null })
    }
}
