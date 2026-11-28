package com.callrecorder.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réglages avec règles par contact : conversion des anciens champs, JSON, compatibilité avec l'ancienne appli. */
class RulesSettingsTest {
    private val people = listOf(Person("Marie", "+33612345678"), Person(null, "0799999999"))
    private val peopleJson = Person.listToJson(people)
    private val always = listOf(
        ContactRule("+33612345678", "Marie", null, RuleKeep.ALWAYS),
        ContactRule("0799999999", null, null, RuleKeep.ALWAYS),
    )
    private val never = always.map { it.copy(keep = RuleKeep.NEVER) }

    // --- Person listes ---
    @Test fun personAllerRetourJson() = assertEquals(people, Person.listFromJson(Person.listToJson(people)))

    @Test fun personTexteIllisibleOuIncomplet() {
        assertEquals(emptyList<Person>(), Person.listFromJson(null))
        assertEquals(emptyList<Person>(), Person.listFromJson("pas du json"))
        assertEquals(listOf(Person(null, "0612")), Person.listFromJson("""[{"number":"0612"},{"name":"Sans numéro"},42]"""))
    }

    // --- Conversion des anciens champs (fonction pure) ---
    @Test fun conversionOnlyList() =
        assertEquals(BaseAndRules(RecordFilter.ONLY_LIST, always), AppSettings.convertLegacy(RecordFilter.ONLY_LIST, people))

    @Suppress("DEPRECATION")
    @Test fun conversionExceptList() =
        assertEquals(BaseAndRules(RecordFilter.ALL, never), AppSettings.convertLegacy(RecordFilter.EXCEPT_LIST, people))

    @Test fun conversionAutresModesSansRegle() {
        listOf(RecordFilter.CONTACTS, RecordFilter.UNKNOWN, RecordFilter.ALL).forEach {
            assertEquals(BaseAndRules(it, emptyList()), AppSettings.convertLegacy(it, people))
        }
    }

    // --- Lecture ---
    @Test fun lectureSansRulesConvertitLesAnciensChamps() {
        val onlyList = AppSettings.fromJson("""{"filter":"ONLY_LIST","people":$peopleJson}""")
        assertEquals(RecordFilter.ONLY_LIST, onlyList.filter)
        assertEquals(always, onlyList.rules)
        val except = AppSettings.fromJson("""{"filter":"EXCEPT_LIST","people":$peopleJson}""")
        assertEquals(RecordFilter.ALL, except.filter)
        assertEquals(never, except.rules)
        listOf(RecordFilter.CONTACTS, RecordFilter.UNKNOWN, RecordFilter.ALL).forEach {
            val s = AppSettings.fromJson("""{"filter":"${it.name}","people":$peopleJson}""")
            assertEquals(it, s.filter)
            assertEquals(emptyList<ContactRule>(), s.rules)
        }
    }

    @Test fun lectureAvecRulesIgnoreLesAnciensChamps() {
        val json = """{"base":"CONTACTS","rules":${ContactRule.listToJson(never)},"filter":"ONLY_LIST","people":$peopleJson}"""
        val s = AppSettings.fromJson(json)
        assertEquals(RecordFilter.CONTACTS, s.filter)
        assertEquals(never, s.rules)
    }

    @Test fun rulesVidePresentNeReconvertitPas() {
        val s = AppSettings.fromJson("""{"base":"ALL","rules":[],"filter":"ONLY_LIST","people":$peopleJson}""")
        assertEquals(RecordFilter.ALL, s.filter)
        assertEquals(emptyList<ContactRule>(), s.rules)
    }

    @Suppress("DEPRECATION")
    @Test fun exceptListDansBaseDevientAll() {
        val s = AppSettings.fromJson("""{"base":"EXCEPT_LIST","rules":[]}""")
        assertEquals(RecordFilter.ALL, s.filter)
    }

    @Test fun ancienneVersionSansListe() {
        val s = AppSettings.fromJson("""{"filter":"CONTACTS"}""")
        assertEquals(RecordFilter.CONTACTS, s.filter)
        assertEquals(emptyList<ContactRule>(), s.rules)
    }

    @Test fun illisibleDonneLesDefauts() = assertEquals(AppSettings(), AppSettings.fromJson("pas du json"))

    @Test fun allerRetourConserveBaseEtRules() {
        listOf(RecordFilter.ALL, RecordFilter.ONLY_LIST, RecordFilter.CONTACTS).forEach {
            val s = AppSettings(filter = it, rules = always + never.take(1).map { r -> r.copy(number = "0611111111", lookupKey = "k") })
            assertEquals(s, AppSettings.fromJson(s.toJson()))
        }
    }

    // --- Anciens champs écrits ---
    private fun legacy(s: AppSettings): Pair<String, List<Person>> {
        val o = JSONObject(s.toJson())
        return o.getString("filter") to Person.listFromJson(o.getJSONArray("people").toString())
    }

    @Test fun anciensChampsSansRegle() {
        val s = AppSettings(filter = RecordFilter.CONTACTS)
        assertEquals(LegacyFields(RecordFilter.CONTACTS, emptyList()), s.legacyFields())
        assertEquals("CONTACTS" to emptyList<Person>(), legacy(s))
        assertEquals("CONTACTS", JSONObject(s.toJson()).getString("base"))
    }

    @Test fun anciensChampsOnlyList() {
        val s = AppSettings(filter = RecordFilter.ONLY_LIST, rules = always + never.map { it.copy(number = "0600000000") })
        assertEquals(LegacyFields(RecordFilter.ONLY_LIST, people), s.legacyFields())
        assertEquals("ONLY_LIST" to people, legacy(s))
    }

    @Test fun anciensChampsAllAvecNever() {
        val s = AppSettings(filter = RecordFilter.ALL, rules = never)
        assertEquals(LegacyFields(RecordFilter.EXCEPT_LIST, people), s.legacyFields())
        assertEquals("EXCEPT_LIST" to people, legacy(s))
        assertEquals("ALL", JSONObject(s.toJson()).getString("base"))
    }

    @Test fun anciensChampsMixteAllNeGardeQueLesNever() {
        val neverOne = ContactRule("0600000000", "Paul", null, RuleKeep.NEVER)
        val s = AppSettings(filter = RecordFilter.ALL, rules = always + neverOne)
        assertEquals(LegacyFields(RecordFilter.EXCEPT_LIST, listOf(Person("Paul", "0600000000"))), s.legacyFields())
    }

    @Test fun anciensChampsContactsEtUnknownAvecRegles() {
        listOf(RecordFilter.CONTACTS, RecordFilter.UNKNOWN).forEach {
            val s = AppSettings(filter = it, rules = always + never)
            assertEquals(LegacyFields(it, emptyList()), s.legacyFields())
        }
    }

    // --- Critère 11 : l'ancien code lit un JSON nouveau ---
    /** Copie de l'ancien `fromJson` (champs `filter` et `people`). */
    private data class OldSettings(val filter: RecordFilter, val people: List<Person>, val auto: Boolean)

    private fun oldFromJson(text: String?): OldSettings {
        val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return OldSettings(RecordFilter.ALL, emptyList(), true)
        return OldSettings(
            filter = enumOr(o.optString("filter"), RecordFilter.ALL),
            people = Person.listFromJson(o.optJSONArray("people")?.toString()),
            auto = o.optBoolean("auto", true),
        )
    }

    @Test fun ancienCodeLitUnJsonNouveau() {
        val full = AppSettings(autoRecord = false, filter = RecordFilter.ALL, rules = never + always.map { it.copy(number = "0600000000") })
        val old = oldFromJson(full.toJson())
        assertEquals(RecordFilter.EXCEPT_LIST, old.filter)
        assertEquals(people.map { it.number }, old.people.map { it.number })
        assertTrue(!old.auto)
        val onlyList = oldFromJson(AppSettings(filter = RecordFilter.ONLY_LIST, rules = always).toJson())
        assertEquals(RecordFilter.ONLY_LIST, onlyList.filter)
        assertEquals(people, onlyList.people)
    }

    @Test fun missingBaseWithRulesFallsBackOnFilterAndExceptListBecomesAll() {
        val only = AppSettings.fromJson("""{"filter":"ONLY_LIST","rules":[]}""")
        assertEquals(RecordFilter.ONLY_LIST, only.filter)
        val except = AppSettings.fromJson("""{"filter":"EXCEPT_LIST","rules":[]}""")
        assertEquals(RecordFilter.ALL, except.filter)
    }
}
