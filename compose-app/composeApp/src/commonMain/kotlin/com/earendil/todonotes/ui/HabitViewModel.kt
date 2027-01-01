package com.earendil.todonotes.ui

import com.earendil.todonotes.data.entity.CadenceType
import com.earendil.todonotes.data.entity.Habit
import com.earendil.todonotes.data.entity.HabitHistoryEntry
import com.earendil.todonotes.data.entity.HabitLog
import com.earendil.todonotes.data.entity.HabitType
import com.earendil.todonotes.data.repo.HabitEngine
import com.earendil.todonotes.data.repo.HabitProgress
import com.earendil.todonotes.data.repo.HabitRepository
import com.earendil.todonotes.data.repo.nowMs
import com.earendil.todonotes.data.repo.randomUuidString
import com.earendil.todonotes.ui.habits.HabitFormData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Habit + aktueller Fortschritt in der Periode, die "jetzt" enthält. */
data class HabitWithProgress(
    val habit: Habit,
    val progress: HabitProgress
)

/**
 * Plain-Kotlin-ViewModel für Habits (M7c — commonMain).
 *
 * Performance-Architektur (M7c-rev2 — Optimistic UI):
 *
 * Auf Wasm ist jede DB-Operation ein asynchroner Round-Trip zum Web Worker
 * (postMessage). Ein +1 besteht aus: INSERT (1 RT) + Room-Invalidation +
 * re-query COUNT (1 RT) = ~1s. Auf Android wäre SQLite synchron → sofort.
 *
 * Lösung: **Optimistic UI**. Die DB-backed Flow ([dbFlow]) liefert die
 * "source of truth" und speist [_state]. Aktionen wie +1 aktualisieren
 * [_state] SOFORT (gleicher Frame) — die DB schreibt asynchron nach, und
 * wenn der dbFlow die echte Zahl liefert, überschreibt er die optimistic.
 * Sollte die optimistic mit der echten übereinstimmen, merkt der Nutzer
 * nichts von der Verzögerung.
 *
 * Periodenwechsel (checkAndLogPeriodChange) wird beim App-Start geprüft
 * (DB-Schreibzugriff, nicht im Flow).
 */
class HabitViewModel(
    private val repo: HabitRepository,
    scope: CoroutineScope
) {
    private val vmScope = CoroutineScope(scope.coroutineContext + SupervisorJob())

    // DB-backed Flow: reaktive Habit-Liste + pro Habit ein reaktiver COUNT-Flow.
    // Feuert nur bei echten Tabellen-Änderungen (habits / habit_logs).
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dbFlow = repo.observeHabits().flatMapLatest { habits ->
        if (habits.isEmpty()) {
            kotlinx.coroutines.flow.flowOf(emptyList())
        } else {
            combine(
                habits.map { habit ->
                    repo.observeCurrentCount(habit).map { count ->
                        HabitWithProgress(
                            habit,
                            HabitProgress(count, habit.goalCount, 0L)
                        )
                    }
                }
            ) { it.toList() }
        }
    }

    // Optimistic UI-State: wird von dbFlow gespeist, aber Aktionen mutieren
    // ihn sofort (optimistic). Der dbFlow korrigiert später mit der echten Zahl.
    private val _habitsWithProgress = MutableStateFlow<List<HabitWithProgress>>(emptyList())
    val habitsWithProgress: StateFlow<List<HabitWithProgress>> = _habitsWithProgress.asStateFlow()

    private val hiddenHistory = Hidden()

    val habitHistory: StateFlow<List<HabitHistoryEntry>> =
        hiddenHistory.filter(repo.observeHabitHistory(), { it.id }, { it.updatedAt })
            .stateIn(vmScope, SharingStarted.Eagerly, emptyList())

    /** Reaktive Log-Liste eines Habits — für die Perioden-Grafik im Detail-Screen. */
    fun observeLogs(habitId: String): Flow<List<HabitLog>> =
        repo.observeLogs(habitId).stateIn(vmScope, SharingStarted.Eagerly, emptyList())

    /** Anzahl einer abgeschlossenen Periode korrigieren (vergessene Eintragung). */
    fun setPeriodCount(habitId: String, periodStart: Long, periodEndExclusive: Long, newCount: Int) {
        vmScope.launch { repo.setPeriodCount(habitId, periodStart, periodEndExclusive, newCount) }
    }

    init {
        // dbFlow → _state (source of truth, überschreibt optimistic Updates).
        // Während Reorder: DB-Update zwischenspeichern, nicht anwenden.
        vmScope.launch {
            dbFlow.collect { list ->
                if (isReorderingHabits) pendingDbHabits = list
                else _habitsWithProgress.value = list
            }
        }
    }

    /** Periodenwechsel für alle Habits prüfen (beim App-Start / Tab-Öffnen).
     *  Legt ggf. Verlaufseinträge an. NICHT im Flow — macht DB-Schreibzugriffe. */
    fun checkPeriodsOnStart() {
        vmScope.launch {
            val now = nowMs()
            repo.getAllActiveHabits().forEach { habit ->
                repo.checkAndLogPeriodChange(habit, now)
            }
        }
    }

    fun createHabit(form: HabitFormData) {
        vmScope.launch {
            val now = nowMs()
            val tz = TimeZone.currentSystemDefault()
            val startDateLdt = Instant.fromEpochMilliseconds(form.startDate).toLocalDateTime(tz)

            val resetWeekday = if (form.cadenceType == CadenceType.WEEK)
                (startDateLdt.dayOfWeek.ordinal + 2) % 7 + 1 else null
            val resetAnchorDay = if (form.cadenceType == CadenceType.MONTH ||
                form.cadenceType == CadenceType.YEAR)
                startDateLdt.dayOfMonth else null
            val resetAnchorMonth = if (form.cadenceType == CadenceType.YEAR)
                startDateLdt.monthNumber else null

            val habit = Habit(
                id = randomUuidString(),
                title = form.title,
                notes = form.notes,
                cadenceType = form.cadenceType,
                interval = form.interval,
                resetWeekday = resetWeekday,
                resetAnchorDay = resetAnchorDay,
                resetAnchorMonth = resetAnchorMonth,
                goalCount = form.goalCount,
                startDate = form.startDate,
                logToHistory = form.logToHistory,
                type = form.type,
                currentRating = if (form.type == HabitType.SATISFACTION) form.rating else null,
                createdAt = now,
                updatedAt = now
            )
            repo.createHabit(habit)
        }
    }

    fun updateHabit(id: String, form: HabitFormData) {
        vmScope.launch {
            val existing = repo.getById(id) ?: return@launch
            val tz = TimeZone.currentSystemDefault()
            val startDateLdt = Instant.fromEpochMilliseconds(form.startDate).toLocalDateTime(tz)

            val resetWeekday = if (form.cadenceType == CadenceType.WEEK)
                (startDateLdt.dayOfWeek.ordinal + 2) % 7 + 1 else null
            val resetAnchorDay = if (form.cadenceType == CadenceType.MONTH ||
                form.cadenceType == CadenceType.YEAR)
                startDateLdt.dayOfMonth else null
            val resetAnchorMonth = if (form.cadenceType == CadenceType.YEAR)
                startDateLdt.monthNumber else null

            repo.updateHabit(
                existing.copy(
                    title = form.title,
                    notes = form.notes,
                    cadenceType = form.cadenceType,
                    interval = form.interval,
                    resetWeekday = resetWeekday,
                    resetAnchorDay = resetAnchorDay,
                    resetAnchorMonth = resetAnchorMonth,
                    goalCount = form.goalCount,
                    startDate = form.startDate,
                    logToHistory = form.logToHistory,
                    type = form.type,
                    currentRating = if (form.type == HabitType.SATISFACTION)
                        (form.rating.coerceIn(0, 10)) else null
                )
            )
        }
    }

    /** +1: Optimistic — Count sofort in UI erhöhen, DB schreibt asynchron nach. */
    fun logHabit(id: String) {
        _habitsWithProgress.update { list ->
            list.map { hwp ->
                if (hwp.habit.id == id) {
                    val p = hwp.progress
                    hwp.copy(progress = p.copy(count = p.count + 1))
                } else hwp
            }
        }
        vmScope.launch { repo.logHabit(id) }
    }

    /** -1 (Undo): Optimistic — Count sofort verringern (min 0). */
    fun undoLog(id: String) {
        _habitsWithProgress.update { list ->
            list.map { hwp ->
                if (hwp.habit.id == id) {
                    val p = hwp.progress
                    hwp.copy(progress = p.copy(count = (p.count - 1).coerceAtLeast(0)))
                } else hwp
            }
        }
        vmScope.launch { repo.undoLatestLog(id) }
    }

    /** Periode abschließen: Optimistic — Count auf 0 setzen. */
    fun finishCurrentPeriod(id: String) {
        _habitsWithProgress.update { list ->
            list.map { hwp ->
                if (hwp.habit.id == id) {
                    hwp.copy(progress = hwp.progress.copy(count = 0))
                } else hwp
            }
        }
        vmScope.launch { repo.forceFinishCurrentPeriod(id) }
    }

    fun deleteHabit(id: String) {
        // Optimistic: sofort aus Liste entfernen.
        _habitsWithProgress.update { list -> list.filter { it.habit.id != id } }
        vmScope.launch { repo.deleteHabit(id) }
    }

    fun deleteHistoryEntry(id: String) {
        habitHistory.value.firstOrNull { it.id == id }?.let { hiddenHistory.hide(it.id, it.updatedAt) }
        vmScope.launch { repo.deleteHistoryEntry(id) }
    }

    // ---- Satisfaction: Rating +/− ----

    /** Rating um [delta] aendern (+1 oder -1). Optimistic: sofort im State. */
    fun changeRating(id: String, delta: Int) {
        _habitsWithProgress.update { list ->
            list.map { hwp ->
                if (hwp.habit.id == id) {
                    val old = hwp.habit.currentRating ?: 0
                    val new = (old + delta).coerceIn(0, 10)
                    hwp.copy(habit = hwp.habit.copy(currentRating = new))
                } else hwp
            }
        }
        vmScope.launch { repo.changeRating(id, delta) }
    }

    // ---- Drag-Drop Reorder ----

    // True während eines Drag-Reorders → DB-Flow-Updates ignorieren.
    private var isReorderingHabits = false
    private var pendingDbHabits: List<HabitWithProgress>? = null

    /** Drag beginnt → DB-Flow ignorieren. */
    fun beginHabitReorder() { isReorderingHabits = true }

    /** Drag beendet → Reihenfolge als Batch in DB schreiben. */
    fun commitHabitReorder() {
        val ordered = _habitsWithProgress.value.map { it.habit.id }
        vmScope.launch {
            repo.commitHabitOrder(ordered)
            // DB-Write fertig → Flow wieder zulassen + pending anwenden.
            val pending = pendingDbHabits
            isReorderingHabits = false
            pendingDbHabits = null
            if (pending != null) _habitsWithProgress.value = pending
        }
    }

    /** Zwei Habits sofort tauschen (Reihenfolge im State). */
    fun reorderHabits(idA: String, idB: String) {
        val list = _habitsWithProgress.value.toMutableList()
        val ia = list.indexOfFirst { it.habit.id == idA }
        val ib = list.indexOfFirst { it.habit.id == idB }
        if (ia < 0 || ib < 0) return
        val tmp = list[ia]
        list[ia] = list[ib]
        list[ib] = tmp
        _habitsWithProgress.value = list
    }
}
