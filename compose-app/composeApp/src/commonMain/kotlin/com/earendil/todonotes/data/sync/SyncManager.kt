package com.earendil.todonotes.data.sync

import com.earendil.todonotes.data.TodoNotesDatabase
import androidx.room3.withWriteTransaction
import com.earendil.todonotes.data.entity.CadenceType
import com.earendil.todonotes.data.entity.ChatMessage
import com.earendil.todonotes.data.entity.Folder
import com.earendil.todonotes.data.entity.Habit
import com.earendil.todonotes.data.entity.HabitHistoryEntry
import com.earendil.todonotes.data.entity.HabitLog
import com.earendil.todonotes.data.entity.HabitType
import com.earendil.todonotes.data.entity.Note
import com.earendil.todonotes.data.entity.NoteType
import com.earendil.todonotes.data.entity.Todo
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import com.earendil.todonotes.data.repo.serverTimeOffset

/**
 * Führt einen Sync-Zyklus aus (M5: Ktor statt Retrofit):
 *  1. Alle lokalen Zeilen einsammeln → ChangesBundle
 *  2. POST /sync mit last_synced_at + clientId
 *  3. Server-Änderungen in Room einspielen (REPLACE)
 *  4. last_synced_at = newSyncedAt persistieren
 *
 * Conflict Resolution passiert SERVER-seitig (Last-Write-Wins über updated_at).
 * Client-seitig gewinnt der Server, außer bei Zeilen, die sich geändert haben,
 * während die Anfrage unterwegs war (siehe [keepNewerLocal]).
 *
 * Der HttpClient wird von außen reingereicht (shared mit AuthManager),
 * damit Engine + Config nur einmal erstellt werden.
 */
class SyncManager(
    private val db: TodoNotesDatabase,
    private val prefs: SyncPrefs,
    private val httpClient: HttpClient,
    // Optional: Android-Alarm-Scheduler — mitgegeben, damit der Sync
    // Benachrichtigungen nachziehen kann, die auf ANDEREN Geräten
    // erledigt/gelöscht/geändert wurden (sonst bleibt die ongoing-
    // Notification + Launcher-Badge ewig stehen bzw. neue fällige
    // Todos aus dem Sync planen nie). Noop auf Desktop/Wasm.
    private val onTodosChanged: (suspend (todos: List<Todo>) -> Unit)? = null
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** Aktuelle userId für lokale Entities (aus prefs, nicht hardcoded). */
    private val userId get() = prefs.userId

    init {
        // Persistierten serverTimeOffset beim Start laden — sonst wäre nowMs()
        // = Client-Zeit bis zum ersten Sync (kann ahead sein → LWW-Probleme,
        // gelöschte Items mit zukünftigem updatedAt → Resurrektion).
        com.earendil.todonotes.data.repo.serverTimeOffset = prefs.serverTimeOffset
    }

    /** Auto-Sync: debounced. Wenn lokale Änderung → markDirty() →
     *  nach 100ms sync(). Mehrere schnelle Änderungen werden gebündelt. */
    private val _dirty = MutableStateFlow(0)
    private var scope: CoroutineScope? = null

    /** True wenn lokale Änderungen noch nicht gepusht wurden.
     *  Pull-only Syncs (SSE) überspringen dann den Upload (34KB sparen). */
    private var pendingPush = false

    /** Mutex: nur ein sync() zur Zeit (vermeidet SQLITE_BUSY auf Wasm
     *  mit single-connection-pool). Auto-Sync + SSE-Push konkurrieren sonst. */
    private val syncMutex = Mutex()

    /** Reaktiver Sync-Zustand für die UI (Save-Indikator oben rechts).
     *  - lastSyncAt: wann der letzte erfolgreiche Sync war (ms epoch)
     *  - syncing: gerade am Syncen
     *  - hasError: letzter Sync fehlgeschlagen
     *  - pending: lokale Änderungen noch nicht gepusht */
    data class SyncState(
        val lastSyncAt: Long = 0L,
        val syncing: Boolean = false,
        val hasError: Boolean = false,
        val pending: Boolean = false
    )
    private val _syncState = MutableStateFlow(SyncState(lastSyncAt = prefs.lastSyncAt))
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    /** Der Server erkennt die Anmeldung nicht mehr (abgelaufen, Passwort
     *  geändert, Benutzer gelöscht). */
    var onUnauthorized: (() -> Unit)? = null

    /** Wird aufgerufen wenn lokale Daten geändert wurden (Repositories).
     *  Triggert einen debounced Auto-Sync (300ms). */
    fun markDirty() {
        _dirty.value++
        pendingPush = true
        _syncState.value = _syncState.value.copy(pending = true)
    }

    /** SSE-Push: Server hat neue Daten → sofort pullen (ohne notify,
     *  sonst Ping-Pong zwischen 2 Clients). Resilient: Exceptions werden
     *  geloggt, killen aber nicht den Scope. */
    fun onRemoteChanged() {
        scope?.launch {
            try { sync(notify = false) }
            catch (e: Throwable) { println("SYNC[onRemoteChanged]: ${e::class.simpleName}: ${e.message}") }
        }
    }

    /** Auto-Sync starten. Einmal nach Login aufrufen.
     *  Resilient: wenn sync() eine Exception wirft, wird sie geloggt und
     *  die collect-Schleife läuft weiter (statt den ganzen auto-sync zu
     *  killen — das war die Ursache für „sync kackt ab bis Neustart"). */
    fun startAutoSync(s: CoroutineScope) {
        scope = s
        s.launch {
            _dirty
                .filter { it > 0 }
                .debounce(100)
                .collect {
                    try { sync() }
                    catch (e: Throwable) {
                        println("SYNC[auto]: ${e::class.simpleName}: ${e.message}")
                    }
                }
        }
    }

    /** Führt einen Sync aus. Liefert true bei Erfolg, false bei Fehler
     *  (Fehlermeldung steht dann in prefs.lastSyncResult).
     *
     *  notify: true (default) = lokale Änderungen pushen + andere Clients
     *  benachrichtigen. false = nur pullen (SSE-getriggert), kein notify
     *  → verhindert Ping-Pong zwischen 2 Clients. */
    suspend fun sync(notify: Boolean = true): Boolean {
        return syncMutex.withLock { syncInternal(notify) }
    }

    private suspend fun syncInternal(notify: Boolean): Boolean {
        if (!prefs.isConfigured) {
            prefs.lastSyncResult = "Nicht konfiguriert (Server-URL/Token fehlt)"
            return false
        }
        _syncState.value = _syncState.value.copy(syncing = true)
        return try {
            val t0 = Clock.System.now().toEpochMilliseconds()
            // Upload nur wenn nötig: lokale Änderungen pending ODER Push-Sync
            // (manuell). Pull-only (SSE-getriggert) ohne pending Änderungen
            // lädt nichts hoch — spart DB-Read + 34KB Serialisierung.
            val dirtyAtStart = _dirty.value
            // Stand beim Absenden: daran erkennt [applyServerChanges], was sich
            // während der Anfrage lokal geändert hat.
            val snapshot = collectLocalChanges()
            val changes = if (notify || pendingPush) snapshot else ChangesBundle()
            val tCollect = Clock.System.now().toEpochMilliseconds()
            val request = SyncRequest(
                lastSyncedAt = prefs.lastSyncedAt,
                clientId = prefs.clientId,
                changes = changes,
                notify = notify
            )
            val usedToken = prefs.token
            val sentAt = Clock.System.now().toEpochMilliseconds()
            val httpResponse = httpClient.post("${prefs.serverUrl}/sync") {
                contentType(ContentType.Application.Json)
                bearerAuth(usedToken)
                setBody(request)
            }
            if (httpResponse.status.value == 401) {
                // Nur wenn inzwischen niemand neu angemeldet hat.
                if (prefs.token == usedToken) onUnauthorized?.invoke()
                throw IllegalStateException("Anmeldung abgelaufen")
            }
            val response: SyncResponse = httpResponse.body()
            val tHttp = Clock.System.now().toEpochMilliseconds()
            // Wipe-Schutz: wenn der Server einen anderen wipeEpoch liefert als
            // gespeichert, wurde der Server gewisped (oder dieser Client hat
            // noch nie gesynced). Lokale DB LEEREN bevor Server-Daten angewandt
            // werden — sonst bleiben alte lokale Zeilen (mit alter userId)
            // erhalten und würden beim nächsten Sync wieder gepusht werden.
            // Der Server hat unseren Push bereits ignoriert (wipe_epoch >
            // lastSyncedAt), wir pullen jetzt nur die aktuellen Server-Daten.
            if (response.wipeEpoch != prefs.wipeEpoch) {
                println("WIPE: server wipeEpoch=${response.wipeEpoch} local=${prefs.wipeEpoch} → clearing local DB")
                clearAllLocalData()
                prefs.wipeEpoch = response.wipeEpoch
            }
            val applied = applyServerChanges(response.serverChanges, snapshot)
            // Todos aus dem Server-Bundle dem Alarm-Hook reichen: Android
            // räumt Notifications erledigter/gelöschter Todos ab und plant
            // neu reingehende fällige. (Lücke „Web→Android-Alarme“ aus der
            // offenen Punkte-Liste — jetzt geschlossen.)
            if (applied.todos.isNotEmpty()) {
                onTodosChanged?.invoke(applied.todos.map { it.toEntity() })
            }
            prefs.lastSyncedAt = response.newSyncedAt
            prefs.lastSyncAt = Clock.System.now().toEpochMilliseconds()
            prefs.lastSyncResult = "OK"
            // Push erfolgreich — außer es kam währenddessen eine neue
            // lokale Änderung rein (Counter differs → pendingPush bleibt).
            if (_dirty.value == dirtyAtStart) pendingPush = false
            // Server-Zeit-Offset aktualisieren + persistieren: nowMs() liefert
            // ab jetzt Server-Zeit → LWW-Check funktioniert auch bei Clock-Skew.
            // Persistiert, damit beim Page-Load nicht 0 ist (sonst nowMs() =
            // Client-Zeit, die ahead sein könnte → gelöschte Items würden
            // mit zukünftigem updatedAt gepusht → Resurrektion).
            // Ab dem Absenden gerechnet, nicht ab jetzt: so geht nowMs() nie
            // hinter dem Server nach. Sonst hielte er eine Änderung kurz nach dem
            // Sync für veraltet und würde sie verwerfen.
            val offset = response.newSyncedAt - sentAt
            serverTimeOffset = offset
            prefs.serverTimeOffset = offset
            val tEnd = Clock.System.now().toEpochMilliseconds()
            val upCount = changes.todos.size + changes.habits.size + changes.habit_logs.size +
                changes.habit_history.size + changes.folders.size + changes.notes.size + changes.chat_messages.size
            val downCount = response.serverChanges.todos.size + response.serverChanges.habits.size +
                response.serverChanges.habit_logs.size + response.serverChanges.habit_history.size +
                response.serverChanges.folders.size + response.serverChanges.notes.size +
                response.serverChanges.chat_messages.size
            println("SYNC[${if (notify) "push" else "pull"}]: collect=${tCollect - t0}ms http=${tHttp - tCollect}ms apply=${tEnd - tHttp}ms rowsUp=$upCount rowsDown=$downCount")
            _syncState.value = SyncState(
                lastSyncAt = Clock.System.now().toEpochMilliseconds(),
                syncing = false,
                hasError = false,
                pending = pendingPush
            )
            true
        } catch (e: Throwable) {
            // CancellationException darf NICHT geschluckt werden — sonst
            // bricht Coroutine-Cancellation nicht mehr (Kotlin-Antipattern).
            if (e is kotlinx.coroutines.CancellationException) throw e
            println("SYNC[error]: ${e::class.simpleName}: ${e.message}")
            prefs.lastSyncResult = "Fehler: ${e.message ?: e::class.simpleName}"
            _syncState.value = _syncState.value.copy(syncing = false, hasError = true)
            false
        }
    }

    /** Health-Check (ohne Token). Liefert true, wenn Server antwortet. */
    suspend fun health(): Boolean = try {
        httpClient.get("${prefs.serverUrl}/health")
        true
    } catch (e: Throwable) {
        prefs.lastSyncResult = "Verbindung fehlgeschlagen: ${e.message ?: e::class.simpleName}"
        false
    }

    suspend fun clearAllLocalData() {
        db.withWriteTransaction {
            db.todoDao().clearAll()
            db.habitDao().clearAllHabits()
            db.habitDao().clearAllLogs()
            db.habitDao().clearAllHistory()
            db.noteDao().clearAll()
            db.folderDao().clearAll()
            db.chatMessageDao().clearAll()
        }
        prefs.lastSyncedAt = 0L
        pendingPush = false
    }

    // --- lokal → DTO ---

    private suspend fun collectLocalChanges(): ChangesBundle {
        // Full Up-Sync: alle lokalen Rows schicken (nicht nur getSince).
        // Der Server wendet LWW an (existing.updatedAt >= incoming → skip),
        // unveränderte Rows werden ignoriert → kein SSE-Notify → keine
        // Churn. Das ist bulletproof: selbst wenn lastSyncedAt ahead ist
        // (Clock-Skew, +1-Reste), werden geänderte Rows immer gepusht.
        // Bandbreite ist klein (persönliche App: < 1000 Rows).
        // Append-only-Tabellen (habit_logs, habit_history) ohnehin immer
        // alle (Server skippt Duplikate via PK).
        val todos = db.todoDao().getAllOnce().map { it.toDTO() }
        val habits = db.habitDao().getAllHabitsForSync().map { it.toDTO() }
        val logs = db.habitDao().getAllLogsForSync().map { it.toDTO() }
        val history = db.habitDao().getAllHistoryForSync().map { it.toDTO() }
        val folders = db.folderDao().getAllForSync().map { it.toDTO() }
        val notes = db.noteDao().getAllForSync().map { it.toDTO() }
        val chatMessages = db.chatMessageDao().getAllForSync().map { it.toDTO() }
        return ChangesBundle(
            todos = todos,
            habits = habits,
            habit_logs = logs,
            habit_history = history,
            folders = folders,
            notes = notes,
            chat_messages = chatMessages
        )
    }

    // --- DTO → lokal (Server gewinnt bei Konflikt) ---

    /** Spielt die Antwort ein und liefert, was tatsächlich geschrieben wurde. */
    private suspend fun applyServerChanges(server: ChangesBundle, sent: ChangesBundle): ChangesBundle {
        // Eine Transaktion für alles: auf Wasm ist jeder DAO-Call ein
        // postMessage-Roundtrip zum Worker — 7 separate Calls sind teuer
        // und feuern die Invalidation-Tracker 7× (Flow-Sturm).
        // Eine Transaktion = ein Roundtrip + EIN Flow-Update.
        // Außerdem kann so zwischen Vergleichen und Schreiben niemand dazwischen.
        return db.withWriteTransaction {
            val bundle = keepNewerLocal(server, sent, collectLocalChanges())
            if (bundle.todos.isNotEmpty()) db.todoDao().upsertAll(bundle.todos.map { it.toEntity() })
            if (bundle.habits.isNotEmpty()) {
                val habitEntities = bundle.habits.map { it.toEntity() }
                db.habitDao().insertOrIgnoreHabits(habitEntities)
                db.habitDao().updateAllHabits(habitEntities)
            }
            if (bundle.habit_logs.isNotEmpty()) db.habitDao().upsertAllLogs(bundle.habit_logs.map { it.toEntity() })
            if (bundle.habit_history.isNotEmpty()) db.habitDao().upsertAllHistory(bundle.habit_history.map { it.toEntity() })
            if (bundle.folders.isNotEmpty()) db.folderDao().upsertAll(bundle.folders.map { it.toEntity() })
            if (bundle.notes.isNotEmpty()) db.noteDao().upsertAll(bundle.notes.map { it.toEntity() })
            if (bundle.chat_messages.isNotEmpty()) db.chatMessageDao().upsertAll(bundle.chat_messages.map { it.toEntity() })
            bundle
        }
    }

    /**
     * Die Antwort kennt nur den Stand beim Absenden. Zeilen, die seitdem lokal
     * geändert wurden, bleiben deshalb stehen; ihr Zeitstempel wird über den des
     * Servers gehoben, damit er sie beim nächsten Sync annimmt.
     */
    private fun keepNewerLocal(server: ChangesBundle, sent: ChangesBundle, local: ChangesBundle) =
        ChangesBundle(
            todos = merge(server.todos, sent.todos, local.todos, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            habits = merge(server.habits, sent.habits, local.habits, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            habit_logs = merge(server.habit_logs, sent.habit_logs, local.habit_logs, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            habit_history = merge(server.habit_history, sent.habit_history, local.habit_history, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            folders = merge(server.folders, sent.folders, local.folders, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            notes = merge(server.notes, sent.notes, local.notes, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            },
            chat_messages = merge(server.chat_messages, sent.chat_messages, local.chat_messages, { it.id }) { mine, theirs ->
                mine.copy(updatedAt = maxOf(mine.updatedAt, theirs.updatedAt + 1))
            }
        )

    private fun <T> merge(
        server: List<T>,
        sent: List<T>,
        local: List<T>,
        id: (T) -> String,
        keep: (mine: T, theirs: T) -> T
    ): List<T> {
        val before = sent.associateBy(id)
        val now = local.associateBy(id)
        return server.map { theirs ->
            val mine = now[id(theirs)]
            if (mine != null && mine != before[id(theirs)]) keep(mine, theirs) else theirs
        }
    }

    // --- Mapper (Instanz-Methoden, userId aus prefs) ---

    private fun Todo.toDTO() = TodoDTO(
        id, title, notes, dueAt, recurrence, completedAt, createdAt, updatedAt, deletedAt,
        logToHistory, notificationStyle
    )

    private fun TodoDTO.toEntity() = Todo(
        id, title, notes, dueAt, recurrence, completedAt, createdAt, updatedAt, deletedAt,
        logToHistory, notificationStyle, userId = userId
    )

    private fun Habit.toDTO() = HabitDTO(
        id, title, notes, cadenceType.name, interval, resetWeekday, resetAnchorDay,
        resetAnchorMonth, goalCount, startDate, logToHistory, lastLoggedPeriodStart,
        type.name, currentRating, position, createdAt, updatedAt, deletedAt
    )

    private fun HabitDTO.toEntity() = Habit(
        id, title, notes, CadenceType.valueOf(cadenceType), interval, resetWeekday,
        resetAnchorDay, resetAnchorMonth, goalCount, startDate, logToHistory,
        lastLoggedPeriodStart, HabitType.valueOf(type), currentRating, position,
        createdAt, updatedAt, deletedAt, userId = userId
    )

    private fun HabitLog.toDTO() = HabitLogDTO(id, habitId, timestamp, note, updatedAt, deletedAt)
    private fun HabitLogDTO.toEntity() =
        HabitLog(id, habitId, timestamp, note, updatedAt, deletedAt, userId = userId)

    private fun HabitHistoryEntry.toDTO() = HabitHistoryEntryDTO(
        id, habitId, title, cadenceLabel, periodStart, count, goal, newRating,
        loggedAt, updatedAt, deletedAt
    )

    private fun HabitHistoryEntryDTO.toEntity() = HabitHistoryEntry(
        id, habitId, title, cadenceLabel, periodStart, count, goal, newRating,
        loggedAt, updatedAt, deletedAt, userId = userId
    )

    private fun Folder.toDTO() = FolderDTO(id, parentId, name, createdAt, updatedAt, deletedAt)
    private fun FolderDTO.toEntity() = Folder(id, parentId, name, createdAt, updatedAt, deletedAt, userId = userId)

    private fun Note.toDTO() = NoteDTO(id, folderId, type.name, title, bodyJson, createdAt, updatedAt, deletedAt, position)
    private fun NoteDTO.toEntity() = Note(
        id, folderId,
        runCatching { NoteType.valueOf(type) }.getOrDefault(NoteType.NOTE),
        title, bodyJson, createdAt, updatedAt, deletedAt, position, userId = userId
    )

    private fun ChatMessage.toDTO() = ChatMessageDTO(
        id, noteId, text, createdAt, updatedAt, deletedAt, position, quotedMessageId
    )
    private fun ChatMessageDTO.toEntity() = ChatMessage(
        id, noteId, text, createdAt, updatedAt, deletedAt, position, quotedMessageId, userId = userId
    )
}
