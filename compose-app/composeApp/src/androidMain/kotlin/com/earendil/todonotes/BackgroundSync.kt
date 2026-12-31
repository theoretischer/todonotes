package com.earendil.todonotes

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Gleicht auch bei geschlossener App ab. Sonst klingelt eine Aufgabe, die anderswo
 * angelegt wurde (Web, PC, Assistent), erst nach dem nächsten Öffnen: die Alarme
 * plant der Sync.
 *
 * Ein Wecker statt eines Hintergrund-Jobs, weil Android Jobs im Ruhezustand
 * stundenlang aufschiebt. Jeder Durchlauf stellt den nächsten; nach Neustart und
 * Update stößt das System die Kette neu an.
 */
class BackgroundSync : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // Bald abgleichen: nach einem Neustart sind auch die Erinnerungen weg.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> schedule(context, SOON_MS)
            ACTION_SYNC -> {
                schedule(context)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        // Ohne Anmeldung tut sync() nichts; Fehler behält es für sich.
                        val done = withTimeoutOrNull(LIMIT_MS) { ContainerAccess.get(context).syncManager.sync() }
                        Log.i(TAG, "Abgleich im Hintergrund, erfolgreich=$done")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "BackgroundSync"
        private const val ACTION_SYNC = "com.earendil.todonotes.ACTION_SYNC"
        private const val EVERY_MS = 15 * 60 * 1000L
        private const val SOON_MS = 60 * 1000L

        /** Länger darf ein Empfänger im Hintergrund nicht brauchen. */
        private const val LIMIT_MS = 9_000L

        /** Stellt den nächsten Abgleich; ein schon gestellter wird ersetzt. */
        fun schedule(context: Context, delayMs: Long = EVERY_MS) {
            val intent = Intent(context, BackgroundSync::class.java).setAction(ACTION_SYNC)
            val pending = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val alarms = context.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + delayMs
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            } catch (e: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            }
        }
    }
}
