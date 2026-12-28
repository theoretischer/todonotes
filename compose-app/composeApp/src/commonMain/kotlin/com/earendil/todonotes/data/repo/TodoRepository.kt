package com.earendil.todonotes.data.repo

import com.earendil.todonotes.data.TodoNotesDatabase
import com.earendil.todonotes.data.entity.Todo
import com.earendil.todonotes.data.entity.NotificationStyle
import com.earendil.todonotes.data.sync.SyncManager
import com.earendil.todonotes.notification.AlarmScheduler
import kotlinx.coroutines.flow.Flow

/**
 * Repository für Todos (M7a — commonMain).
 *
 * Änderungen zur alten Android-Version:
 *  - Context → TodoNotesDatabase injected (Service-Locator)
 *  - java.util.UUID → kotlin.uuid.Uuid
 *  - System.currentTimeMillis() → Clock.System.now() (via [nowMs])
 *  - AlarmScheduler (static) → injected Interface
 *
 * Semantik bleibt 1:1 wie die alte App.
 */
class TodoRepository(
    private val db: TodoNotesDatabase,
    private val alarmScheduler: AlarmScheduler,
    private val syncManager: SyncManager? = null
) {
    private val dao = db.todoDao()

    fun observeOpenTodos(): Flow<List<Todo>> = dao.observeOpenTodos()
    fun observeCompletedTodos(): Flow<List<Todo>> = dao.observeCompletedTodos()

    /** Einzelnes Todo laden (für AlarmReceiver Re-Arm). */
    suspend fun getById(id: String): Todo? = dao.getById(id)

    private fun dirty() { syncManager?.markDirty() }

    suspend fun createTodo(
        title: String,
        notes: String = "",
        dueAt: Long?,
        recurrence: String? = null,
        logToHistory: Boolean = true,
        notificationStyle: Int = NotificationStyle.FULLSCREEN.value
    ): Todo {
        val now = nowMs()
        val todo = Todo(
            id = randomUuidString(),
            title = title.trim(),
            notes = notes.trim(),
            dueAt = dueAt,
            recurrence = recurrence,
            createdAt = now,
            updatedAt = now,
            logToHistory = logToHistory,
            notificationStyle = notificationStyle
        )
        dao.upsert(todo)
        scheduleAlarmFor(todo)
        dirty()
        return todo
    }

    /**
     * Todo abhaken:
     * - completedAt setzen
     * - Falls logToHistory false → soft-delete (verschwindet aus Liste, nicht im Verlauf)
     * - Falls recurrence gesetzt → nächste Occurrence berechnen und als neues offenes Todo anlegen
     * - Alarm für das alte Todo canceln
     *
     * RRULE-Semantik (M6): nächste Occurrence streng nach max(fromDue, now) —
     * überfällige Todos springen in die Zukunft statt einzeln abgehakt zu werden.
     */
    suspend fun completeTodo(id: String) {
        val now = nowMs()
        val todo = dao.getById(id) ?: return
        alarmScheduler.cancelAlarm(id, todo.dueAt ?: now)
        // Erinnerung aus der Leiste räumen (Android: ongoing-Notification;
        // ohne diesen Call bliebe sie — und der Launcher-Badge — nach dem
        // Abhaken ewig stehen)
        alarmScheduler.cancelNotification(id)

        if (todo.logToHistory) {
            dao.markCompleted(id, now)
        } else {
            dao.softDelete(id, now)
        }

        // Wiederkehrende Aufgabe: nächste Occurrence neu einplanen
        todo.recurrence?.let { rrule ->
            val nextDue = RecurrenceEngine.nextOccurrence(rrule, todo.dueAt, now)
            if (nextDue != null) {
                createTodo(
                    title = todo.title,
                    notes = todo.notes,
                    dueAt = nextDue,
                    recurrence = rrule,
                    logToHistory = todo.logToHistory,
                    // Bug 13: Style DURCHREICHEN statt Default — sonst fiel jede
                    // folgende Occurrence auf Vollbild zurück („merkt sich nur
                    // bis zur nächsten Wiederholung").
                    notificationStyle = todo.notificationStyle
                )
            }
        }
        dirty()
    }

    /** Todo wieder öffnen (Verlauf → offene Liste). */
    suspend fun reopenTodo(id: String) {
        val now = nowMs()
        val todo = dao.getById(id) ?: return
        dao.upsert(todo.copy(completedAt = null, updatedAt = now))
        scheduleAlarmFor(todo.copy(completedAt = null))
        dirty()
    }

    suspend fun softDelete(id: String) {
        val todo = dao.getById(id) ?: return
        alarmScheduler.cancelAlarm(id, todo.dueAt ?: nowMs())
        alarmScheduler.cancelNotification(id)
        dao.softDelete(id, nowMs())
        dirty()
    }

    suspend fun updateTodo(todo: Todo) {
        dao.upsert(todo.copy(updatedAt = nowMs()))
        alarmScheduler.cancelAlarm(todo.id, todo.dueAt ?: nowMs())
        alarmScheduler.cancelNotification(todo.id)
        scheduleAlarmFor(todo)
        dirty()
    }

    /** Bearbeiten über Form-Daten (wie im UI eingegeben). */
    suspend fun updateTodoFromForm(
        id: String,
        title: String,
        notes: String,
        dueAt: Long?,
        recurrence: String?,
        logToHistory: Boolean,
        notificationStyle: Int = NotificationStyle.FULLSCREEN.value
    ) {
        val existing = dao.getById(id) ?: return
        val oldDue = existing.dueAt ?: nowMs()
        alarmScheduler.cancelAlarm(id, oldDue)
        alarmScheduler.cancelNotification(id)
        val updated = existing.copy(
            title = title.trim(),
            notes = notes.trim(),
            dueAt = dueAt,
            recurrence = recurrence,
            logToHistory = logToHistory,
            notificationStyle = notificationStyle,
            updatedAt = nowMs()
        )
        dao.upsert(updated)
        scheduleAlarmFor(updated)
        dirty()
    }

    private fun scheduleAlarmFor(todo: Todo) {
        val due = todo.dueAt ?: return
        alarmScheduler.scheduleAlarm(due, todo.id, todo.title, todo.notes, todo.notificationStyle)
    }
}
