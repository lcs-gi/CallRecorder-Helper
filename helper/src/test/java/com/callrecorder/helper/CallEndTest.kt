package com.callrecorder.helper

import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.ContactRule
import com.callrecorder.core.Direction
import com.callrecorder.core.RecordFilter
import com.callrecorder.core.RuleKeep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fin d'appel : les règles du réglage décident, le journal ne contient ni numéro ni nom. */
class CallEndTest {
    private val number = "+33611111111"
    private val participants = listOf(CallInfo(number, Direction.INCOMING, "Alice Test", true))

    @Test fun neverRuleDiscardsAndJournalHasNoNumberNorName() {
        val s = AppSettings(rules = listOf(ContactRule(number, "Alice Test", null, RuleKeep.NEVER)))
        val v = CallEnd.judge(s, fileBytes = 5000, durationMs = 20_000, participants = participants)
        assertFalse(v.keep)
        assertEquals("Enregistrement jeté : règle Jamais (20 s, 5000 octets)", v.journal)
        assertFalse(v.journal.contains("611111111"))
        assertFalse(v.journal.contains("Alice"))
    }

    @Test fun alwaysRuleKeeps() {
        val s = AppSettings(rules = listOf(ContactRule(number, null, null, RuleKeep.ALWAYS)))
        val v = CallEnd.judge(s, 5000, 20_000, participants)
        assertTrue(v.keep)
        assertEquals("Enregistrement gardé : 20 s", v.journal)
    }

    @Test fun emptyFileIsDiscardedWhateverTheRules() {
        val v = CallEnd.judge(AppSettings(), 0, 20_000, participants)
        assertFalse(v.keep)
        assertEquals("Enregistrement jeté : fichier vide (20 s, 0 octets)", v.journal)
    }

    @Test fun unknownCallerIsKeptWhateverTheRules() {
        for (s in listOf(AppSettings(filter = RecordFilter.CONTACTS), AppSettings(filter = RecordFilter.ONLY_LIST))) {
            assertTrue(CallEnd.judge(s, 5000, 20_000, emptyList()).keep)
        }
        assertFalse("too short, for sure", CallEnd.judge(AppSettings(), 5000, 200, emptyList()).keep)
        assertFalse("confirmed hidden number", CallEnd.judge(
            AppSettings(filter = RecordFilter.CONTACTS), 5000, 20_000,
            listOf(CallInfo(null, Direction.INCOMING, null, null)),
        ).keep)
    }

    @Test fun unreadableContactKeptInOnlyListWhenAContactRuleCouldMatch() {
        val caller = listOf(CallInfo(number, Direction.INCOMING, null, null, contactUnreadable = true))
        fun keep(vararg rules: ContactRule, participants: List<CallInfo> = caller, bytes: Long = 5000) =
            CallEnd.judge(AppSettings(filter = RecordFilter.ONLY_LIST, rules = rules.toList()), bytes, 20_000, participants).keep

        val byContact = ContactRule("+33639980002", "Bob", "key-bob", RuleKeep.ALWAYS)
        assertTrue(keep(byContact))
        assertFalse("no rule by contact", keep(ContactRule("+33639980002", null, null, RuleKeep.ALWAYS)))
        assertFalse("never by number", keep(byContact, ContactRule(number, null, null, RuleKeep.NEVER)))
        assertFalse("readable contact", keep(byContact, participants = listOf(caller.single().copy(contactUnreadable = false))))
        assertFalse("empty file", keep(byContact, bytes = 0))
    }
}
