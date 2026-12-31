package com.callrecorder.helper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import com.callrecorder.core.PhoneNumbers
import kotlinx.coroutines.delay

/**
 * Le numéro n'est pas fourni pendant l'appel aux applications ordinaires :
 * on le lit dans le journal d'appels, où le téléphone l'écrit juste après la fin de l'appel.
 */
class CallInfoResolver(private val context: Context) {

    private fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    /**
     * Participants de l'appel, le principal en premier. Liste vide : correspondant inconnu (permission refusée,
     * journal muet ou illisible après les essais de [CallLogPoll]). Un numéro masqué confirmé par le journal est,
     * lui, un [CallInfo] sans numéro. Sans `READ_CONTACTS` : `lookupKey` et `isContact` restent null.
     */
    suspend fun resolve(callStart: Long, callEnd: Long): List<CallInfo> {
        val participants = if (has(Manifest.permission.READ_CALL_LOG)) {
            CallLogPoll.participants(callStart, callEnd) { callsAround(callStart, callEnd) }
        } else emptyList()
        return participants.map { info(it.number, it.type) }
    }

    /** À la reprise : sans attente, et seulement une correspondance sûre (voir [CallLogPoll.sureParticipants]). */
    fun resolveSure(callStart: Long, callEnd: Long, direction: Direction): List<CallInfo> {
        if (!has(Manifest.permission.READ_CALL_LOG)) return emptyList()
        return CallLogPoll.sureParticipants(callsAround(callStart, callEnd), callStart, callEnd, direction)
            .map { info(it.number, it.type) }
    }

    private fun info(rawNumber: String?, type: Int?): CallInfo {
        val number = rawNumber?.takeIf { !PhoneNumbers.isHidden(it) }
        val (name, key) = number?.let { lookup(it) } ?: (null to null)
        val isContact = when {
            name != null -> true
            !has(Manifest.permission.READ_CONTACTS) -> null
            else -> false
        }
        return CallInfo(number, Finalize.direction(type), name, isContact, key)
    }

    /** Lignes du journal de [callStart] - 2 min jusqu'à la fin de l'appel ; le choix est fait par [Finalize]. */
    private fun callsAround(callStart: Long, callEnd: Long): List<Finalize.LogEntry> = runCatching {
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE),
            "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.DATE} <= ?",
            arrayOf(
                (callStart - Finalize.LOG_BEFORE_MS).toString(),
                maxOf(callStart + Finalize.LOG_AFTER_MS, callEnd).toString(),
            ),
            "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            buildList { while (c.moveToNext()) add(Finalize.LogEntry(c.getString(0), c.getInt(1), c.getLong(2))) }
        }
    }.getOrNull().orEmpty()

    /** Nom et clé du contact, lus par la même requête ; null sans permission ou contact inconnu. */
    private fun lookup(number: String): Pair<String?, String?>? {
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            val cols = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.LOOKUP_KEY)
            context.contentResolver.query(uri, cols, null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) to c.getString(1) else null }
        }.getOrNull()
    }
}
