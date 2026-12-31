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
    suspend fun resolve(callStart: Long, callEnd: Long, after: Long?): List<CallInfo> {
        val participants = if (has(Manifest.permission.READ_CALL_LOG)) {
            CallLogPoll.participants(callStart, callEnd, after) { callsAround(callStart, callEnd, after) }
        } else emptyList()
        return participants.map { info(it.number, it.type) }
    }

    /** À la reprise : sans attente, et seulement une correspondance sûre (voir [CallLogPoll.sureParticipants]). */
    fun resolveSure(callStart: Long, callEnd: Long, direction: Direction, after: Long?): List<CallInfo> {
        if (!has(Manifest.permission.READ_CALL_LOG)) return emptyList()
        return CallLogPoll.sureParticipants(callsAround(callStart, callEnd, after), callStart, callEnd, direction, after)
            .map { info(it.number, it.type) }
    }

    private fun info(rawNumber: String?, type: Int?): CallInfo {
        val number = rawNumber?.takeIf { !PhoneNumbers.isHidden(it) }
        val contact = number?.let { lookup(it) }
        val found = contact as? Contact.Found
        val unreadable = contact == Contact.Unreadable
        val isContact = when {
            found != null -> true
            !has(Manifest.permission.READ_CONTACTS) || unreadable -> null
            else -> false
        }
        return CallInfo(number, Finalize.direction(type), found?.name, isContact, found?.key, contactUnreadable = unreadable)
    }

    /**
     * Lignes du journal jusqu'à la fin de l'appel, depuis [callStart] - 2 min, ou bien plus tôt si le retour au repos
     * [after] est inconnu ; le choix est fait par [Finalize].
     */
    private fun callsAround(callStart: Long, callEnd: Long, after: Long?): List<Finalize.LogEntry> = runCatching {
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.DATE} <= ?",
            arrayOf(
                (callStart - if (after == null) Finalize.LOG_RESUMED_MS else Finalize.LOG_BEFORE_MS).toString(),
                maxOf(callStart + Finalize.LOG_AFTER_MS, callEnd).toString(),
            ),
            "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            buildList { while (c.moveToNext()) add(Finalize.LogEntry(c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3))) }
        }
    }.getOrNull().orEmpty()

    private sealed interface Contact {
        data class Found(val name: String?, val key: String?) : Contact
        data object Absent : Contact
        /** La lecture a échoué : on ne sait pas si le numéro est dans les contacts. */
        data object Unreadable : Contact
    }

    /** Nom et clé du contact, lus par la même requête, avec un second essai ; null sans permission. */
    private fun lookup(number: String): Contact? {
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        var contact = read(number)
        if (contact == Contact.Unreadable) contact = read(number)
        // Jamais l'exception ni son texte : ils peuvent contenir le numéro.
        if (contact == Contact.Unreadable) CallJournal.log(context, "Contacts illisibles")
        return contact
    }

    private fun read(number: String): Contact = runCatching {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val cols = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.LOOKUP_KEY)
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            if (c.moveToFirst()) Contact.Found(c.getString(0), c.getString(1)) else Contact.Absent
        }
    }.getOrNull() ?: Contact.Unreadable
}
