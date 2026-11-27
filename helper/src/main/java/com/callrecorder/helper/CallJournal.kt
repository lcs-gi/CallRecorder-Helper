package com.callrecorder.helper

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal des appels du Helper, pour comprendre après coup un appel non enregistré : heure, état du téléphone,
 * décisions (réglages lus, micro démarré, enregistrement gardé ou jeté). Jamais de numéro ni de nom.
 * Fichier `files/journal.txt` du Helper, limité aux [MAX_LINES] dernières lignes ; il ne quitte pas le téléphone.
 */
object CallJournal {
    private const val TAG = "CallJournal"
    private const val MAX_LINES = 400
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)

    @Synchronized
    fun log(context: Context, event: String) {
        Log.i(TAG, event)
        runCatching {
            val file = File(context.applicationContext.filesDir, "journal.txt")
            val lines = if (file.exists()) file.readLines() else emptyList()
            val kept = (lines + "${time.format(Date())} $event").takeLast(MAX_LINES)
            file.writeText(kept.joinToString("\n", postfix = "\n"))
        }
    }

    fun stateName(state: Int) = when (state) {
        0 -> "IDLE"
        1 -> "RINGING"
        2 -> "OFFHOOK"
        else -> state.toString()
    }
}
