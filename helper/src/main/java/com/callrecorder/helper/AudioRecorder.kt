package com.callrecorder.helper

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.callrecorder.core.AudioQuality
import com.callrecorder.core.AudioSourceOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

/**
 * Enregistrement AAC (.m4a) avec MediaRecorder.
 * Si la source choisie est refusée par le téléphone, les suivantes sont essayées dans l'ordre.
 * Stéréo d'abord (micro du bas et micro du haut, pour distinguer ma voix de celle de l'écouteur), mono si le
 * téléphone la refuse. Même débit : le fichier n'est pas plus lourd.
 * Le niveau sonore est relevé toutes les 200 ms pour dessiner la forme d'onde et détecter un enregistrement muet.
 *
 * Kit mains libres ou écouteurs Bluetooth connectés : les micros du téléphone sont imposés. Sinon Android
 * enregistre le micro Bluetooth, qui ne capte que ma voix (en voiture, le correspondant sort des haut-parleurs :
 * seuls les micros du téléphone l'entendent).
 */
class AudioRecorder(private val context: Context) {
    // Lu par l'échantillonneur (fil principal), arrêté sur le fil du micro (CallSession).
    @Volatile private var recorder: MediaRecorder? = null
    private var sampler: Job? = null
    private val wave = ByteArrayOutputStream()
    @Volatile private var peak = 0

    var usedSource: AudioSourceOption? = null
        private set

    /** Entrée réellement utilisée (« micro du téléphone », « Bluetooth »…), pour le journal. */
    var routedInput: String? = null
        private set

    /** Nombre de canaux enregistrés (2 si la stéréo a été acceptée). */
    var usedChannels: Int = 1
        private set

    fun start(file: File, preferred: AudioSourceOption, quality: AudioQuality, scope: CoroutineScope): Boolean {
        val order = listOf(preferred) + FALLBACK.filter { it != preferred }
        for (source in order) for (channels in intArrayOf(2, 1)) {
            val r = newRecorder()
            try {
                r.setAudioSource(source.source)
                if (Build.VERSION.SDK_INT >= 28) phoneMicIfBluetooth()?.let { r.setPreferredDevice(it) }
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(channels)
                r.setAudioSamplingRate(quality.sampleRate)
                r.setAudioEncodingBitRate(quality.bitRate)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                recorder = r
                usedSource = source
                usedChannels = channels
                routedInput = if (Build.VERSION.SDK_INT >= 28) r.routedDevice?.let { inputName(it.type) } else null
                Log.i(TAG, "Enregistrement : ${source.name}, $channels canal(aux)")
                startSampling(scope)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Source ${source.name} ($channels canal(aux)) refusée", e)
                runCatching { r.reset() }
                runCatching { r.release() }
                file.delete()
            }
        }
        return false
    }

    /** Renvoie la forme d'onde (un octet 0–255 par 200 ms) et si l'enregistrement est muet. */
    fun stop(): Pair<ByteArray, Boolean> {
        sampler?.cancel()
        sampler = null
        recorder?.let { r ->
            // stop() échoue si rien n'a été encodé (appel très court) : le fichier est alors inutilisable.
            runCatching { r.stop() }.onFailure { Log.w(TAG, "stop", it) }
            runCatching { r.release() }
        }
        recorder = null
        val silent = peak == 0
        return wave.toByteArray() to silent
    }

    private fun startSampling(scope: CoroutineScope) {
        wave.reset()
        peak = 0
        sampler = scope.launch {
            while (isActive) {
                delay(SAMPLE_MS)
                val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                if (amp > peak) peak = amp
                // Racine carrée : les voix faibles restent visibles à côté des voix fortes.
                wave.write((sqrt(amp / 32767.0).coerceIn(0.0, 1.0) * 255).toInt())
            }
        }
    }

    @Suppress("DEPRECATION")
    /** Micro intégré du téléphone, si une entrée Bluetooth (kit voiture, écouteurs) est connectée ; sinon null. */
    private fun phoneMicIfBluetooth(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < 28) return null
        val inputs = context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_INPUTS) ?: return null
        val bluetooth = inputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        return if (bluetooth) inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC } else null
    }

    private fun inputName(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "micro du téléphone"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "casque filaire"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        AudioDeviceInfo.TYPE_TELEPHONY -> "téléphonie"
        else -> if (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET) "Bluetooth LE" else "type $type"
    }

    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()

    companion object {
        private const val TAG = "AudioRecorder"
        const val SAMPLE_MS = 200L
        private val FALLBACK = listOf(
            AudioSourceOption.VOICE_RECOGNITION,
            AudioSourceOption.MIC,
            AudioSourceOption.VOICE_COMMUNICATION,
        )
    }
}
