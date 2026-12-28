package com.earendil.todonotes.notification

/**
 * Plant/cancelt Alarme für fällige Todos (expect/actual, M7a).
 *
 * - Android: echte AlarmManager + Notification (M8), [NotificationStyle]
 *   steuert ob Vollbild / nur Benachrichtigung / stumm
 * - Desktop/Wasm: noop (keine nativen Alarme; später ggf. Browser-Notifications)
 *
 * Das Interface lebt in commonMain, damit [TodoRepository] plattformunabhängig
 * damit arbeiten kann. Die Implementierung wird injected (Service-Locator).
 */
interface AlarmScheduler {
    /** Alarm für [dueAt] (millis) planen. [notificationStyle] = NotificationStyle.value. */
    fun scheduleAlarm(
        dueAt: Long,
        todoId: String,
        title: String,
        notes: String?,
        notificationStyle: Int = 0
    )

    /** Alarm für dieses Todo canceln (falls vorhanden). */
    fun cancelAlarm(todoId: String, dueAt: Long)

    /**
     * Tray-Benachrichtigung für dieses Todo entfernen (Android).
     *
     * Nötig, weil Erinnerungen ONGOING sind und in der Leiste liegen bleiben
     * bis „Erledigt“ — auch wenn das Todo inzwischen in der APP abgehakt
     * oder gelöscht wurde. Ohne diesen Call bliebe die Erinnerung (und der
     * Launcher-Badge) ewig sichtbar, obwohl nichts mehr offen ist.
     * Desktop/Wasm: noop.
     */
    fun cancelNotification(todoId: String)
}
