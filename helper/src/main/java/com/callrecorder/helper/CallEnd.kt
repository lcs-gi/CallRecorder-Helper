package com.callrecorder.helper

import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Finalize
import com.callrecorder.core.RecordFilter
import com.callrecorder.core.RuleKeep

/** Décision de fin d'appel ; [journal] ne contient ni numéro ni nom. */
data class CallEndVerdict(val keep: Boolean, val journal: String)

/** Fin d'appel pure (sans Android), pour être testée : applique les règles et le mode des réglages. */
object CallEnd {
    /** Aucun appel n'est écarté, quel que soit le correspondant : utile quand il n'a pas pu être lu. */
    @Suppress("DEPRECATION")
    fun keepsEveryCall(settings: AppSettings): Boolean =
        (settings.filter == RecordFilter.ALL || settings.filter == RecordFilter.EXCEPT_LIST) &&
            settings.rules.none { it.keep == RuleKeep.NEVER }

    fun judge(settings: AppSettings, fileBytes: Long, durationMs: Long, participants: List<CallInfo>): CallEndVerdict {
        val d = Finalize.shouldKeep(fileBytes, durationMs, settings.filter, settings.rules, participants)
        return if (d.keep) CallEndVerdict(true, "Enregistrement gardé : ${durationMs / 1000} s")
        else CallEndVerdict(false, "Enregistrement jeté : ${d.reason} (${durationMs / 1000} s, $fileBytes octets)")
    }
}
