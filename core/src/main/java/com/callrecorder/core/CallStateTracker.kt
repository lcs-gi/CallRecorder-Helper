package com.callrecorder.core

import com.callrecorder.core.Direction

/**
 * Transforme les états de téléphonie (repos / sonnerie / décroché) en début et fin d'enregistrement.
 * Sonnerie puis décroché = appel entrant ; décroché directement depuis le repos = appel sortant.
 * Sans repos ni sonnerie vus (service démarré en plein appel), le sens est inconnu.
 * Un double appel (mise en attente) reste dans le même enregistrement.
 */
class CallStateTracker(private val clock: () -> Long = System::currentTimeMillis) {
    /**
     * Heure du dernier retour au repos (appel manqué ou refusé compris). null tant que le téléphone n'a pas été vu au
     * repos (service démarré en plein appel). Une ligne du journal datée après ne peut pas venir d'un appel précédent.
     */
    var idleAt: Long? = null
        private set
    private var received = false

    sealed interface Action {
        data class Start(val direction: Direction) : Action
        data object Stop : Action
    }

    private var last = IDLE
    private var ringing = false
    var inCall = false
        private set

    fun onState(state: Int): Action? {
        // Avant le retour sur état identique : le tout premier état reçu peut être le repos.
        if (state == IDLE && (state != last || !received)) idleAt = clock()
        received = true
        if (state == last) return null
        val previous = last
        last = state
        return when (state) {
            RINGING -> { if (!inCall) ringing = true; null }
            OFFHOOK -> if (!inCall) {
                inCall = true
                Action.Start(
                    when {
                        ringing || previous == RINGING -> Direction.INCOMING
                        idleAt == null -> Direction.UNKNOWN
                        else -> Direction.OUTGOING
                    },
                )
            } else null
            IDLE -> {
                ringing = false
                if (inCall) { inCall = false; Action.Stop } else null // appel manqué ou refusé : rien
            }
            else -> null
        }
    }

    companion object {
        // Valeurs de TelephonyManager.CALL_STATE_*.
        const val IDLE = 0
        const val RINGING = 1
        const val OFFHOOK = 2
    }
}
