package com.callrecorder.helper

import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Finalize
import com.callrecorder.core.RuleKeep

/** Décision de fin d'appel ; [journal] ne contient ni numéro ni nom. */
data class CallEndVerdict(val keep: Boolean, val journal: String)

/** Fin d'appel pure (sans Android), pour être testée : applique les règles et le mode des réglages. */
object CallEnd {
    fun judge(settings: AppSettings, fileBytes: Long, durationMs: Long, participants: List<CallInfo>): CallEndVerdict {
        // Correspondant inconnu : aucune règle ne peut s'appliquer, on ne jette que ce qui est vide à coup sûr.
        if (participants.isEmpty() && fileBytes > 0 && durationMs >= Finalize.MIN_DURATION_MS) {
            return CallEndVerdict(true, "Enregistrement gardé : ${durationMs / 1000} s, correspondant inconnu")
        }
        val d = Finalize.shouldKeep(fileBytes, durationMs, settings.filter, settings.rules, participants)
        // « Liste seulement » : un contact illisible peut être celui d'une règle « Toujours » par contact.
        val unsure = !d.keep && d.reason != "règle Jamais" && fileBytes > 0 && durationMs >= Finalize.MIN_DURATION_MS &&
            participants.any { it.contactUnreadable } &&
            settings.rules.any { it.keep == RuleKeep.ALWAYS && !it.lookupKey.isNullOrEmpty() }
        return if (d.keep || unsure) CallEndVerdict(true, "Enregistrement gardé : ${durationMs / 1000} s")
        else CallEndVerdict(false, "Enregistrement jeté : ${d.reason} (${durationMs / 1000} s, $fileBytes octets)")
    }
}
