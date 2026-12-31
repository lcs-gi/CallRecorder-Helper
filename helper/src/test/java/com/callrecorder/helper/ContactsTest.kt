package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.provider.CallLog
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.ContactRule
import com.callrecorder.core.RecordFilter
import com.callrecorder.core.RuleKeep
import com.callrecorder.helper.FakeContacts.Answer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Contact trouvé, absent des contacts, ou contacts illisibles. Numéros de fiction. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ContactsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val start = 1_700_000_000_000
    private val number = "+33639980001"
    private val always = ContactRule("+33639980002", "Bob", "key-bob", RuleKeep.ALWAYS)

    @Before fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        FakeCallLog.install(arrayOf(number, CallLog.Calls.INCOMING_TYPE, start))
    }

    private fun resolve(vararg answers: Answer): CallInfo = runBlocking {
        FakeContacts.install(*answers)
        CallInfoResolver(context).resolve(start, start + 8_000, start - 60_000).single()
    }

    private fun keeps(info: CallInfo, filter: RecordFilter, vararg rules: ContactRule) =
        CallEnd.judge(AppSettings(filter = filter, rules = rules.toList()), 5000, 8_000, listOf(info)).keep

    @Test fun illisibleNiContactNiInconnu() {
        for (answer in listOf(Answer.Throws, Answer.Null)) {
            val info = resolve(answer)

            assertNull("$answer", info.isContact)
            assertTrue("$answer", info.contactUnreadable)
            assertEquals("un second essai", 2, FakeContacts.reads)
            assertTrue(keeps(info, RecordFilter.CONTACTS))
            assertTrue(keeps(info, RecordFilter.ONLY_LIST, always))
            assertFalse(keeps(info, RecordFilter.ONLY_LIST, always, ContactRule(number, null, null, RuleKeep.NEVER)))
        }
    }

    @Test fun reponseVideAbsentDesContacts() {
        val info = resolve(Answer.Empty)

        assertEquals(false, info.isContact)
        assertFalse(info.contactUnreadable)
        assertFalse(keeps(info, RecordFilter.CONTACTS))
        assertFalse(keeps(info, RecordFilter.ONLY_LIST, always))
    }

    @Test fun contactSansNomResteUnContact() {
        val info = resolve(Answer.Contact(null))

        assertEquals(true, info.isContact)
        assertEquals("key-1", info.lookupKey)
        assertTrue(keeps(info, RecordFilter.CONTACTS))
    }

    @Test fun echecPuisSucces() {
        val info = resolve(Answer.Throws, Answer.Contact("Alice"))

        assertEquals("Alice", info.contactName)
        assertEquals(true, info.isContact)
        assertFalse(info.contactUnreadable)
    }

    @Test fun permissionRefuseePasUneLectureIllisible() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_CONTACTS)
        val info = resolve(Answer.Throws)

        assertNull(info.isContact)
        assertFalse(info.contactUnreadable)
    }

    @Test fun leJournalDitSansNumeroNiTexteDErreur() {
        resolve(Answer.Throws)

        val journal = File(context.filesDir, "journal.txt").readText()
        assertTrue(journal.contains("Contacts illisibles"))
        assertFalse(journal.contains("639980001"))
        assertFalse(journal.contains("lecture impossible"))
    }
}
