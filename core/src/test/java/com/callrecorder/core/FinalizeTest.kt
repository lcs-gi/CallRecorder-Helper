package com.callrecorder.core

import android.provider.CallLog
import com.callrecorder.core.Direction
import com.callrecorder.core.RecordFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Ce qui est décidé au raccroché : garder ou jeter, nom du fichier, sens de l'appel. */
class FinalizeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val contact = CallInfo("+33612345678", Direction.INCOMING, "Marie", isContact = true)
    private val stranger = CallInfo("+33799999999", Direction.INCOMING, null, isContact = false)
    private val hidden = CallInfo(null, null, null, isContact = false)
    private val noContactsPermission = CallInfo("+33612345678", null, null, isContact = null)

    @Test fun appelNormalConserve() = assertTrue(Finalize.shouldKeep(50_000, 60_000, RecordFilter.ALL, emptyList(), listOf(contact)).keep)

    @Test fun fichierVideOuAppelTropCourtJete() {
        // MediaRecorder n'a rien écrit (source refusée en cours de route, ou stop() en échec).
        assertFalse(Finalize.shouldKeep(0, 60_000, RecordFilter.ALL, emptyList(), listOf(contact)).keep)
        // Raccroché aussitôt décroché.
        assertFalse(Finalize.shouldKeep(2_000, 999, RecordFilter.ALL, emptyList(), listOf(contact)).keep)
        assertTrue(Finalize.shouldKeep(2_000, Finalize.MIN_DURATION_MS, RecordFilter.ALL, emptyList(), listOf(contact)).keep)
    }

    @Test fun fichierVideOuDureeCourteJetesMemeAvecRegleToujours() {
        val toujours = listOf(rule("+33612345678", RuleKeep.ALWAYS))
        assertEquals(Decision(false, "fichier vide"), Finalize.shouldKeep(0, 60_000, RecordFilter.ALL, toujours, listOf(contact)))
        assertEquals(Decision(false, "durée < 1 s"), Finalize.shouldKeep(50_000, 999, RecordFilter.ALL, toujours, listOf(contact)))
    }

    @Test fun seuilDUneSecondeEtFichierNonVideDelequentADecide() {
        val jamais = listOf(rule("+33612345678", RuleKeep.NEVER))
        val toujours = listOf(rule("+33612345678", RuleKeep.ALWAYS))
        assertFalse(Finalize.shouldKeep(50_000, 1_000, RecordFilter.ALL, jamais, listOf(contact)).keep)
        assertTrue(Finalize.shouldKeep(50_000, 1_000, RecordFilter.UNKNOWN, toujours, listOf(contact)).keep)
    }

    @Test fun filtreContactsUniquement() {
        assertTrue(Finalize.shouldKeep(1, 5_000, RecordFilter.CONTACTS, emptyList(), listOf(contact)).keep)
        assertFalse(Finalize.shouldKeep(1, 5_000, RecordFilter.CONTACTS, emptyList(), listOf(stranger)).keep)
        assertFalse(Finalize.shouldKeep(1, 5_000, RecordFilter.CONTACTS, emptyList(), listOf(hidden)).keep)
        // Permission Contacts refusée : on ne jette pas un appel qui est peut-être celui d'un contact.
        assertTrue(Finalize.shouldKeep(1, 5_000, RecordFilter.CONTACTS, emptyList(), listOf(noContactsPermission)).keep)
    }

    @Test fun filtreNumerosInconnusUniquement() {
        assertFalse(Finalize.shouldKeep(1, 5_000, RecordFilter.UNKNOWN, emptyList(), listOf(contact)).keep)
        assertTrue(Finalize.shouldKeep(1, 5_000, RecordFilter.UNKNOWN, emptyList(), listOf(stranger)).keep)
        assertTrue(Finalize.shouldKeep(1, 5_000, RecordFilter.UNKNOWN, emptyList(), listOf(hidden)).keep)
        assertTrue(Finalize.shouldKeep(1, 5_000, RecordFilter.UNKNOWN, emptyList(), listOf(noContactsPermission)).keep)
    }

    @Test fun nomDejaPrisNEcrasePasLAncienFichier() {
        val dir = tmp.root
        val name = "Appel_2026-11-14_15-30-12_Marie.m4a"
        assertEquals(dir.resolve(name), Finalize.destination(dir, name, "abcdef123"))
        dir.resolve(name).writeText("ancien")
        val second = Finalize.destination(dir, name, "abcdef123")
        assertEquals("abcdef_$name", second.name)
        assertFalse(second.exists())
    }

    @Test fun sensDepuisLeJournalDAppels() {
        assertEquals(Direction.INCOMING, Finalize.direction(CallLog.Calls.INCOMING_TYPE))
        assertEquals(Direction.INCOMING, Finalize.direction(CallLog.Calls.ANSWERED_EXTERNALLY_TYPE))
        assertEquals(Direction.OUTGOING, Finalize.direction(CallLog.Calls.OUTGOING_TYPE))
        // Manqué, refusé, bloqué, messagerie ou journal illisible : on garde le sens détecté pendant l'appel.
        assertNull(Finalize.direction(CallLog.Calls.MISSED_TYPE))
        assertNull(Finalize.direction(CallLog.Calls.REJECTED_TYPE))
        assertNull(Finalize.direction(CallLog.Calls.VOICEMAIL_TYPE))
        assertNull(Finalize.direction(null))
    }

    // Deux appels successifs : on raccroche à 18:57:45 et on compose aussitôt un autre numéro.
    private val start1 = 1_000_000_000L                       // décroché du 1er appel
    private val dial1 = Finalize.LogEntry("0611111111", CallLog.Calls.OUTGOING_TYPE, start1 - 8_000)
    private val dial2 = Finalize.LogEntry("0622222222", CallLog.Calls.OUTGOING_TYPE, start1 + 41 * 60_000)

    @Test fun appelsSuccessifsGardentChacunLeurNumero() {
        // La ligne du 2e appel existe déjà quand le 1er est finalisé (écrite dès la numérotation).
        assertEquals(dial1, Finalize.pickLogEntry(listOf(dial2, dial1), start1, 0, start1 + 30_000))
        assertEquals(dial2, Finalize.pickLogEntry(listOf(dial2, dial1), dial2.date + 5_000, 0, dial2.date + 30_000))
    }

    @Test fun ligneLaPlusProcheDuDebut() {
        val earlier = Finalize.LogEntry("0633333333", CallLog.Calls.MISSED_TYPE, start1 - 100_000)
        assertEquals(dial1, Finalize.pickLogEntry(listOf(earlier, dial1), start1, 0, start1 + 30_000))
        // Trop loin avant ou après : pas de numéro plutôt qu'un faux numéro.
        assertNull(Finalize.pickLogEntry(listOf(Finalize.LogEntry("06", 2, start1 - 200_000)), start1, 0, start1 + 30_000))
        assertNull(Finalize.pickLogEntry(listOf(dial2), start1, 0, start1 + 30_000))
        assertNull(Finalize.pickLogEntry(emptyList(), start1, 0, start1 + 30_000))
    }

    // --- Décision par règles puis mode général (numéros fictifs) ---

    private fun call(number: String?, isContact: Boolean? = false, lookupKey: String? = null) =
        CallInfo(number, Direction.INCOMING, null, isContact, lookupKey)

    private fun rule(number: String, keep: RuleKeep, lookupKey: String? = null) = ContactRule(number, null, lookupKey, keep)

    private fun decide(filter: RecordFilter, rules: List<ContactRule>, vararg who: CallInfo) =
        Finalize.decide(filter, rules, who.toList())

    @Test fun jamaisEcarteMemeSiNumeroSaisiSansIndicatif() {
        val rules = listOf(rule("06 00 00 00 01", RuleKeep.NEVER))
        val d = decide(RecordFilter.ALL, rules, call("+33600000001"))
        assertFalse(d.keep)
        assertEquals("règle Jamais", d.reason)
        assertTrue(decide(RecordFilter.ALL, rules, call("+33600000002")).keep)
    }

    @Test fun toujoursGardeUnInconnuEnModeContacts() {
        val rules = listOf(rule("+33600000003", RuleKeep.ALWAYS))
        val d = decide(RecordFilter.CONTACTS, rules, call("+33600000003", isContact = false))
        assertTrue(d.keep)
        assertEquals("règle Toujours", d.reason)
        val other = decide(RecordFilter.CONTACTS, rules, call("+33600000004", isContact = false))
        assertFalse(other.keep)
        assertEquals("mode CONTACTS", other.reason)
    }

    @Test fun jamaisEcarteUnInconnuEnModeInconnusEtToujoursGardeUnContact() {
        assertFalse(decide(RecordFilter.UNKNOWN, listOf(rule("+33600000005", RuleKeep.NEVER)), call("+33600000005", false)).keep)
        assertTrue(decide(RecordFilter.UNKNOWN, listOf(rule("+33600000006", RuleKeep.ALWAYS)), call("+33600000006", true)).keep)
    }

    @Test fun modeSeulementToujoursGardeLesReglesToujoursEtJetteLeReste() {
        val rules = listOf(rule("+33600000007", RuleKeep.ALWAYS))
        assertTrue(decide(RecordFilter.ONLY_LIST, rules, call("+33600000007")).keep)
        assertFalse(decide(RecordFilter.ONLY_LIST, rules, call("+33600000008")).keep)
        assertFalse(decide(RecordFilter.ONLY_LIST, rules, call(null)).keep)
    }

    @Test fun numeroMasqueIgnoreLesReglesEtSuitLeModeGeneral() {
        val rules = listOf(rule("", RuleKeep.NEVER), rule("-1", RuleKeep.NEVER), rule("+33600000009", RuleKeep.NEVER))
        assertTrue(decide(RecordFilter.ALL, rules, call(null)).keep)
        assertTrue(decide(RecordFilter.ALL, rules, call("-1")).keep)
        assertFalse(decide(RecordFilter.CONTACTS, rules, call(null, isContact = null)).keep)
        assertTrue(decide(RecordFilter.UNKNOWN, rules, call(null, isContact = null)).keep)
    }

    @Test fun conferenceJamaisDunParticipantL_emporteSurToujours() {
        val rules = listOf(rule("+33600000010", RuleKeep.ALWAYS), rule("+33600000011", RuleKeep.NEVER))
        val d = decide(RecordFilter.ALL, rules, call("+33600000010"), call("+33600000011"))
        assertFalse(d.keep)
        assertEquals("règle Jamais", d.reason)
    }

    @Test fun conferenceSansLeParticipantManqueEstGardee() {
        // Le participant « Jamais » n'a fait que manquer un appel : il n'est pas fourni.
        val rules = listOf(rule("+33600000010", RuleKeep.ALWAYS), rule("+33600000011", RuleKeep.NEVER))
        assertTrue(decide(RecordFilter.ONLY_LIST, rules, call("+33600000010")).keep)
    }

    @Test fun deuxReglesSurLeMemeNumeroJamaisGagne() {
        val rules = listOf(rule("+33600000012", RuleKeep.ALWAYS), rule("0600000012", RuleKeep.NEVER))
        assertFalse(decide(RecordFilter.ALL, rules, call("+33600000012")).keep)
    }

    @Test fun regleSurContactCorrespondAUnAutreNumeroDuMemeContact() {
        val rules = listOf(rule("+33600000013", RuleKeep.NEVER, lookupKey = "K1"))
        assertFalse(decide(RecordFilter.ALL, rules, call("+33600000014", lookupKey = "K1")).keep)
        assertTrue(decide(RecordFilter.ALL, rules, call("+33600000014", lookupKey = "K2")).keep)
    }

    @Test fun cleAbsenteChezLeParticipantRegleSurLeNumeroSeulement() {
        val rules = listOf(rule("+33600000013", RuleKeep.NEVER, lookupKey = "K1"))
        assertTrue(decide(RecordFilter.ALL, rules, call("+33600000014", lookupKey = null)).keep)
        assertFalse(decide(RecordFilter.ALL, rules, call("+33600000013", lookupKey = null)).keep)
        // Deux clés vides ne se correspondent pas.
        val noKey = listOf(rule("+33600000013", RuleKeep.NEVER, lookupKey = ""))
        assertTrue(decide(RecordFilter.ALL, noKey, call("+33600000014", lookupKey = "")).keep)
    }

    @Test fun numerosCourtsComparesExactement() {
        assertFalse(decide(RecordFilter.ALL, listOf(rule("3639", RuleKeep.NEVER)), call("3639")).keep)
        assertTrue(decide(RecordFilter.ALL, listOf(rule("3639", RuleKeep.NEVER)), call("13639")).keep)
    }

    @Test fun ancienModeExceptListTraiteCommeTous() {
        @Suppress("DEPRECATION")
        assertTrue(decide(RecordFilter.EXCEPT_LIST, emptyList(), call("+33600000015")).keep)
    }

    @Test fun modeTousGardeAvecRaison() {
        val d = decide(RecordFilter.ALL, emptyList(), call("+33600000016"))
        assertTrue(d.keep)
        assertEquals("mode ALL", d.reason)
    }

    // --- Participants (conférence, appel mis en attente) : numéros fictifs ---

    private val callEnd = 1_000_000L
    private val main = Finalize.LogEntry("+33611111111", CallLog.Calls.INCOMING_TYPE, 500_000L)

    @Test fun participantsKeepMainFirstAndLaterAnsweredOrOutgoingLines() {
        val later = Finalize.LogEntry("+33622222222", CallLog.Calls.OUTGOING_TYPE, 600_000L)
        val atEnd = Finalize.LogEntry("+33633333333", CallLog.Calls.INCOMING_TYPE, callEnd)
        val r = Finalize.pickParticipants(listOf(atEnd, later, main), main, callEnd)
        assertEquals(listOf("+33611111111", "+33622222222", "+33633333333"), r.map { it.number })
    }

    @Test fun participantsExcludeMissedRejectedVoicemailAndOutOfWindowLines() {
        val entries = listOf(
            Finalize.LogEntry("+33644444444", CallLog.Calls.MISSED_TYPE, 600_000L),
            Finalize.LogEntry("+33655555555", CallLog.Calls.REJECTED_TYPE, 600_000L),
            Finalize.LogEntry("+33666666666", CallLog.Calls.VOICEMAIL_TYPE, 600_000L),
            Finalize.LogEntry("+33677777777", CallLog.Calls.INCOMING_TYPE, callEnd + 1),
            Finalize.LogEntry("+33688888888", CallLog.Calls.INCOMING_TYPE, main.date),
            main,
        )
        assertEquals(listOf("+33611111111"), Finalize.pickParticipants(entries, main, callEnd).map { it.number })
    }

    @Test fun participantsIgnoreHiddenNumbersAndDeduplicateSameNumber() {
        val entries = listOf(
            Finalize.LogEntry("-2", CallLog.Calls.INCOMING_TYPE, 600_000L),
            Finalize.LogEntry(null, CallLog.Calls.INCOMING_TYPE, 610_000L),
            Finalize.LogEntry("06 11 11 11 11", CallLog.Calls.OUTGOING_TYPE, 620_000L),
            Finalize.LogEntry("+33622222222", CallLog.Calls.OUTGOING_TYPE, 630_000L),
            Finalize.LogEntry("0622222222", CallLog.Calls.OUTGOING_TYPE, 640_000L),
            main,
        )
        assertEquals(
            listOf("+33611111111", "+33622222222"),
            Finalize.pickParticipants(entries, main, callEnd).map { it.number },
        )
    }

    @Test fun participantsWithoutMainEntryIsEmpty() {
        assertEquals(emptyList<Finalize.LogEntry>(), Finalize.pickParticipants(listOf(main), null, callEnd))
    }
}
