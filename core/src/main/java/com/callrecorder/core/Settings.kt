package com.callrecorder.core

import android.media.MediaRecorder
import org.json.JSONArray
import org.json.JSONObject

/** Appels à conserver. Tous les appels sont enregistrés ; le tri se fait à la fin, une fois le numéro connu. */
enum class RecordFilter {
    ALL, CONTACTS, UNKNOWN,
    /** Seulement les personnes de la liste choisie. */
    ONLY_LIST,
    /** Tout le monde sauf les personnes de la liste choisie. */
    EXCEPT_LIST;

    /** Mode avec liste de personnes (fonction Pro dans l'application). */
    val usesList: Boolean get() = this == ONLY_LIST || this == EXCEPT_LIST

    /**
     * [isContact] : null si on ne sait pas (permission Contacts refusée) → on garde.
     * [number] et [people] servent aux modes avec liste ; un numéro masqué n'est jamais dans la liste.
     */
    fun keeps(isContact: Boolean?, hiddenNumber: Boolean, number: String? = null, people: List<Person> = emptyList()): Boolean {
        val listed = !hiddenNumber && people.any { PhoneNumbers.same(it.number, number) }
        return when (this) {
            ALL -> true
            CONTACTS -> isContact != false && !hiddenNumber
            UNKNOWN -> isContact != true
            ONLY_LIST -> listed
            EXCEPT_LIST -> !listed
        }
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
    /** Liste des modes [RecordFilter.ONLY_LIST] et [RecordFilter.EXCEPT_LIST]. */
    val people: List<Person> = emptyList(),
    /** Pro : retranscription de chaque appel sur le téléphone (utilisé par l'application seulement). */
    val autoTranscribe: Boolean = true,
    /** Assistant de réglage du son : le prochain appel avant cette heure (ms) sert de test et n'est pas enregistré. */
    val calibrateUntil: Long = 0,
) {
    fun toJson(): String = JSONObject().apply {
        put("auto", autoRecord)
        put("filter", filter.name)
        put("source", source.name)
        put("quality", quality.name)
        put("autoDelete", autoDeleteDays)
        put("notify", notifyAfterCall)
        put("speaker", autoSpeaker)
        put("boost", boostVolume)
        put("people", JSONArray(Person.listToJson(people)))
        put("transcribe", autoTranscribe)
        put("calibrateUntil", calibrateUntil)
    }.toString()

    companion object {
        val AUTO_DELETE_CHOICES = listOf(0, 7, 30, 90, 365)

        /** Valeurs par défaut pour ce qui manque ou est illisible (versions différentes des deux applications). */
        fun fromJson(text: String?): AppSettings {
            val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return AppSettings()
            val d = AppSettings()
            return AppSettings(
                autoRecord = o.optBoolean("auto", d.autoRecord),
                filter = enumOr(o.optString("filter"), d.filter),
                source = enumOr(o.optString("source"), d.source),
                quality = enumOr(o.optString("quality"), d.quality),
                autoDeleteDays = o.optInt("autoDelete", d.autoDeleteDays),
                notifyAfterCall = o.optBoolean("notify", d.notifyAfterCall),
                autoSpeaker = o.optBoolean("speaker", d.autoSpeaker),
                boostVolume = o.optBoolean("boost", d.boostVolume),
                people = Person.listFromJson(o.optJSONArray("people")?.toString()),
                autoTranscribe = o.optBoolean("transcribe", d.autoTranscribe),
                calibrateUntil = o.optLong("calibrateUntil", d.calibrateUntil),
            )
        }
    }
}
