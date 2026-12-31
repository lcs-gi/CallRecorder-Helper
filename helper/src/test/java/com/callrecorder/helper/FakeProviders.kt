package com.callrecorder.helper

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import org.robolectric.Robolectric

/** Journal d'appels et contacts inventés. */
abstract class ReadOnlyProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

class FakeCallLog : ReadOnlyProvider() {
    companion object {
        var lines = listOf<Array<Any?>>()

        fun install(vararg entries: Array<Any?>) {
            lines = entries.toList()
            Robolectric.buildContentProvider(FakeCallLog::class.java).create(CallLog.AUTHORITY)
        }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
        MatrixCursor(arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION)).apply {
            // Durée (secondes) facultative dans les lignes d'essai.
            lines.forEach { addRow(if (it.size == 4) it else arrayOf(*it, 0L)) }
        }
}

class FakeContacts : ReadOnlyProvider() {
    /** Réponse d'une lecture : exception, réponse nulle, vide, ou un contact (nom éventuellement absent). */
    sealed interface Answer {
        data object Throws : Answer
        data object Null : Answer
        data object Empty : Answer
        data class Contact(val name: String?) : Answer
    }

    companion object {
        /** Réponses successives ; la dernière se répète. */
        var answers = listOf<Answer>(Answer.Empty)
        var reads = 0

        fun install(vararg list: Answer) {
            answers = list.toList()
            reads = 0
            Robolectric.buildContentProvider(FakeContacts::class.java).create(ContactsContract.AUTHORITY)
        }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
        val answer = answers.getOrElse(reads) { answers.last() }
        reads++
        val cursor = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.LOOKUP_KEY))
        return when (answer) {
            Answer.Throws -> throw IllegalStateException("lecture impossible de ${uri.lastPathSegment}")
            Answer.Null -> null
            Answer.Empty -> cursor
            is Answer.Contact -> cursor.apply { addRow(arrayOf(answer.name, "key-1")) }
        }
    }
}
