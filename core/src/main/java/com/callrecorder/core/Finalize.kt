package com.callrecorder.core

import android.provider.CallLog
import java.io.File

/** Ce que l'on sait du correspondant une fois l'appel terminé. */
data class CallInfo(
    val number: String?,
    val direction: Direction?,
    val contactName: String?,
    /** null : impossible à savoir (permission Contacts refusée). */
    val isContact: Boolean?,
    /** Clé du contact (permission Contacts du Helper) ; null ou vide : inconnue. */
    val lookupKey: String? = null,
    val contactUnreadable: Boolean = false,
)

/** Garder ou jeter l'enregistrement ; [reason] ne contient ni numéro ni nom (journal du Helper). */
data class Decision(val keep: Boolean, val reason: String)

/** Décisions prises à la fin d'un appel, séparées du code Android pour être testées. */
object Finalize {
    /** En dessous, l'appel a été raccroché aussitôt décroché : rien d'utile n'a été enregistré. */
    const val MIN_DURATION_MS = 1000L

    /**
     * Décision complète : fichier vide ou appel trop court jeté d'abord, puis [decide].
     * [participants] : le premier doit être le numéro principal (celui choisi par [pickLogEntry]), le mode général se juge sur lui.
     */
    fun shouldKeep(fileBytes: Long, durationMs: Long, filter: RecordFilter, rules: List<ContactRule>, participants: List<CallInfo>): Decision {
        if (fileBytes <= 0) return Decision(false, "fichier vide")
        if (durationMs < MIN_DURATION_MS) return Decision(false, "durée < 1 s")
        return decide(filter, rules, participants)
    }

    /**
     * Règles d'abord (un participant « Jamais » l'emporte, puis « Toujours »), sinon mode général.
     * Un numéro masqué ne correspond à aucune règle. Le mode ONLY_LIST jette tout ce qu'aucune règle ne garde.
     * [participants] : le premier doit être le numéro principal (celui choisi par [pickLogEntry]), le mode général se juge sur lui.
     */
    fun decide(filter: RecordFilter, rules: List<ContactRule>, participants: List<CallInfo>): Decision {
        fun matches(r: ContactRule, p: CallInfo): Boolean {
            if (PhoneNumbers.isHidden(p.number)) return false
            if (PhoneNumbers.same(r.number, p.number)) return true
            return !r.lookupKey.isNullOrEmpty() && r.lookupKey == p.lookupKey
        }
        fun has(keep: RuleKeep) = rules.any { r -> r.keep == keep && participants.any { matches(r, it) } }
        if (has(RuleKeep.NEVER)) return Decision(false, "règle Jamais")
        if (has(RuleKeep.ALWAYS)) return Decision(true, "règle Toujours")
        val main = participants.firstOrNull()
        @Suppress("DEPRECATION")
        val keep = when (filter) {
            RecordFilter.ALL, RecordFilter.EXCEPT_LIST -> true
            RecordFilter.ONLY_LIST -> false
            else -> filter.keeps(main?.isContact, hiddenNumber = PhoneNumbers.isHidden(main?.number))
        }
        val mode = if (filter == RecordFilter.EXCEPT_LIST) RecordFilter.ALL else filter
        return Decision(keep, "mode $mode")
    }

    /** Fichier de destination ; si le nom est déjà pris (deux appels dans la même seconde), préfixé par l'identifiant. */
    fun destination(dir: File, name: String, id: String): File =
        File(dir, name).let { if (it.exists()) File(dir, "${id.take(6)}_$name") else it }

    /** Ligne du journal d'appels : numéro, type ([CallLog.Calls.TYPE]) et heure de début. */
    data class LogEntry(val number: String?, val type: Int, val date: Long, val durationS: Long = 0)

    /** Un appel du journal commence au plus tôt 2 minutes avant le décroché (sonnerie, numérotation). */
    const val LOG_BEFORE_MS = 120_000L
    /** Retour au repos inconnu : l'appel en cours a pu commencer bien avant l'enregistrement. */
    const val LOG_RESUMED_MS = 24 * 3600_000L
    /** Sonnerie la plus longue admise pour dire qu'une ligne était finie avant la relance. */
    const val RESUMED_MARGIN_MS = 120_000L

    /** Et au plus tard un peu après (horloges et délais d'écriture du téléphone). */
    const val LOG_AFTER_MS = 15_000L

    /** Ces lignes ne sont pas des appels décrochés. Les types inconnus (fabricants) sont gardés. */
    private val NOT_ANSWERED = setOf(
        CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE, CallLog.Calls.VOICEMAIL_TYPE,
    )

    /**
     * Lignes qui peuvent être celle de l'appel commencé à [callStart] et fini à [callEnd] : écrites après le dernier
     * retour au repos [after], au plus tôt 2 minutes avant le décroché, et pas après la fin.
     *
     * Retour au repos inconnu (Helper relancé en plein appel, [callStart] est alors le début de l'enregistrement) :
     * seulement les lignes d'un appel encore en cours à ce moment, commencé avant et fini après. La durée du journal
     * est en secondes arrondies : une seconde en est retirée. Pour un entrant elle ne compte pas la sonnerie, ce qui
     * ne peut que faire refuser la ligne.
     */
    fun candidates(entries: List<LogEntry>, callStart: Long, after: Long?, callEnd: Long): List<LogEntry> {
        if (after == null) {
            return entries.filter {
                it.date < callStart && it.date + (it.durationS - 1) * 1000 > callStart && it.type !in NOT_ANSWERED
            }
        }
        val latest = minOf(callStart + LOG_AFTER_MS, callEnd)
        return entries.filter {
            it.date > after && it.date >= callStart - LOG_BEFORE_MS && it.date <= latest && it.type !in NOT_ANSWERED
        }
    }

    /**
     * Ligne du journal correspondant à l'appel : parmi les [candidates], la plus proche du décroché. Certains
     * téléphones (Samsung) écrivent la ligne d'un appel dès la numérotation. Retour au repos inconnu : une seule
     * ligne en cours, sinon rien.
     */
    fun pickLogEntry(entries: List<LogEntry>, callStart: Long, after: Long?, callEnd: Long): LogEntry? {
        val found = candidates(entries, callStart, after, callEnd)
        return if (after == null) found.singleOrNull() else found.minByOrNull { kotlin.math.abs(it.date - callStart) }
    }

    /**
     * Participants de l'appel : l'entrée principale d'abord, puis les lignes entrantes ou sortantes
     * écrites pendant l'appel (`main.date < date <= callEnd` : conférence, appel en attente).
     * Manqués, refusés et messagerie sont exclus, les numéros masqués ignorés, les doublons dédoublonnés.
     * Sans entrée principale : liste vide. [resumedAt] : début de l'enregistrement quand le retour au repos est
     * inconnu ; les autres lignes d'avant sont écartées si elles ont fini bien avant, sinon rien n'est sûr.
     */
    fun pickParticipants(
        entries: List<LogEntry>, main: LogEntry?, callEnd: Long, resumedAt: Long? = null,
    ): List<LogEntry> {
        if (main == null) return emptyList()
        // Reprise en plein appel : une autre ligne commencée avant la relance, avant ou après la principale, n'est dans
        // l'enregistrement que si elle durait encore. La durée ne compte pas la sonnerie, d'où la marge : en deçà,
        // rien ne le prouve dans un sens ni dans l'autre, et le correspondant reste inconnu (tout est gardé).
        if (resumedAt != null && entries.any {
                it != main && it.date < resumedAt && it.type !in NOT_ANSWERED &&
                    it.date + it.durationS * 1000 + RESUMED_MARGIN_MS > resumedAt
            }
        ) return emptyList()
        val others = entries
            .filter {
                direction(it.type) != null && it.date > main.date && it.date <= callEnd &&
                    (resumedAt == null || it.date >= resumedAt)
            }
            .sortedBy { it.date }
        val result = mutableListOf(main)
        for (e in others) {
            if (PhoneNumbers.isHidden(e.number)) continue
            if (result.any { PhoneNumbers.same(it.number, e.number) }) continue
            result += e
        }
        return result
    }

    /** Sens d'après le journal d'appels ; null si le journal ne permet pas de conclure. */
    fun direction(callLogType: Int?): Direction? = when (callLogType) {
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> Direction.INCOMING
        CallLog.Calls.OUTGOING_TYPE -> Direction.OUTGOING
        else -> null
    }
}
