package com.callrecorder.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

/** Règle par contact : elle voyage en JSON de l'application vers le Helper. */
class ContactRuleTest {
    private val rules = listOf(
        ContactRule("+33600000001", "A", "k1", RuleKeep.ALWAYS),
        ContactRule("0145000000", null, null, RuleKeep.NEVER),
    )

    @Test fun allerRetourJson() = assertEquals(rules, ContactRule.listFromJson(ContactRule.listToJson(rules)))

    @Test fun entreesInvalidesIgnorees() {
        val text = """[
            {"name":"Sans numéro","lookup":"k2","keep":"ALWAYS"},
            {"number":"0612","keep":"X"},
            {"number":"0612"},
            42,
            {"number":"0612","keep":"NEVER"}
        ]""".trimIndent()
        assertEquals(listOf(ContactRule("0612", null, null, RuleKeep.NEVER)), ContactRule.listFromJson(text))
    }

    @Test fun texteAbsentOuIllisible() {
        assertEquals(emptyList<ContactRule>(), ContactRule.listFromJson(null))
        assertEquals(emptyList<ContactRule>(), ContactRule.listFromJson("pas du json"))
        assertEquals(emptyList<ContactRule>(), ContactRule.listFromJson("""{"number":"0612","keep":"ALWAYS"}"""))
    }

    @Test fun clesJson() {
        val a = JSONArray(ContactRule.listToJson(rules))
        val o = a.getJSONObject(0)
        assertEquals("+33600000001", o.getString("number"))
        assertEquals("A", o.getString("name"))
        assertEquals("k1", o.getString("lookup"))
        assertEquals("ALWAYS", o.getString("keep"))
        val n = a.getJSONObject(1)
        assertEquals("NEVER", n.getString("keep"))
        assertEquals(false, n.has("name"))
        assertEquals(false, n.has("lookup"))
    }
}
