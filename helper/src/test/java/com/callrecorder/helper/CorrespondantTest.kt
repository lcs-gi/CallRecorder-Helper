package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CallLog
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Numéro masqué confirmé par le journal, ou correspondant inconnu. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CorrespondantTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val start = 1_700_000_000_000

    class Log : ContentProvider() {
        companion object { var lines = listOf<Array<Any?>>() }
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE))
                .apply { lines.forEach { addRow(it) } }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private fun resolve(vararg lines: Array<Any?>) = runBlocking {
        Log.lines = lines.toList()
        Robolectric.buildContentProvider(Log::class.java).create(CallLog.AUTHORITY)
        CallInfoResolver(context).resolve(start, start + 8_000)
    }

    @Test fun permissionRefuseeCorrespondantInconnu() {
        assertEquals(0, resolve().size)
    }

    @Test fun journalMuetCorrespondantInconnu() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        assertEquals(0, resolve().size)
    }

    @Test fun numeroMasqueConfirmeParLeJournal() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        assertNull(resolve(arrayOf("-2", CallLog.Calls.INCOMING_TYPE, start)).single().number)
    }
}
