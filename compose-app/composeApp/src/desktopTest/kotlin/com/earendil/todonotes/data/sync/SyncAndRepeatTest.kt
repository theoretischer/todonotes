package com.earendil.todonotes.data.sync

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.earendil.todonotes.data.TodoNotesDatabase
import com.earendil.todonotes.data.repo.NoteRepository
import com.earendil.todonotes.data.repo.TodoRepository
import com.earendil.todonotes.data.repo.followUp
import com.earendil.todonotes.data.repo.followUpId
import com.earendil.todonotes.notification.NoopAlarmScheduler
import com.russhwolf.settings.PreferencesSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncAndRepeatTest {

    private val db = Room.inMemoryDatabaseBuilder<TodoNotesDatabase>()
        .setDriver(BundledSQLiteDriver()).build()
    private val node = Preferences.userRoot().node("todonotes-test-${System.nanoTime()}")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    @AfterTest
    fun cleanUp() {
        node.removeNode()
        db.close()
    }

    /** Server, der genau das Geschickte zurückgibt. [meanwhile] läuft, während die Anfrage unterwegs ist. */
    private fun syncManager(meanwhile: suspend () -> Unit): SyncManager {
        val client = HttpClient(MockEngine { request ->
            val sent = json.decodeFromString(SyncRequest.serializer(), request.body.toByteArray().decodeToString())
            meanwhile()
            val response = SyncResponse(newSyncedAt = System.currentTimeMillis(), serverChanges = sent.changes)
            respond(
                json.encodeToString(SyncResponse.serializer(), response),
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }) { install(ContentNegotiation) { json(json) } }
        val prefs = SyncPrefs(PreferencesSettings(node)).apply {
            serverUrl = "https://example.invalid"
            token = "test"
        }
        return SyncManager(db, prefs, client)
    }

    @Test
    fun text_typed_while_syncing_survives() = runBlocking {
        val notes = NoteRepository(db)
        val note = notes.createNote(title = "Notiz", bodyJson = "alt")
        var typed = false
        val sync = syncManager {
            if (!typed) {
                typed = true
                notes.updateNote(note.id, "Notiz", "alt und neu")
            }
        }

        assertTrue(sync.sync())

        assertEquals("alt und neu", notes.getById(note.id)?.bodyJson)
    }

    @Test
    fun deletion_while_syncing_survives() = runBlocking {
        val notes = NoteRepository(db)
        val note = notes.createNote(title = "Notiz")
        val sync = syncManager { notes.deleteNote(note.id) }

        assertTrue(sync.sync())

        assertTrue(notes.getById(note.id)?.deletedAt != null)
    }

    @Test
    fun completing_twice_creates_one_follow_up() = runBlocking {
        val todos = TodoRepository(db, NoopAlarmScheduler())
        val todo = todos.createTodo("Reality Check", dueAt = System.currentTimeMillis(), recurrence = "FREQ=HOURLY;INTERVAL=2")

        todos.completeTodo(todo.id)
        todos.completeTodo(todo.id)
        // Wieder öffnen und erneut abhaken bringt auch keine zweite.
        todos.reopenTodo(todo.id)
        todos.completeTodo(todo.id)

        assertEquals(listOf(followUpId(todo.id)), todos.observeOpenTodos().first().map { it.id })
    }

    private fun at(day: Int, hour: Int): Long = LocalDate(2026, 6, day).atTime(LocalTime(hour, 0))
        .toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    @Test
    fun limit_counts_down_including_missed_days() {
        // 15.06.2026 ist ein Montag.
        val monday = followUp("FREQ=DAILY;COUNT=10", at(15, 10), at(15, 11))!!
        assertEquals(at(16, 10), monday.dueAt)
        assertEquals("FREQ=DAILY;COUNT=9", monday.rule)

        // Dienstag vergessen, Mittwoch abgehakt: zwei Termine verbraucht.
        val wednesday = followUp(monday.rule, monday.dueAt, at(17, 11))!!
        assertEquals(at(18, 10), wednesday.dueAt)
        assertEquals("FREQ=DAILY;COUNT=7", wednesday.rule)
    }

    @Test
    fun limit_ends() {
        assertNull(followUp("FREQ=DAILY;COUNT=1", at(15, 10), at(15, 11)))
        assertNull(followUp("FREQ=DAILY;COUNT=3", at(15, 10), at(20, 11)))
    }

    @Test
    fun follow_up_ids_stay_short() {
        assertEquals("abc~1", followUpId("abc"))
        assertEquals("abc~10", followUpId("abc~9"))
    }
}
