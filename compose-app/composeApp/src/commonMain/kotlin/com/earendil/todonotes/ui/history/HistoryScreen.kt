package com.earendil.todonotes.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.earendil.todonotes.data.entity.HabitHistoryEntry
import com.earendil.todonotes.data.entity.Todo
import com.earendil.todonotes.data.repo.formatDateGerman
import com.earendil.todonotes.ui.components.SwipeToDeleteRow
import com.earendil.todonotes.ui.components.linkified
import androidx.compose.material.icons.outlined.Refresh
import com.earendil.todonotes.ui.components.ScreenTitle
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

@Composable
fun HistoryScreen(
    completedTodos: List<Todo>,
    habitHistory: List<HabitHistoryEntry>,
    onReopenTodo: (String) -> Unit,
    onDeleteTodo: (String) -> Unit,
    onDeleteHistoryEntry: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // ---- M15b: Breitbild (>= 1200dp) — kompakte Zeilen (~48dp), nach
        // Tag gruppiert (Claude-Vorschlag). Schmal: Karten wie gehabt. ----
        BoxWithConstraints {
        if (maxWidth >= 1200.dp &&
            (completedTodos.isNotEmpty() || habitHistory.isNotEmpty())) {
            WideHistoryList(
                completedTodos = completedTodos,
                habitHistory = habitHistory,
                onReopenTodo = onReopenTodo,
                onDeleteTodo = onDeleteTodo,
                onDeleteHistoryEntry = onDeleteHistoryEntry
            )
        } else {
        // Bug 6: Titel scrollt MIT der Liste (erstes Listenelement statt
        // fixiert) — Avatar oben rechts bleibt fix (TodoNotesApp).
        if (completedTodos.isEmpty() && habitHistory.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Verlauf", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Noch nichts erledigt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().clipToBounds(),
                contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "title") {
                    com.earendil.todonotes.ui.components.ScreenTitle("Verlauf")
                }
                if (habitHistory.isNotEmpty()) {
                item {
                    Text(
                        "Gewohnheiten".uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                    )
                }
                items(habitHistory, key = { it.id }) { entry ->
                    SwipeToDeleteRow(
                        onDelete = { onDeleteHistoryEntry(entry.id) },
                        onClick = {}
                    ) {
                        HistoryCard {
                            if (entry.newRating != null) {
                                // Zufriedenheits-Tracker: "von 3 auf 4"
                                androidx.compose.material3.ListItem(
                                    headlineContent = { Text(entry.title, fontWeight = FontWeight.Medium) },
                                    supportingContent = {
                                        Text("Zufriedenheit: ${formatDateGerman(entry.loggedAt)}")
                                    },
                                    trailingContent = {
                                        val old = entry.count
                                        val new = entry.newRating ?: entry.count
                                        // → als Vektor-Icon (Unicode-Pfeil = Toffu-Risiko auf Web,
                                        // s. NoteBodyReadOnly-Kommentar)
                                        val changeColor = when {
                                            new > old -> MaterialTheme.colorScheme.primary
                                            new < old -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "$old",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = changeColor
                                            )
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowForward,
                                                contentDescription = "zu",
                                                tint = changeColor,
                                                modifier = Modifier.size(16.dp).padding(horizontal = 2.dp)
                                            )
                                            Text(
                                                "$new",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = changeColor
                                            )
                                        }
                                    }
                                )
                            } else {
                                androidx.compose.material3.ListItem(
                                    headlineContent = { Text(entry.title, fontWeight = FontWeight.Medium) },
                                    supportingContent = {
                                        Text("Periode ab ${formatDateGerman(entry.periodStart)}: " +
                                             "${entry.count}/${entry.goal} (${entry.cadenceLabel})")
                                    },
                                    trailingContent = {
                                        Text(
                                            "${entry.count}/${entry.goal}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (entry.count >= entry.goal)
                                                MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (completedTodos.isNotEmpty()) {
                item {
                    Text(
                        "Aufgaben".uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                    )
                }
                items(completedTodos, key = { it.id }) { todo ->
                    SwipeToDeleteRow(
                        onDelete = { onDeleteTodo(todo.id) },
                        onClick = {}
                    ) {
                        HistoryCard {
                            androidx.compose.material3.ListItem(
                                headlineContent = { Text(linkified(todo.title, MaterialTheme.colorScheme.primary), fontWeight = FontWeight.Medium) },
                                supportingContent = {
                                    todo.completedAt?.let {
                                        Text("Erledigt: ${formatDateTime(it)}")
                                    }
                                },
                                trailingContent = {
                                    TextButton(onClick = { onReopenTodo(todo.id) }) { Text("Wieder öffnen") }
                                }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(80.dp)) }
        }  // Ende LazyColumn (schmal)
        }  // Ende isEmpty/else (schmal)
        }  // Ende Breitbild-else
        }  // Ende BoxWithConstraints
    }
}

/** M15b: Breitbild-Verlauf — kompakte ~48dp-Zeilen, nach Tag gruppiert
 *  („Heute", „Gestern", Datum). statt großer Karten. Löschen per Swipe
 *  bleibt, „Wieder öffnen" als Icon-Knopf am Zeilenende. */
@Composable
private fun WideHistoryList(
    completedTodos: List<Todo>,
    habitHistory: List<HabitHistoryEntry>,
    onReopenTodo: (String) -> Unit,
    onDeleteTodo: (String) -> Unit,
    onDeleteHistoryEntry: (String) -> Unit
) {
    val tz = TimeZone.currentSystemDefault()
    val today = remember { Clock.System.now().toLocalDateTime(tz).date }

    fun dayLabel(millis: Long): String {
        val d = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz).date
        return when (d) {
            today -> "Heute"
            today.minus(1, DateTimeUnit.DAY) -> "Gestern"
            else -> "${d.dayOfMonth.toString().padStart(2, '0')}." +
                    "${d.monthNumber.toString().padStart(2, '0')}.${d.year}"
        }
    }

    fun timeText(millis: Long): String {
        val t = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz).time
        return "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
    }

    LazyColumn(
        modifier = androidx.compose.ui.Modifier.fillMaxSize().clipToBounds(),
        contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item(key = "title") { ScreenTitle("Verlauf") }

        if (habitHistory.isNotEmpty()) {
            item(key = "habits-header") { WideSectionLabel("Gewohnheiten") }
            val habitByDay = habitHistory
                .sortedByDescending { it.loggedAt }
                .groupBy { dayLabel(it.loggedAt) }
            habitByDay.forEach { (label, entries) ->
                item(key = "hd_$label") { WideDayHeader(label) }
                items(entries, key = { it.id }) { entry ->
                    // ASCII-Pfeil statt → (Unicode = Toffu-Risiko auf Web)
                    val rating = entry.newRating?.let { "${entry.count} -> $it" }
                    WideHistoryRow(
                        title = entry.title,
                        timeText = timeText(entry.loggedAt),
                        trailing = rating,
                        trailingColor = when {
                            (entry.newRating ?: entry.count) > entry.count -> MaterialTheme.colorScheme.primary
                            (entry.newRating ?: entry.count) < entry.count -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        onDelete = { onDeleteHistoryEntry(entry.id) }
                    )
                }
            }
        }

        if (completedTodos.isNotEmpty()) {
            item(key = "todos-header") { WideSectionLabel("Aufgaben") }
            val todoByDay = completedTodos
                .filter { it.completedAt != null }
                .sortedByDescending { it.completedAt!! }
                .groupBy { dayLabel(it.completedAt!!) }
            todoByDay.forEach { (label, entries) ->
                item(key = "td_$label") { WideDayHeader(label) }
                items(entries, key = { it.id }) { todo ->
                    WideHistoryRow(
                        title = todo.title,
                        timeText = timeText(todo.completedAt!!),
                        trailing = null,
                        trailingColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        onDelete = { onDeleteTodo(todo.id) },
                        onReopen = { onReopenTodo(todo.id) }
                    )
                }
            }
        }

        item(key = "bottom-spacer") { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun WideSectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun WideDayHeader(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
    )
}

/** Eine kompakte ~48dp-Verlaufs-Zeile: Titel + Uhrzeit (+ optional
 *  Zähler-Änderung / Wiederöffnen-Knopf), Hintergrund surface. */
@Composable
private fun WideHistoryRow(
    title: String,
    timeText: String,
    trailing: String?,
    trailingColor: androidx.compose.ui.graphics.Color,
    onDelete: () -> Unit,
    onReopen: (() -> Unit)? = null
) {
    SwipeToDeleteRow(onDelete = onDelete, onClick = {}) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.size(8.dp))
            if (trailing != null) {
                Text(
                    trailing,
                    style = MaterialTheme.typography.titleSmall,
                    color = trailingColor
                )
                Spacer(Modifier.size(8.dp))
            }
            Text(
                timeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (onReopen != null) {
                Spacer(Modifier.size(4.dp))
                IconButton(onClick = onReopen, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Wieder öffnen",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Verlauf-Eintrag als Karte (M14f): 16dp-Radius wie alle Karten, 8dp
 * Abstand über das spacedBy der Liste. Zuvor: nacktes ListItem + Divider.
 */
@Composable
private fun HistoryCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        content()
    }
}

/** "dd.MM.yyyy, HH:mm" — buildString statt SimpleDateFormat (Wasm-kompatibel). */
private fun formatDateTime(millis: Long): String {
    val tz = TimeZone.currentSystemDefault()
    val ldt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz)
    val d = ldt.dayOfMonth.toString().padStart(2, '0')
    val m = ldt.monthNumber.toString().padStart(2, '0')
    val h = ldt.hour.toString().padStart(2, '0')
    val min = ldt.minute.toString().padStart(2, '0')
    return "$d.$m.${ldt.year}, $h:$min"
}
