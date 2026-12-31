package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.provider.CallLog
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Numéro masqué confirmé par le journal, ou correspondant inconnu. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CorrespondantTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val start = 1_700_000_000_000

    private fun resolve(vararg lines: Array<Any?>) = runBlocking {
        FakeCallLog.install(*lines)
        CallInfoResolver(context).resolve(start, start + 8_000, start - 60_000)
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
