package com.earendil.todonotes

import android.content.Context
import com.earendil.todonotes.data.setAppContext
import com.earendil.todonotes.notification.AndroidAlarmScheduler
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Globaler Zugriff auf den [AppContainer] (M8).
 *
 * Nötig für Komponenten, die ohne MainActivity laufen können:
 * [com.earendil.todonotes.notification.AlarmReceiver] und
 * [com.earendil.todonotes.notification.FullScreenAlarmActivity] —
 * der AlarmManager kann den App-Prozess starten und den Receiver
 * feuern, ohne dass MainActivity jemals onCreate durchlief.
 *
 * Lazy-Singleton: Der erste Aufrufer (meist MainActivity) erstellt
 * den Container; alle weiteren bekommen dieselbe Instanz (eine DB,
 * ein SyncManager, keine Duplikate).
 */
object ContainerAccess {

    @Volatile
    private var container: AppContainer? = null

    fun get(context: Context): AppContainer {
        container?.let { return it }
        synchronized(this) {
            container?.let { return it }
            // DB-Builder braucht den App-Context (getDatabasePath).
            setAppContext(context.applicationContext)
            val c = AppContainer(alarmScheduler = AndroidAlarmScheduler(context.applicationContext))
            container = c
            return c
        }
    }

    /**
     * Abhaken aus Benachrichtigung oder Vollbild. Vorher abgleichen: die Aufgabe
     * kann anderswo längst erledigt oder verschoben sein. Ohne Netz geht es nach
     * ein paar Sekunden trotzdem weiter.
     */
    suspend fun completeFromAlarm(context: Context, todoId: String) {
        val container = get(context)
        withTimeoutOrNull(3_000L) { container.syncManager.sync() }
        container.todoRepository.completeTodo(todoId)
        // App evtl. nicht offen → Auto-Sync läuft nicht.
        withTimeoutOrNull(5_000L) { container.syncManager.sync() }
    }
}
