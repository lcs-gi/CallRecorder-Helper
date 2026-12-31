package com.callrecorder.helper

import androidx.core.content.edit
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.util.Log
import com.callrecorder.core.AppSettings
import com.callrecorder.core.CalibrationResult
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Contract
import com.callrecorder.core.Direction
import com.callrecorder.core.Format
import com.callrecorder.core.LiveCall
import com.callrecorder.core.Recording
import com.callrecorder.core.Signatures
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Liaison avec l'application CallRecorder (voir [Contract]).
 *
 * Chaque enregistrement est d'abord rangé dans la file d'attente du Helper ([pendingDir]),
 * puis remis à l'application. Si elle est absente ou injoignable, il attend la prochaine occasion
 * (appel suivant, ouverture du Helper) : rien n'est perdu.
 *
 * Fiche d'un enregistrement, pour repartir après un disque plein ou un arrêt à n'importe quelle étape :
 * 1. `<id>.json.tmp`, fiche complète et nom de l'audio d'origine (`.part`) ;
 * 2. `<id>.wave` ;
 * 3. audio renommé en `<id>.m4a` ;
 * 4. `<id>.json.tmp` renommé en `<id>.json`.
 * Remise : envoi, insertion, puis effacement de l'audio, de la forme d'onde et de la fiche, dans cet ordre.
 * [repair] termine ce qui est resté à mi-chemin, avant chaque remise. Tant que l'audio est un `.part`,
 * [CallNotes] garde à côté ce que l'on sait de l'appel.
 */
object AppLink {
    private const val TAG = "AppLink"
    private const val PREFS = "link"
    private const val SETTINGS_ATTEMPTS = 3
    private const val SETTINGS_PAUSE_MS = 300L
    private const val AUDIO_SUFFIX = ".m4a"
    private const val DRAFT_SUFFIX = ".tmp"
    private const val PART_SUFFIX = ".part"
    private const val RECOVER_AFTER_MS = 6 * 3600_000L
    private const val UNREADABLE_KEPT_MS = 7 * 24 * 3600_000L
    /** Champ de la fiche en cours : nom de l'audio avant son renommage. Ignoré à la lecture. */
    private const val PART_KEY = "part"
    private val PART_NAME = Regex("recording_(\\d+)\\.m4a\\.part")

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(Contract.APP_PACKAGE, 0); true }.getOrDefault(false)

    /**
     * Application installée, signée par nous, et propriétaire du point d'échange : on ne confie pas
     * un enregistrement à une imitation (même nom de paquet ou même autorité de ContentProvider).
     */
    fun isTrusted(context: Context): Boolean =
        isInstalled(context) &&
            providerOwner(context) == Contract.APP_PACKAGE &&
            Signatures.isTrusted(context, Contract.APP_PACKAGE, Signatures.parseList(BuildConfig.TRUSTED_APP_CERTS))

    @Suppress("DEPRECATION")
    private fun providerOwner(context: Context): String? =
        runCatching { context.packageManager.resolveContentProvider(Contract.AUTHORITY, 0)?.packageName }.getOrNull()

    /** Derniers réglages reçus de l'application (sans l'appeler), sinon ceux par défaut. */
    fun cachedSettings(context: Context): AppSettings =
        AppSettings.fromJson(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("settings", null))

    /**
     * Réglages lus à l'instant dans l'application, avec un nombre borné d'essais : une application pas à jour échoue
     * tant qu'elle démarre. null si elle est absente ou ne répond toujours pas.
     */
    fun freshSettings(context: Context): AppSettings? {
        if (!port.trusted(context)) return null
        var failure: Throwable? = null
        for (attempt in 1..SETTINGS_ATTEMPTS) {
            if (attempt > 1) Thread.sleep(SETTINGS_PAUSE_MS)
            val json = runCatching {
                context.contentResolver.query(Contract.SETTINGS, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(Contract.COLUMN_JSON)) else null
                }
            }.onFailure { failure = it }.getOrNull()
            if (json != null) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("settings", json) }
                return AppSettings.fromJson(json)
            }
        }
        Log.w(TAG, "Réglages illisibles", failure)
        return null
    }

    /** Derniers réglages reçus, à défaut de lecture ; null si l'application n'en a jamais donné. */
    fun knownSettings(context: Context): AppSettings? {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("settings", null) ?: return null
        CallJournal.log(context, "Réglages de l'application illisibles : derniers connus utilisés")
        return AppSettings.fromJson(json)
    }

    /** Réglages de l'application ; les derniers connus si elle est injoignable, sinon ceux par défaut. */
    fun settings(context: Context): AppSettings =
        freshSettings(context) ?: knownSettings(context) ?: AppSettings()

    fun liveStart(context: Context, call: LiveCall) = notify(
        context, Contract.METHOD_LIVE_START,
        Bundle().apply {
            putLong(Contract.EXTRA_STARTED_AT, call.startedAt)
            putString(Contract.EXTRA_DIRECTION, call.direction.name)
        },
    )

    fun liveStop(context: Context) = notify(context, Contract.METHOD_LIVE_STOP, Bundle())

    /** Résultat de l'assistant de réglage du son : l'application applique le meilleur réglage. */
    fun calibration(context: Context, result: CalibrationResult) = notify(
        context, Contract.METHOD_CALIBRATION, Bundle().apply { putString(Contract.EXTRA_JSON, result.toJson()) },
    )

    private fun notify(context: Context, method: String, extras: Bundle) {
        if (!isTrusted(context)) return
        extras.putInt(Contract.EXTRA_VERSION, Contract.VERSION)
        runCatching { context.contentResolver.call(Contract.BASE, method, null, extras) }
            .onFailure { Log.w(TAG, "$method refusé", it) }
    }

    /** Accès à l'application, remplacés dans les tests. */
    internal class Port(
        val trusted: (Context) -> Boolean,
        val send: (Context, File, String) -> Unit,
        val insert: (Context, String) -> Unit,
    )

    private val realPort = Port(::isTrusted, ::sendFile, ::insertRecording)
    internal var port = realPort
    internal var openOutput: (File) -> OutputStream = ::FileOutputStream
    /** Appelé après chaque étape : les tests y simulent un arrêt du processus. */
    internal var checkpoint: (String) -> Unit = {}
    internal var readDurationMs: (File) -> Long? = ::mediaDuration

    private class Unwritten(val rec: Recording, val part: String)

    /** Journal d'appels relu à la reprise : seulement une correspondance sûre. */
    internal var readLog: (Context, Long, Long, Direction, Long?) -> List<CallInfo> = ::sureLog

    /** Fiches qui n'ont pas pu être écrites (disque plein) : gardées tant que le processus vit. */
    private val unwritten = ConcurrentHashMap<String, Unwritten>()

    /** La dernière écriture a échoué faute de place (sûr : le système l'a dit). */
    @Volatile var lacksSpace = false
        private set

    private fun noteSpace(failure: IOException?) {
        lacksSpace = generateSequence<Throwable>(failure) { it.cause }.any { it.message?.contains("ENOSPC") == true }
    }

    /** Oublie tout ce que le processus garde en mémoire et remet les accès réels (tests). */
    internal fun restart() {
        unwritten.clear()
        lacksSpace = false
        readLog = ::sureLog
        port = realPort
        openOutput = ::FileOutputStream
        checkpoint = {}
        readDurationMs = ::mediaDuration
    }

    fun pendingDir(context: Context) = File(context.filesDir, "pending").apply { mkdirs() }

    /**
     * Range un enregistrement terminé dans la file d'attente (voir l'ordre des écritures plus haut).
     * Ne lève pas d'erreur d'écriture : l'audio est gardé et la fiche sera écrite à la prochaine remise.
     */
    @Synchronized
    fun enqueue(context: Context, rec: Recording, audio: File, wave: ByteArray?) {
        val dir = pendingDir(context)
        unwritten[rec.id] = Unwritten(rec, audio.name)
        try {
            val draft = draftFile(dir, rec.id)
            val drafted = write(draft, rec.toJson().put(PART_KEY, audio.name).toString().toByteArray())
            checkpoint("draft")
            if (wave != null) write(File(dir, Contract.waveName(rec.id)), wave)
            checkpoint("wave")
            if (!audio.renameTo(File(dir, Contract.audioName(rec.id)))) throw IOException("Audio non renommé")
            checkpoint("audio")
            CallNotes.delete(audio)
            if (drafted && draft.renameTo(cardFile(dir, rec.id))) unwritten.remove(rec.id)
            checkpoint("card")
        } catch (e: IOException) {
            Log.w(TAG, "Mise en file incomplète, reprise à la prochaine remise", e)
        }
    }

    /** Écrit [bytes] jusqu'au disque. En cas d'échec, ne laisse pas de fichier tronqué et renvoie false. */
    internal fun write(file: File, bytes: ByteArray): Boolean = try {
        openOutput(file).use {
            it.write(bytes)
            it.flush()
            (it as? FileOutputStream)?.fd?.sync()
        }
        noteSpace(null)
        true
    } catch (e: IOException) {
        noteSpace(e)
        Log.w(TAG, "Écriture impossible : ${file.name}", e)
        file.delete()
        false
    }

    private fun cardFile(dir: File, id: String) = File(dir, "$id.json")

    private fun draftFile(dir: File, id: String) = File(dir, "$id.json$DRAFT_SUFFIX")

    private fun parse(file: File): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

    /** Fiche lisible dont l'identifiant est [id] ; null sinon (absente, tronquée, étrangère). */
    private fun read(json: JSONObject?, id: String): Recording? =
        json?.let { runCatching { Recording.fromJson(it) }.getOrNull() }?.takeIf { it.id == id && Contract.isSafeId(id) }

    private fun files(dir: File, suffix: String): List<File> =
        dir.listFiles { f -> f.name.endsWith(suffix) }?.toList().orEmpty()

    /** Audios qui attendent d'être remis (un fichier vide ne contient rien à remettre). */
    private fun waiting(dir: File) = files(dir, AUDIO_SUFFIX).filter { it.length() > 0 }

    fun pendingCount(context: Context): Int {
        val dir = pendingDir(context)
        // Fiche et renommage en échec : l'enregistrement attend encore sous son nom `.part`.
        val stuck = unwritten.count { (id, u) ->
            File(dir, u.part).length() > 0 && !File(dir, Contract.audioName(id)).exists()
        }
        return waiting(dir).size + stuck
    }

    /** Termine les mises en file interrompues. N'efface jamais un audio. */
    private fun repair(context: Context, dir: File) {
        // Fiches en cours : validées si leur audio est là (ou encore sous son nom `.part`).
        for (draft in files(dir, DRAFT_SUFFIX)) {
            val id = draft.name.removeSuffix(".json$DRAFT_SUFFIX")
            val json = parse(draft)
            if (read(json, id) == null) {
                draft.delete()
                continue
            }
            val audio = File(dir, Contract.audioName(id))
            if (!audio.exists()) {
                val part = File(dir, File(json!!.optString(PART_KEY)).name)
                if (!part.name.endsWith(PART_SUFFIX) || !part.isFile) {
                    draft.delete()
                    continue
                }
                if (!part.renameTo(audio)) continue
            }
            if (draft.renameTo(cardFile(dir, id))) unwritten.remove(id)
        }
        // Fiche et renommage en échec : l'audio est encore sous son nom `.part`.
        for ((id, u) in unwritten) {
            val audio = File(dir, Contract.audioName(id))
            if (audio.exists()) continue
            val part = File(dir, u.part)
            if (part.isFile) part.renameTo(audio) else unwritten.remove(id)
        }
        // Audios sans fiche lisible.
        for (audio in waiting(dir)) {
            val id = audio.name.removeSuffix(AUDIO_SUFFIX)
            if (!Contract.isSafeId(id) || read(parse(cardFile(dir, id)), id) != null) continue
            val rec = unwritten[id]?.rec ?: (readDurationMs(audio) ?: 0).let { duration ->
                // La date du fichier est celle de la fin de l'enregistrement.
                recovered(context, id, audio.lastModified() - duration, duration, audio.length())
            }
            val draft = draftFile(dir, id)
            if (write(draft, rec.toJson().toString().toByteArray()) && draft.renameTo(cardFile(dir, id))) unwritten.remove(id)
        }
        // Fiches et formes d'onde d'un audio déjà remis.
        for (file in files(dir, ".json") + files(dir, ".wave")) {
            val id = file.nameWithoutExtension
            if (!File(dir, Contract.audioName(id)).exists() && !draftFile(dir, id).exists()) file.delete()
        }
        // Fiches d'appel dont le `.part` n'est plus là (le `.part` d'un appel en cours, lui, existe).
        for (note in files(dir, CallNotes.SUFFIX) + files(dir, CallNotes.NEW_SUFFIX)) {
            if (!File(dir, note.name.removeSuffix(".new").removeSuffix(CallNotes.SUFFIX)).exists()) note.delete()
        }
    }

    /** Fiche reconstruite avec ce qui est sûr : sans correspondant [info], ni numéro ni sens inventés. */
    private fun recovered(
        context: Context, id: String, startedAt: Long, durationMs: Long, size: Long,
        info: CallInfo? = null, direction: Direction = Direction.UNKNOWN,
    ): Recording {
        return Recording(
            id = id,
            fileName = Format.fileName(context.getString(R.string.file_prefix), startedAt, info?.contactName ?: info?.number),
            startedAt = startedAt,
            durationMs = durationMs,
            direction = info?.direction ?: direction,
            number = info?.number,
            // Correspondant inconnu : sans ce titre, l'application afficherait « Numéro masqué ».
            contactName = if (info == null) context.getString(R.string.recovered_call) else info.contactName,
            sizeBytes = size,
        )
    }

    private fun mediaDuration(file: File): Long? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()
        } finally {
            retriever.release()
        }
    }.getOrNull()

    /**
     * Remet à l'application tout ce qui attend. Renvoie le nombre d'enregistrements remis. Quel que soit l'appelant,
     * une file vidée retire la notification d'attente.
     */
    @Synchronized
    fun deliver(context: Context): Int = deliverQueue(context).also {
        if (pendingCount(context) == 0) Notifications.cancelPending(context)
    }

    /** Sous le même verrou que [deliver] : pas de notification posée après que la file a été vidée. */
    @Synchronized
    fun notifyPending(context: Context) {
        if (pendingCount(context) > 0) Notifications.showPending(context, lacksSpace) else Notifications.cancelPending(context)
    }

    private fun sureLog(context: Context, start: Long, end: Long, direction: Direction, after: Long?) =
        CallInfoResolver(context).resolveSure(start, end, direction, after)

    private fun deliverQueue(context: Context): Int {
        val dir = pendingDir(context)
        repair(context, dir)
        if (!port.trusted(context)) return 0
        var delivered = 0
        for (json in files(dir, ".json").sortedBy { it.lastModified() }) {
            val rec = read(parse(json), json.nameWithoutExtension) ?: continue
            val audio = File(dir, Contract.audioName(rec.id))
            if (audio.length() == 0L) continue
            val wave = File(dir, Contract.waveName(rec.id))
            try {
                port.send(context, audio, Contract.audioName(rec.id))
                if (wave.exists()) port.send(context, wave, Contract.waveName(rec.id))
                noteSpace(null)
                checkpoint("sent")
                port.insert(context, rec.toJson().toString())
                checkpoint("inserted")
            } catch (e: Exception) {
                if (e is IOException) noteSpace(e)
                Log.w(TAG, "Remise impossible, nouvel essai plus tard", e)
                break
            }
            audio.delete()
            checkpoint("audio-deleted")
            wave.delete()
            checkpoint("wave-deleted")
            json.delete()
            delivered++
        }
        return delivered
    }

    private fun insertRecording(context: Context, json: String) {
        context.contentResolver.insert(Contract.RECORDINGS, ContentValues().apply { put(Contract.COLUMN_JSON, json) })
            ?: error("refusé par l'application")
    }

    private fun sendFile(context: Context, file: File, name: String) {
        val out = context.contentResolver.openOutputStream(Contract.incoming(name), "wt") ?: error("fichier refusé")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
    }

    /**
     * Restes d'un enregistrement interrompu, à partir de 6 h. Un `.part` lisible (arrêt entre le raccroché et la
     * mise en file) rejoint la file, sauf si sa fiche d'appel dit que les règles l'écartent. Illisible, il est
     * gardé 7 jours : la lecture peut échouer sur une panne passagère du service média. Vide, il est effacé.
     */
    @Synchronized
    fun cleanup(context: Context) {
        val dir = pendingDir(context)
        repair(context, dir)
        val now = System.currentTimeMillis()
        val held = unwritten.values.map { it.part }
        for (part in files(dir, PART_SUFFIX).filter { it.lastModified() < now - RECOVER_AFTER_MS && it.name !in held }) {
            val note = CallNotes.read(part)
            val duration = if (part.length() > 0) readDurationMs(part) else null
            if (note?.keep == false) {
                drop(part)
            } else if (duration == null || duration <= 0) {
                if (part.length() == 0L || part.lastModified() < now - UNREADABLE_KEPT_MS) drop(part)
            } else {
                recover(context, part, note, duration)
            }
        }
    }

    /** Met en file un `.part` lisible, sauf si ce que l'on sait du correspondant le fait écarter. */
    private fun recover(context: Context, part: File, note: CallNote?, duration: Long) {
        val startedAt = note?.startedAt
            ?: PART_NAME.matchEntire(part.name)?.groupValues?.get(1)?.toLongOrNull()
            ?: (part.lastModified() - duration)
        var participants = note?.participants.orEmpty()
        var undecided = note?.keep == null
        // Correspondant inconnu à la fin de l'appel : le journal a pu être écrit depuis.
        if (note != null && participants.isEmpty()) {
            participants = runCatching { readLog(context, startedAt, startedAt + duration, note.direction, note.after) }
                .getOrDefault(emptyList())
            undecided = true
        }
        if (note != null && participants.isNotEmpty() && undecided &&
            !CallEnd.judge(note.settings, part.length(), duration, participants).keep
        ) {
            drop(part)
            return
        }
        val rec = recovered(
            context, UUID.randomUUID().toString(), startedAt, duration, part.length(),
            participants.firstOrNull(), note?.direction ?: Direction.UNKNOWN,
        )
        enqueue(context, rec, part, null)
    }

    /** Efface un `.part` et sa fiche d'appel. */
    fun drop(part: File) {
        part.delete()
        CallNotes.delete(part)
    }
}
