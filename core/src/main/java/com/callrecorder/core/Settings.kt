package com.callrecorder.core

import android.media.MediaRecorder
import org.json.JSONArray
import org.json.JSONObject

/** Appels à conserver. Tous les appels sont enregistrés ; le tri se fait à la fin, une fois le numéro connu. */
enum class RecordFilter {
    ALL, CONTACTS, UNKNOWN,
    /** Seulement les contacts à règle « Toujours » (décision dans [Finalize.decide]). */
    ONLY_LIST,
    /** Ancien mode « tout sauf la liste », lu seulement pour les anciens réglages ; traité comme [ALL]. */
    @Deprecated("Lu pour les anciens réglages ; traité comme ALL")
    EXCEPT_LIST;

    /** Mode avec liste de personnes (fonction Pro dans l'application). */
    val usesList: Boolean get() = this == ONLY_LIST || this == EXCEPT_LIST

    /**
     * Modes généraux sans règle. [isContact] : null si on ne sait pas (permission Contacts refusée) → on garde.
     * Les règles et ONLY_LIST se décident dans [Finalize.decide] ; ici ONLY_LIST jette, EXCEPT_LIST garde.
     */
    fun keeps(isContact: Boolean?, hiddenNumber: Boolean): Boolean = when (this) {
        ALL -> true
        CONTACTS -> isContact != false && !hiddenNumber
        UNKNOWN -> isContact != true
        ONLY_LIST -> false
        EXCEPT_LIST -> true
    }
}

/** Personne d'une liste « appels à conserver », choisie dans les contacts. */
data class Person(val name: String?, val number: String) {
    fun toJson(): JSONObject = JSONObject().put("number", number).apply { name?.let { put("name", it) } }

    companion object {
        fun listToJson(list: List<Person>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        /** Liste vide si le texte est absent ou illisible. */
        fun listFromJson(text: String?): List<Person> {
            val a = text?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val number = o.optString("number").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Person(o.optString("name").takeIf { it.isNotBlank() }, number)
            }
        }
    }
}

/** Décision pour un contact : toujours garder ses appels, ou ne jamais les garder. */
enum class RuleKeep { ALWAYS, NEVER }

/** Règle par contact : [lookupKey] identifie le contact, [name] sert à l'affichage. */
data class ContactRule(val number: String, val name: String?, val lookupKey: String?, val keep: RuleKeep) {
    fun toJson(): JSONObject = JSONObject().put("number", number).apply {
        name?.let { put("name", it) }
        lookupKey?.let { put("lookup", it) }
        put("keep", keep.name)
    }

    companion object {
        fun listToJson(list: List<ContactRule>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        /** Entrées sans numéro ou avec un [RuleKeep] inconnu ignorées ; liste vide si le texte est absent ou illisible. */
        fun listFromJson(text: String?): List<ContactRule> {
            val a = text?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val number = o.optString("number").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val keep = runCatching { RuleKeep.valueOf(o.optString("keep")) }.getOrNull() ?: return@mapNotNull null
                ContactRule(
                    number = number,
                    name = o.optString("name").takeIf { it.isNotBlank() },
                    lookupKey = o.optString("lookup").takeIf { it.isNotBlank() },
                    keep = keep,
                )
            }
        }
    }
}

/**
 * Source audio de MediaRecorder. Sans privilèges système, aucune ne donne le son de l'appel lui-même :
 * le correspondant n'est capté que par le micro, depuis l'écouteur ou le haut-parleur.
 * Selon le téléphone, une source le capte mieux que les autres (traitements du son différents).
 */
enum class AudioSourceOption(val source: Int) {
    VOICE_RECOGNITION(MediaRecorder.AudioSource.VOICE_RECOGNITION),
    MIC(MediaRecorder.AudioSource.MIC),
    /** Micro sans aucun traitement (ni réduction de bruit, ni annulation d'écho). */
    UNPROCESSED(MediaRecorder.AudioSource.UNPROCESSED),
    /** Souvent le micro du haut, près de l'écouteur. */
    CAMCORDER(MediaRecorder.AudioSource.CAMCORDER),
    VOICE_COMMUNICATION(MediaRecorder.AudioSource.VOICE_COMMUNICATION),
    VOICE_CALL(MediaRecorder.AudioSource.VOICE_CALL),
}

enum class AudioQuality(val bitRate: Int, val sampleRate: Int) {
    LOW(32_000, 16_000),
    NORMAL(64_000, 44_100),
    HIGH(128_000, 48_000),
}

data class BaseAndRules(val filter: RecordFilter, val rules: List<ContactRule>)

/** Anciens champs `filter` et `people` du JSON, relus par les versions précédentes de l'application et du Helper. */
data class LegacyFields(val filter: RecordFilter, val people: List<Person>)

/**
 * Réglages choisis dans l'application. Le Helper les lit au début de chaque appel
 * ([Contract.SETTINGS]) : ils voyagent en JSON entre les deux applications.
 */
data class AppSettings(
    val autoRecord: Boolean = true,
    val filter: RecordFilter = RecordFilter.ALL,
    val source: AudioSourceOption = AudioSourceOption.VOICE_RECOGNITION,
    val quality: AudioQuality = AudioQuality.NORMAL,
    /** 0 = jamais. Les favoris ne sont jamais supprimés automatiquement. */
    val autoDeleteDays: Int = 0,
    val notifyAfterCall: Boolean = true,
    /** Haut-parleur pendant les appels enregistrés (sauf casque) : le correspondant est alors bien capté. */
    val autoSpeaker: Boolean = false,
    /** Volume de l'écouteur au maximum pendant l'appel, rétabli ensuite. */
    val boostVolume: Boolean = false,
    /** Règles par contact (« Toujours » / « Jamais »), prioritaires sur [filter]. */
    val rules: List<ContactRule> = emptyList(),
    /** Pro : retranscription de chaque appel sur le téléphone (utilisé par l'application seulement). */
    val autoTranscribe: Boolean = true,
    /** Assistant de réglage du son : le prochain appel avant cette heure (ms) sert de test et n'est pas enregistré. */
    val calibrateUntil: Long = 0,
) {
    /**
     * Anciens champs pour les versions sans règles : ONLY_LIST + numéros « Toujours » ; Tous avec des « Jamais »
     * → EXCEPT_LIST + numéros « Jamais » (les « Toujours » sont inutiles en mode Tous) ; sinon le mode, sans liste.
     */
    @Suppress("DEPRECATION")
    fun legacyFields(): LegacyFields {
        val base = if (filter == RecordFilter.EXCEPT_LIST) RecordFilter.ALL else filter
        fun people(keep: RuleKeep) = rules.filter { it.keep == keep }.map { Person(it.name, it.number) }
        return when (base) {
            RecordFilter.ONLY_LIST -> LegacyFields(base, people(RuleKeep.ALWAYS))
            RecordFilter.ALL -> people(RuleKeep.NEVER).let {
                if (it.isEmpty()) LegacyFields(base, emptyList()) else LegacyFields(RecordFilter.EXCEPT_LIST, it)
            }
            else -> LegacyFields(base, emptyList())
        }
    }

    fun toJson(): String = JSONObject().apply {
        val legacy = legacyFields()
        put("auto", autoRecord)
        put("base", (if (filter == RecordFilter.EXCEPT_LIST) RecordFilter.ALL else filter).name)
        put("rules", JSONArray(ContactRule.listToJson(rules)))
        put("filter", legacy.filter.name)
        put("source", source.name)
        put("quality", quality.name)
        put("autoDelete", autoDeleteDays)
        put("notify", notifyAfterCall)
        put("speaker", autoSpeaker)
        put("boost", boostVolume)
        put("people", JSONArray(Person.listToJson(legacy.people)))
        put("transcribe", autoTranscribe)
        put("calibrateUntil", calibrateUntil)
    }.toString()

    companion object {
        val AUTO_DELETE_CHOICES = listOf(0, 7, 30, 90, 365)

        /**
         * Anciens `filter` + `people` → mode général + règles : ONLY_LIST → règles « Toujours » ;
         * EXCEPT_LIST → ALL + règles « Jamais » ; les autres modes → aucune règle. Sans clé de contact.
         */
        @Suppress("DEPRECATION")
        fun convertLegacy(filter: RecordFilter, people: List<Person>): BaseAndRules {
            fun rules(keep: RuleKeep) = people.map { ContactRule(it.number, it.name, null, keep) }
            return when (filter) {
                RecordFilter.ONLY_LIST -> BaseAndRules(filter, rules(RuleKeep.ALWAYS))
                RecordFilter.EXCEPT_LIST -> BaseAndRules(RecordFilter.ALL, rules(RuleKeep.NEVER))
                else -> BaseAndRules(filter, emptyList())
            }
        }

        /** Valeurs par défaut pour ce qui manque ou est illisible (versions différentes des deux applications). */
        fun fromJson(text: String?): AppSettings {
            val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return AppSettings()
            val d = AppSettings()
            // `rules` présent (même vide) : `base` et `rules` font foi. Sinon JSON d'une ancienne version : conversion.
            val modes = if (o.has("rules")) {
                @Suppress("DEPRECATION")
                val base = enumOr(o.optString("base").ifEmpty { o.optString("filter") }, d.filter)
                BaseAndRules(
                    if (base == RecordFilter.EXCEPT_LIST) RecordFilter.ALL else base,
                    ContactRule.listFromJson(o.optJSONArray("rules")?.toString()),
                )
            } else {
                convertLegacy(
                    enumOr(o.optString("filter"), d.filter),
                    Person.listFromJson(o.optJSONArray("people")?.toString()),
                )
            }
            return AppSettings(
                autoRecord = o.optBoolean("auto", d.autoRecord),
                filter = modes.filter,
                source = enumOr(o.optString("source"), d.source),
                quality = enumOr(o.optString("quality"), d.quality),
                autoDeleteDays = o.optInt("autoDelete", d.autoDeleteDays),
                notifyAfterCall = o.optBoolean("notify", d.notifyAfterCall),
                autoSpeaker = o.optBoolean("speaker", d.autoSpeaker),
                boostVolume = o.optBoolean("boost", d.boostVolume),
                rules = modes.rules,
                autoTranscribe = o.optBoolean("transcribe", d.autoTranscribe),
                calibrateUntil = o.optLong("calibrateUntil", d.calibrateUntil),
            )
        }
    }
}
