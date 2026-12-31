package com.callrecorder.helper

import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Direction
import com.callrecorder.core.enumOr
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Ce que l'on sait d'un appel tant que son audio est un `.part` : de quoi reprendre après une panne sans faire
 * réapparaître un appel écarté. [participants] est null tant que le correspondant n'a pas été lu, [keep] tant que
 * les règles n'ont pas décidé.
 */
data class CallNote(
    val startedAt: Long,
    val direction: Direction,
    val settings: AppSettings,
    val participants: List<CallInfo>? = null,
    val keep: Boolean? = null,
    /** Dernier retour au repos du téléphone avant l'appel. */
    val after: Long? = null,
)

/**
 * Fiche privée `<nom du .part>.info`, à côté de l'audio. Elle contient des numéros : rien n'en est écrit dans
 * les journaux. Elle disparaît avec son `.part`.
 */
object CallNotes {
    const val SUFFIX = ".info"
    const val NEW_SUFFIX = ".info.new"

    private fun file(part: File) = File(part.path + SUFFIX)

    /** Remplacement atomique ; un échec laisse la version précédente et n'arrête rien. */
    fun write(part: File, note: CallNote) {
        runCatching {
            val json = JSONObject()
                .put("start", note.startedAt)
                .put("direction", note.direction.name)
                .put("settings", note.settings.toJson())
            note.keep?.let { json.put("keep", it) }
            note.after?.let { json.put("after", it) }
            note.participants?.let { list -> json.put("participants", JSONArray(list.map(::toJson))) }
            val next = File(part.path + NEW_SUFFIX)
            if (AppLink.write(next, json.toString().toByteArray()) && !next.renameTo(file(part))) next.delete()
        }
    }

    /** null : pas de fiche (version précédente) ou fiche abîmée. */
    fun read(part: File): CallNote? = runCatching {
        val json = JSONObject(file(part).readText())
        CallNote(
            startedAt = json.getLong("start"),
            direction = enumOr(json.getString("direction"), Direction.UNKNOWN),
            settings = AppSettings.fromJson(json.getString("settings")),
            participants = json.optJSONArray("participants")?.let { a -> (0 until a.length()).map { info(a.getJSONObject(it)) } },
            keep = if (json.has("keep")) json.getBoolean("keep") else null,
            after = if (json.has("after")) json.getLong("after") else null,
        )
    }.getOrNull()

    fun delete(part: File) {
        file(part).delete()
        File(part.path + NEW_SUFFIX).delete()
    }

    private fun toJson(info: CallInfo) = JSONObject()
        .putOpt("number", info.number)
        .putOpt("direction", info.direction?.name)
        .putOpt("name", info.contactName)
        .putOpt("contact", info.isContact)
        .putOpt("lookup", info.lookupKey)
        .put("unreadable", info.contactUnreadable)

    private fun info(o: JSONObject) = CallInfo(
        number = if (o.has("number")) o.getString("number") else null,
        direction = if (o.has("direction")) enumOr(o.getString("direction"), Direction.UNKNOWN) else null,
        contactName = if (o.has("name")) o.getString("name") else null,
        isContact = if (o.has("contact")) o.getBoolean("contact") else null,
        lookupKey = if (o.has("lookup")) o.getString("lookup") else null,
        contactUnreadable = o.optBoolean("unreadable"),
    )
}
