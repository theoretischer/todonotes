package com.earendil.todonotes.notification

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.earendil.todonotes.ContainerAccess
import com.earendil.todonotes.MainActivity
import com.earendil.todonotes.data.repo.RecurrenceEngine
import com.earendil.todonotes.data.repo.nowMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Wird vom AlarmManager geweckt (M8, Port aus altem android/-Projekt).
 * Baut die Notification mit Fullscreen-Intent und bietet "Erledigt"
 * als Direkt-Action an.
 *
 * "Erledigt" läuft über TodoRepository.completeTodo → markiert erledigt
 * (oder soft-delete), plant wiederkehrende Folge-Tasks neu und markiert
 * den Sync dirty. Zusätzlich wird direkt ein Sync angestoßen — der
 * Receiver kann laufen, ohne dass die App/MainActivity offen ist
 * (Auto-Sync läuft sonst nur bei geöffneter App).
 */
class AlarmReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "todo_alarms"

        /**
         * Notification-ID per Todo (todoId.hashCode()). Früher global 1001 —
         * damit hat JEDE neue Erinnerung die vorherige GEÜBERSCHRIEBEN
         * (Nutzer-Report: „bei mehreren Benachrichtigungen wird nur eine
         * angezeigt, alte verschwinden“). Per-Todo-IDs: jede offene,
         * fällige Aufgabe hält ihre EIGENE Notification in der Leiste bis
         * „Erledigt“ — und der Launcher-Badge zählt sie automatisch mit.
         */
        internal fun notificationId(todoId: String): Int =
            1000 + (todoId.hashCode() and 0x3FFFFFFF)  // >1000, Kollisionen extrem unwahrscheinlich

        const val ACTION_COMPLETE = "com.earendil.todonotes.ACTION_COMPLETE"
        const val EXTRA_TODO_ID = "todo_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.i("AlarmReceiver", "onReceive action=$action")

        if (action == ACTION_COMPLETE) {
            val todoId = intent.getStringExtra(EXTRA_TODO_ID)
            if (todoId != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val container = ContainerAccess.get(context)
                    container.todoRepository.completeTodo(todoId)
                    // App evtl. nicht offen → Auto-Sync läuft nicht. Direkt
                    // pushen, damit andere Geräte die Erledigung sofort sehen.
                    container.syncManager.sync()
                    Log.i("AlarmReceiver", "Todo $todoId abgehakt via Notification-Action")
                }
                // Notification dieses TODOS entfernen (früher: globale ID 1001
                // gecancelt — räumte auch ERINNERUNGEN ANDERER offener Todos
                // weg, die dann nirgends mehr sichtbar waren).
                NotificationManagerCompat.from(context).cancel(notificationId(todoId))
                return
            }
        }

        if (action != AndroidAlarmScheduler.ACTION_ALARM_FIRE) return

        val title = intent.getStringExtra(AndroidAlarmScheduler.EXTRA_TITLE) ?: "Aufgabe"
        val body = intent.getStringExtra(AndroidAlarmScheduler.EXTRA_BODY) ?: ""
        val todoId = intent.getStringExtra(AndroidAlarmScheduler.EXTRA_TODO_ID) ?: ""
        val style = intent.getIntExtra(AndroidAlarmScheduler.EXTRA_STYLE, 0)
        Log.i("AlarmReceiver", "Alarm gefeuert: todo=$todoId style=$style title=$title")

        // Re-Arm: Wenn das Todo OFFEN und WIEDERKEHREND ist, direkt die
        // nächste Occurrence planen (BUGFIX „nie wieder Benachrichtigung"):
        // Der Alarm feuert exakt einmal — wird das Todo nicht abgehakt,
        // würde sonst nie wieder ein Alarm geplant. So kommt die Erinnerung
        // jeden Fälligkeitstag, bis „Erledigt“/Löschen (→ cancelAlarm).
        // Nicht-erledigte (overdue) Occurrences überspringen wir — sie sind
        // bereits über die laufende Notification sichtbar.
        if (todoId.isNotEmpty()) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val container = ContainerAccess.get(context)
                    val todo = container.todoRepository.getById(todoId)
                    if (todo != null && todo.completedAt == null &&
                        todo.deletedAt == null && !todo.recurrence.isNullOrEmpty()
                    ) {
                        val next = RecurrenceEngine.nextOccurrence(
                            todo.recurrence!!,
                            todo.dueAt,
                            nowMs()
                        )
                        if (next != null) {
                            container.alarmScheduler.scheduleAlarm(
                                next, todo.id, todo.title, todo.notes,
                                todo.notificationStyle
                            )
                            Log.i(
                                "AlarmReceiver",
                                "Re-Arm: nächste Occurrence für todo=${todo.id} geplant"
                            )
                        }
                    }
                } catch (e: Throwable) {
                    // Wasm-Strictness ist hier irrelevant (Android-only), aber
                    // robust gegen DB-Fehler beim Receiver-Start.
                    Log.e("AlarmReceiver", "Re-Arm fehlgeschlagen für todo=$todoId", e)
                }
            }
        }

        // Stumm: gar keine Benachrichtigung — Alarm feuert nur intern.
        if (style == 2) return

        NotificationHelper.ensureChannel(context)

        // Fullscreen-Intent → FullScreenAlarmActivity
        val fullScreenIntent = Intent(context, FullScreenAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra("title", title)
            putExtra("body", body)
            putExtra(EXTRA_TODO_ID, todoId)
        }
        val fullScreenPending = PendingIntent.getActivity(
            context, todoId.hashCode(), fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
                        PendingIntent.FLAG_IMMUTABLE else 0
        )

        // "Erledigt"-Action direkt in der Notification
        val completeIntent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = ACTION_COMPLETE
            putExtra(EXTRA_TODO_ID, todoId)
        }
        val completePending = PendingIntent.getBroadcast(
            context, todoId.hashCode() xor 0x1000, completeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
                        PendingIntent.FLAG_IMMUTABLE else 0
        )

        // Tap auf Notification (ohne Fullscreen) → App öffnen
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
                        PendingIntent.FLAG_IMMUTABLE else 0
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(
                if (style == 1) NotificationCompat.PRIORITY_DEFAULT
                else NotificationCompat.PRIORITY_MAX
            )
            .setCategory(
                if (style == 1) NotificationCompat.CATEGORY_REMINDER
                else NotificationCompat.CATEGORY_ALARM
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Vollbild nur bei style 0; style 1 = normale Benachrichtigung
            .setFullScreenIntent(fullScreenPending, style == 0)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.checkbox_on_background, "Erledigt", completePending)
            // Ongoing: bleibt im Benachrichtigungsmenü, bis die Aufgabe
            // abgeschlossen ist ("Erledigt") — nicht wegswipbar.
            .setOngoing(true)
            .setAutoCancel(false)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId(todoId), notification)
            Log.i("AlarmReceiver", "Notification gepostet id=${notificationId(todoId)} (fullscreenIntent=${style == 0})")
        } catch (se: SecurityException) {
            Log.e("AlarmReceiver", "POST_NOTIFICATIONS fehlt", se)
        }
    }
}
