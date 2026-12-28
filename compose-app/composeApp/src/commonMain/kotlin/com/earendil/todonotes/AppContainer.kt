package com.earendil.todonotes

import com.earendil.todonotes.data.TodoNotesDatabase
import com.earendil.todonotes.data.buildDatabase
import com.earendil.todonotes.data.linkpreview.createLinkMetaProxy
import com.earendil.todonotes.data.repo.ChatMessageRepository
import com.earendil.todonotes.data.repo.FolderRepository
import com.earendil.todonotes.data.repo.HabitRepository
import com.earendil.todonotes.data.repo.LinkPreviewRepository
import com.earendil.todonotes.data.repo.NoteRepository
import com.earendil.todonotes.data.repo.nowMs
import com.earendil.todonotes.data.repo.TodoRepository
import com.earendil.todonotes.data.sync.AuthManager
import com.earendil.todonotes.data.sync.SyncManager
import com.earendil.todonotes.data.sync.SseClient
import com.earendil.todonotes.data.sync.SyncPrefs
import com.earendil.todonotes.data.sync.createHttpClient
import com.earendil.todonotes.notification.AlarmScheduler
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Service-Locator für die App (M7a — commonMain).
 *
 * Zentrale Abhängigkeits-Erstellung: Datenbank, Repositories, Sync-Stack.
 * Wird pro Plattform-Einstiegspunkt einmal erstellt und an [App] übergeben.
 *
 * Da alles shared ist, ist das der einzige Platz, an dem die DB gebaut wird —
 * kein Context/Platform-spezifisches Wissen hier (das passiert in
 * [getDatabaseBuilder] expect/actual).
 */
class AppContainer(
    val alarmScheduler: AlarmScheduler
) {
    val database: TodoNotesDatabase = buildDatabase()

    // Sync-Stack (M5) — vor Repos, damit diese markDirty() aufrufen können.
    val syncPrefs: SyncPrefs = SyncPrefs()
    val httpClient: HttpClient = createHttpClient()
    val syncManager: SyncManager = SyncManager(database, syncPrefs, httpClient) { todos ->
        // Android-Teil des Sync-Hooks: Todos, die auf einem ANDEREN Gerät
        // erledigt/gelöscht/geändert wurden — Tray-Notifications räumen
        // und neue fällige planen, sonst bleibt die Erinnerung (und der
        // Launcher-Badge) hier ewig stehen bzw. alarmiert nie.
        // NoopAlarmScheduler (Desktop/Wasm) ignoriert das einfach.
        for (t in todos) {
            val done = t.completedAt != null || t.deletedAt != null
            if (done) {
                alarmScheduler.cancelAlarm(t.id, t.dueAt ?: 0L)
                alarmScheduler.cancelNotification(t.id)
            } else {
                // Offen geblieben: ggf. neu planen (dueAt kann sich geändert
                // haben, z.B. am PC verschoben). Cancel+Neuplan ist idempotent.
                t.dueAt?.let { due ->
                    if (due > nowMs()) {
                        alarmScheduler.cancelAlarm(t.id, due)
                        alarmScheduler.scheduleAlarm(due, t.id, t.title, t.notes, t.notificationStyle)
                    }
                }
            }
        }
    }
    val authManager: AuthManager = AuthManager(syncPrefs, httpClient)
    val sseClient: SseClient = SseClient(httpClient, syncPrefs, syncManager)

    // Repositories (markDirty → Auto-Sync)
    val todoRepository: TodoRepository = TodoRepository(database, alarmScheduler, syncManager)
    val habitRepository: HabitRepository = HabitRepository(database, syncManager)
    val folderRepository: FolderRepository = FolderRepository(database, syncManager)
    val noteRepository: NoteRepository = NoteRepository(database, syncManager)
    val chatMessageRepository: ChatMessageRepository = ChatMessageRepository(database, syncManager)

    /** F7 Link-Vorschau: Open-Graph-Fetch + lokaler Cache (kein Sync).
     *  Auf Wasm blockt CORS jeden externen Fetch → dort läuft alles über
     *  den Backend-Proxy /linkmeta (token + serverUrl live aus SyncPrefs
     *  gelesen — Proxy hält keine Snapshots, Logout/Login zieht sofort). */
    val linkPreviewRepository: LinkPreviewRepository by lazy {
        LinkPreviewRepository(
            database.linkPreviewDao(),
            httpClient,
            createLinkMetaProxy(httpClient, { syncPrefs.serverUrl }, { syncPrefs.token })
        )
    }

    /** Globaler Coroutine-Scope für Hintergrund-Arbeit (z.B. Auto-Sync, M8). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob())

    /** Callback: wird aufgerufen wenn die App in den Vordergrund kommt
     *  (Android: ON_RESUME, Web: visibilitychange→visible, Desktop:
     *  Window-Focus). Wird von TodoNotesApp gesetzt, um einen Sync
     *  zu triggern — so werden Änderungen vom anderen Gerät sofort
     *  übernommen, wenn man die App wieder öffnet. */
    var onAppResume: (() -> Unit)? = null

    /** „Teilen mit der App“ (M16): Der via ACTION_SEND geteilte Text.
     *  Wird von der Android-MainActivity (ShareFlowController) gesetzt,
     *  landet als Prefill im Quick-Add und wird beim Beenden der
     *  Share-Situation (Aufgabe erstellt / an Notiz angehängt / verworfen)
     *  wieder auf null gesetzt. Auf Web/Desktop bleibt er null. */
    var sharedText: String? = null

    /** Plattform-spezifische Lifecycle-Events registrieren (Android:
     *  ON_RESUME, Web: visibilitychange, Desktop: Window-Focus).
     *  Ruft bei „App in den Vordergrund" [onAppResume] auf.
     *  Wird einmalig vom plattformspezifischen Entry-Point aufgerufen. */
    fun setupAppLifecycle() = setupAppLifecyclePlatform(this)

    /** Aufräumen (z.B. HttpClient schließen). Bei App-Shutdown. */
    fun close() {
        httpClient.close()
    }

    /** Lokale DB komplett leeren (nach Server-Wipe).
     *  Delegiert an SyncManager (hat direkten DB-Zugriff). */
    suspend fun clearAllLocalData() {
        syncManager.clearAllLocalData()
    }
}
