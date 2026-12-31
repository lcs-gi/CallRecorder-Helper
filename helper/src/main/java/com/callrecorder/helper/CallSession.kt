package com.callrecorder.helper

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.callrecorder.core.AppSettings
import com.callrecorder.core.CallInfo
import com.callrecorder.core.Calibration
import com.callrecorder.core.AudioSourceOption
import com.callrecorder.core.Direction
import com.callrecorder.core.Finalize
import com.callrecorder.core.Format
import com.callrecorder.core.LiveCall
import com.callrecorder.core.Recording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Enregistrement de l'appel en cours : démarre au décroché, s'arrête au raccroché,
 * puis identifie le correspondant, applique le filtre et remet le fichier à l'application.
 */
object CallSession {
    private const val TAG = "CallSession"
    /** Attente des réglages de l'application au décroché, avant de démarrer avec les derniers connus. */
    private const val SETTINGS_WAIT_MS = 2_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /**
     * MediaRecorder (préparation, démarrage, arrêt) hors du fil principal : ces appels peuvent durer
     * plusieurs centaines de millisecondes quand l'audio du téléphone est occupé par l'appel.
     * Un seul fil, pour que démarrage et arrêt ne se chevauchent jamais.
     */
    private val recorderThread = Dispatchers.IO.limitedParallelism(1)

    private val _live = MutableStateFlow<LiveCall?>(null)
    val live: StateFlow<LiveCall?> = _live.asStateFlow()

    /** Appel en cours (enregistré ou non). [generation] distingue deux appels qui se suivent de près. */
    private var active = false
    private var generation = 0
    private var settings = AppSettings()
    /** Dernier retour au repos avant l'appel (voir [CallStateTracker.idleAt]). */
    private var idleAt: Long? = null
    @SuppressLint("StaticFieldLeak") // AudioRecorder ne garde que le contexte de l'application.
    private var recorder: AudioRecorder? = null
    private var tempFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audio: CallAudio? = null

    fun start(context: Context, direction: Direction, after: Long?) {
        if (active) return
        active = true
        val token = ++generation
        val app = context.applicationContext
        val startedAt = System.currentTimeMillis()
        idleAt = after

        scope.launch {
            // Réglages lus dans l'application (autre processus) : hors du fil principal. Si elle tarde (processus
            // arrêté par Android, démarrage lent), le micro démarre avec les derniers réglages connus plutôt que de
            // laisser passer l'appel ; la lecture continue en arrière-plan et met ces réglages à jour.
            val asked = System.currentTimeMillis()
            val fresh = async(Dispatchers.IO) { AppLink.settings(app) }
            val s = withTimeoutOrNull(SETTINGS_WAIT_MS) { fresh.await() }
                ?.also { CallJournal.log(app, "Réglages lus en ${System.currentTimeMillis() - asked} ms") }
                ?: AppLink.cachedSettings(app).also { CallJournal.log(app, "Application lente : derniers réglages connus") }
            if (!active || token != generation) {
                CallJournal.log(app, "Raccroché avant le démarrage du micro")
                return@launch
            }
            // Assistant de réglage du son : cet appel sert de test, il n'est pas enregistré.
            if (Calibration.active(s, System.currentTimeMillis())) {
                calibrate(app, token)
                return@launch
            }
            if (!s.autoRecord) {
                CallJournal.log(app, "Enregistrement automatique désactivé")
                return@launch
            }
            settings = s

            // Haut-parleur / volume avant de démarrer le micro, pour capter le correspondant dès le début.
            val callAudio = CallAudio(app).also { it.apply(speaker = s.autoSpeaker, boost = s.boostVolume) }
            audio = callAudio
            if (s.autoSpeaker) launch {
                for (wait in listOf(1_500L, 3_000L)) {
                    delay(wait)
                    if (token == generation && active) callAudio.reapplySpeaker()
                }
            }

            val file = File(AppLink.pendingDir(app), "recording_$startedAt.m4a.part")
            val r = AudioRecorder(app)
            if (!withContext(recorderThread) { r.start(file, s.source, s.quality, scope) }) {
                Log.e(TAG, "Aucune source audio disponible")
                CallJournal.log(app, "Micro indisponible (${s.source})")
                Notifications.showError(app)
                callAudio.restore()
                audio = null
                return@launch
            }
            // Raccroché pendant le démarrage du micro : rien à garder.
            if (!active || token != generation) {
                withContext(recorderThread) { r.stop() }
                file.delete()
                return@launch
            }
            CallJournal.log(
                app,
                "Micro démarré (${r.usedSource ?: s.source}, ${r.routedInput ?: "entrée inconnue"}, ${r.usedChannels} canal(aux)), " +
                    "${System.currentTimeMillis() - startedAt} ms après le décroché",
            )
            recorder = r
            tempFile = file
            // Sur le fil du micro : écrite avant l'arrêt, donc avant toute mise à jour de fin d'appel.
            launch(recorderThread) { CallNotes.write(file, CallNote(startedAt, direction, s, after = after)) }
            val call = LiveCall(startedAt, direction)
            _live.value = call
            wakeLock = app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CallRecorderHelper:call")
                .apply { acquire(4 * 3600_000L) }
            RecordingService.start(app)
            launch(Dispatchers.IO) { AppLink.liveStart(app, call) }
        }
    }

    private suspend fun calibrate(app: Context, token: Int) {
        val callAudio = CallAudio(app)
        audio = callAudio
        val lock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CallRecorderHelper:calibration")
            .apply { acquire(5 * 60_000L) }
        try {
            val result = Calibrator(app).run(isActive = { active && token == generation }, audio = callAudio)
            withContext(Dispatchers.IO) { AppLink.calibration(app, result) }
            if (active && token == generation) Notifications.showCalibrationDone(app)
        } finally {
            callAudio.restore()
            if (audio === callAudio) audio = null
            runCatching { lock.release() }
        }
    }

    fun stop(context: Context) {
        if (!active) return
        active = false
        audio?.restore()
        audio = null
        val r = recorder ?: return
        val call = _live.value ?: return
        val file = tempFile ?: return
        recorder = null
        tempFile = null
        _live.value = null
        runCatching { wakeLock?.release() }
        wakeLock = null

        val app = context.applicationContext
        RecordingService.stop(app)
        val endedAt = System.currentTimeMillis()
        val s = settings
        val after = idleAt

        scope.launch {
            val (wave, silent) = withContext(recorderThread) { r.stop() }
            val source = r.usedSource
            withContext(Dispatchers.IO) {
                finish(app, call, file, wave, silent, source, endedAt, s, after)
            }
        }
    }

    internal suspend fun finish(
        app: Context, call: LiveCall, file: File, wave: ByteArray, silent: Boolean,
        source: AudioSourceOption?, endedAt: Long, s: AppSettings, after: Long?,
        resolve: suspend (Long, Long) -> List<CallInfo> = { from, to -> CallInfoResolver(app).resolve(from, to, after) },
    ) {
        val durationMs = endedAt - call.startedAt
        val id = UUID.randomUUID().toString()
        var participants: List<CallInfo>? = null
        var rules = s
        fun note(keep: Boolean?) {
            CallNotes.write(file, CallNote(call.startedAt, call.direction, rules, participants, keep, after))
        }
        /** [unknownTitle] : titre quand le correspondant est inconnu. */
        fun record(info: CallInfo?, unknownTitle: Int) = Recording(
            id = id,
            // Nom proposé ; l'application le rend unique dans son dossier.
            fileName = Format.fileName(app.getString(R.string.file_prefix), call.startedAt, info?.contactName ?: info?.number),
            startedAt = call.startedAt,
            durationMs = durationMs,
            direction = info?.direction ?: call.direction,
            number = info?.number,
            // Correspondant inconnu : ce n'est pas un numéro masqué.
            contactName = if (info == null) app.getString(unknownTitle) else info.contactName,
            sizeBytes = file.length(),
            silent = silent,
            audioSource = source ?: s.source,
        )
        try {
            AppLink.liveStop(app)
            // Relus avant de juger : la lecture du décroché a pu échouer, ou une règle changer pendant l'appel.
            rules = AppLink.freshSettings(app) ?: AppLink.knownSettings(app) ?: s
            // Sans numéro ni nom : dit si la décision repose sur des réglages que le décroché n'avait pas.
            if (rules.rules != s.rules || rules.filter != s.filter) {
                CallJournal.log(app, "Réglages différents de ceux du décroché")
            }
            val found = resolve(call.startedAt, endedAt).also { participants = it }
            val info = found.firstOrNull()
            note(keep = null)
            AppLink.checkpoint("correspondant")
            val verdict = CallEnd.judge(rules, file.length(), durationMs, found)
            note(verdict.keep)
            AppLink.checkpoint("decision")
            CallJournal.log(app, verdict.journal)
            if (!verdict.keep) {
                AppLink.drop(file)
                return
            }
            AppLink.enqueue(app, record(info, R.string.number_unavailable), file, wave)
            deliverAndNotify(app)
        } catch (e: Throwable) {
            // Une erreur qui remonterait arrêterait le Helper, donc l'enregistrement de l'appel suivant.
            Log.e(TAG, "Fin d'appel en échec", e)
            CallJournal.log(app, "Fin d'appel en échec (${e.javaClass.simpleName})")
            runCatching {
                // Déjà en file, ou jeté.
                if (file.length() == 0L) return
                // Correspondant jamais lu : le journal peut encore le donner de façon sûre.
                var found = participants.orEmpty()
                if (found.isEmpty()) {
                    found = runCatching { AppLink.readLog(app, call.startedAt, endedAt, call.direction, after) }.getOrDefault(emptyList())
                    if (found.isNotEmpty()) participants = found
                }
                val keep = CallEnd.judge(rules, file.length(), durationMs, found).keep
                note(keep)
                if (!keep) {
                    AppLink.drop(file)
                    return
                }
                AppLink.enqueue(app, record(found.firstOrNull(), R.string.recovered_call), file, wave)
                deliverAndNotify(app)
            }.onFailure { Log.e(TAG, "Mise en file de secours impossible", it) }
        }
    }

    private fun deliverAndNotify(app: Context) {
        AppLink.deliver(app)
        // Application absente ou injoignable, ou disque plein : l'enregistrement attend dans le Helper.
        val pending = AppLink.pendingCount(app)
        CallJournal.log(app, if (pending > 0) "Remise à l'application en attente ($pending)" else "Remis à l'application")
        AppLink.notifyPending(app)
    }
}
