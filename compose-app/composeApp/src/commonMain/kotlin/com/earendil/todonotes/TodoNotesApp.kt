package com.earendil.todonotes

import com.earendil.todonotes.ui.components.AppIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import dev.theoretischer.style.Corners
import dev.theoretischer.style.softClick
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.earendil.todonotes.ui.AuthUiState
import com.earendil.todonotes.ui.AuthViewModel
import com.earendil.todonotes.ui.ChatViewModel
import com.earendil.todonotes.ui.HabitViewModel
import com.earendil.todonotes.ui.NoteEditorViewModel
import com.earendil.todonotes.ui.NotesViewModel
import com.earendil.todonotes.ui.TodoViewModel
import com.earendil.todonotes.ui.auth.AuthGate
import com.earendil.todonotes.ui.BackHandler
import com.earendil.todonotes.ui.chat.ChatScreen
import com.earendil.todonotes.ui.habits.HabitsScreen
import com.earendil.todonotes.ui.habits.TrackerDetailScreen
import com.earendil.todonotes.ui.history.HistoryScreen
import com.earendil.todonotes.ui.notes.NoteEditorScreen
import com.earendil.todonotes.ui.notes.NotesScreen
import com.earendil.todonotes.ui.settings.SettingsScreen
import com.earendil.todonotes.ui.todos.TodosScreen
import com.earendil.todonotes.data.entity.NoteType
import com.earendil.todonotes.ui.components.AvatarImage
import com.earendil.todonotes.ui.components.rememberImageBitmap
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars

/**
 * Haupt-UI der App (M7b — commonMain).
 *
 * Navigation manuell: 4 Tabs via `when(currentTab)` + State-Flags für
 * NoteEditor/Settings/Chat (kommen in M7d).
 *
 * Momentan implementiert: nur der Todos-Tab + Profil-Icon oben rechts
 * (öffnet Settings — kommt M7d, vorerst noop).
 */
@Composable
fun TodoNotesApp(
    container: AppContainer,
    /** M15: Client-lokale Darstellungs-Präferenz (system/light/dark) —
     *  Schalter in den Einstellungen, Auflösung in App.kt (Wurzel). */
    themePref: String = "system",
    onThemePrefChange: (String) -> Unit = {}
) {
    // Auth-Gate: prüft beim Start ob eingeloggt → sonst Login/Setup.
    val authVm = remember { AuthViewModel(container.authManager, container.syncManager, container.syncPrefs, container.appScope) }
    var isAuthenticated by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Web: defaultServerUrl = window.location.origin → automatisch gesetzt.
        // App: defaultServerUrl = "" → NeedsServerUrl.
        if (container.syncPrefs.serverUrl.isBlank() && getPlatform().defaultServerUrl.isNotBlank()) {
            container.syncPrefs.serverUrl = getPlatform().defaultServerUrl
        }
        authVm.checkAuth()
    }

    // Anmeldung vom Server nicht mehr anerkannt → zurück zum Login.
    val authState by authVm.state.collectAsState()
    LaunchedEffect(authState) {
        if (isAuthenticated && authState != AuthUiState.Authenticated) {
            container.sseClient.stop()
            isAuthenticated = false
        }
    }

    if (!isAuthenticated) {
        AuthGate(vm = authVm, onAuthenticated = {
            isAuthenticated = true
            // Auto-Sync + SSE starten (Echtzeit-Sync).
            container.syncManager.startAutoSync(container.appScope)
            container.sseClient.start(container.appScope)
            // Initialer Sync beim App-Start/Login: Änderungen vom anderen
            // Gerät sofort pullen (ON_RESUME feuert vor Callback-Registrierung
            // → würde sonst beim ersten Öffnen verpasst).
            container.appScope.launch { container.syncManager.sync() }
        })
        return
    }

    // Sync beim Wieder-Öffnen der App (Android: ON_RESUME, Web:
    // visibilitychange→visible, Desktop: Window-Focus). So werden
    // Änderungen vom anderen Gerät sofort übernommen, ohne manuell
    // auf „Synchronisieren" drücken zu müssen.
    DisposableEffect(Unit) {
        container.onAppResume = {
            container.appScope.launch { container.syncManager.sync() }
        }
        onDispose { container.onAppResume = null }
    }

    val todoVm = remember { TodoViewModel(container.todoRepository, container.appScope) }
    val openTodos by todoVm.openTodos.collectAsState()
    val completedTodos by todoVm.completedTodos.collectAsState()

    val habitVm = remember { HabitViewModel(container.habitRepository, container.appScope) }
    val habitsWithProgress by habitVm.habitsWithProgress.collectAsState()
    val habitHistory by habitVm.habitHistory.collectAsState()

    // Periodenwechsel beim App-Start prüfen (legt ggf. Verlaufseinträge an).
    LaunchedEffect(Unit) { habitVm.checkPeriodsOnStart() }

    val notesVm = remember { NotesViewModel(container.folderRepository, container.noteRepository, container.appScope) }

    // Editor-Overlay-State (M7d-4 verkabelt Settings/Chat später)
    var editorState by remember { mutableStateOf<EditorTarget?>(null) }
    val editorVm = remember { NoteEditorViewModel(container.noteRepository, container.appScope) }
    val chatVm = remember { ChatViewModel(container.chatMessageRepository, container.noteRepository, container.appScope) }

    // Optimistic UI: wenn der Editor/Chat eine Notiz speichert, die Liste sofort
    // (ohne DB-Roundtrip) updaten — der neue Titel/Body erscheint sofort.
    LaunchedEffect(editorVm, chatVm) {
        editorVm.onNoteUpdated = { id, title, body ->
            notesVm.updateNoteOptimistic(id, title, body)
        }
        chatVm.onNoteUpdated = { id, title ->
            notesVm.updateNoteOptimistic(id, title, notesVm.browserState.value.notes.firstOrNull { it.id == id }?.bodyJson ?: "")
        }
    }

    var currentTab by remember { mutableStateOf(Tab.Todos) }
    var showSettings by remember { mutableStateOf(false) }
    // Tab, auf dem Settings geöffnet wurde — Overlays „parken“ pro Tab:
    // Beim Wechsel verschwinden sie, bei Rückkehr sind sie wieder da
    // (Nutzer-Wunsch).
    var settingsTab by remember { mutableStateOf<Tab?>(null) }
    // M15c: Tastaturkuerzel N — Zaehler, der die Schnellerfassung des
    // Aufgaben-Tabs fokussiert (QuickAddBar konsumiert und resettet).
    var quickAddFocusSignal by remember { mutableStateOf(0) }
    // M15b: Drawer im Breitbild per Knopf auf Rail minimieren.
    var drawerCollapsed by remember { mutableStateOf(false) }
    // M15b: Breite der Notizliste im Seiten-Layout (per Maus ziehbar).
    var notesPaneWidth by remember { mutableStateOf(300.dp) }

    // ---- „Teilen mit der App" (M16) ----
    // sharedText (Container, von Android-MainActivity gesetzt) → einmalig
    // in den Share-Flow übernehmen. [shareActive] überlebt das Prefill-
    // Consuming: Der Notebook-Knopf bleibt sichtbar, bis die Share-Situation
    // beendet ist (Aufgabe erstellt / an Notiz angehängt / abgebrochen) —
    // NICHT nur solange der Prefill noch nicht im Feld gelandet ist
    // (1. Versuch: Knopf verschwand sofort, Nutzer-Report).
    // [shareText] = der Session-Text (für Notiz-Anhängen), [sharePrefill] =
    // ein One-Shot (wird beim Landen im Quick-Add konsumiert — NICHT die
    // Session beenden, sonst ist der Pick-Modus leer! 2. Versuch-Fix:
    // Konsumenten setzten frueher den SESSION-Text null → Pick-Modus ohne
    // Text, Notiz-Klick oeffnete statt anzufuegen).
    var shareText by remember { mutableStateOf<String?>(null) }
    var sharePrefill by remember { mutableStateOf<String?>(null) }
    var shareActive by remember { mutableStateOf(false) }
    var sharePickActive by remember { mutableStateOf(false) }
    LaunchedEffect(container.sharedText) {
        val t = container.sharedText
        if (t != null && !t.isBlank()) {
            shareText = t
            sharePrefill = t
            shareActive = true
            currentTab = Tab.Todos  // Prefill landet im Quick-Add
        }
    }
    /** Endbedingung des Share-Flows: Session-States weg, finaler Sync
     *  (falls noch nicht geschehen — Auto-Sync greift sonst) und App
     *  minimieren → zurück zur absendenden App (moveTaskToBack). */
    fun finishShare() {
        shareText = null
        sharePrefill = null
        shareActive = false
        sharePickActive = false
        container.sharedText = null
        container.appScope.launch {
            container.syncManager.sync()
            // WIRKLICH schließen (finish) — nicht nur in den Hintergrund
            // (moveTaskToBack ließ die Activity am Leben → App mehrfach
            // im Recents + Share-Session überlebte, Nutzer-Report M16).
            closeShareActivity()
        }
    }
    // Zufriedenheits-Tracker-Detail (Grafik-Overlay)
    var trackerDetailId by remember { mutableStateOf<String?>(null) }

    // Profil-Daten für Avatar oben rechts.
    val profile by authVm.profile.collectAsState()
    val avatarBytes by authVm.avatarBytes.collectAsState()
    // Sync-Indikator für Editor/Chat (Save-Icon + Sekunden-Anzeige).
    val syncState by container.syncManager.syncState.collectAsState()

    // ---- M15a: Breitbild-Breakpoints (nach Breite, nicht Plattform) ----
    // < 600dp: BottomBar (Handy, unverändert)
    // 600–1199dp: NavigationRail links, Inhalt max 720dp zentriert
    // >= 1200dp: EIGENE animierte Sidebar links (240<->80dp), Inhalt max 1200dp zentriert
    //
    // BUG (Nutzer-Report „Hintergrund bleibt weiß"): Im Kompakt-Layout füllte
    // der M3-Scaffold die Fensterfläche mit colorScheme.background — aber in
    // den Rail/Drawer-Layouts gibt es KEINEN Scaffold mehr, der Compose-
    // Canvas blieb TRANSPARENT und der weiße HTML-Body schien durch. Die
    // Wurzel füllt den Hintergrund jetzt selbst (alle Layouts).
    // M15c: Desktop-Tastaturkuerzel (Nutzer-Wunsch):
    //   N = neue Aufgabe (Fokus in die Schnellerfassung), Enter speichert
    //   (im QuickAddBar selbst), 1-4 = Bereich wechseln, Esc = Overlay
    //   schliessen. BUBBLE-Phase: fokussierte Textfelder konsumieren
    //   Buchstabeneingaben, daher erreicht uns ein „n"/„1-4" nur, wenn
    //   gerade NICHT getippt wird. Der Root ist focusable (bekommt den
    //   anfaenglichen Fokus, sonst gaebe es auf Desktop/Web GAR KEINE
    //   Tastaturereignisse, solange nichts angeklickt wurde).
    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // Sichtbares Overlay auf DIESEM Tab (geparkte zaehlen nicht)
                val overlayVisible =
                    (showSettings && currentTab == settingsTab) ||
                    (currentTab == Tab.Notes && editorState != null) ||
                    (currentTab == Tab.Habits && trackerDetailId != null)
                when (event.key) {
                    Key.N -> {
                        if (!shareActive && !overlayVisible) {
                            currentTab = Tab.Todos
                            quickAddFocusSignal++
                        }
                        true
                    }
                    // Tab-Reihenfolge = Enum-Reihenfolge = Sidebar/BottomBar
                    Key.One, Key.NumPad1 -> {
                        if (!shareActive) currentTab = Tab.Todos; true
                    }
                    Key.Two, Key.NumPad2 -> {
                        if (!shareActive) currentTab = Tab.Habits; true
                    }
                    Key.Three, Key.NumPad3 -> {
                        if (!shareActive) currentTab = Tab.Notes; true
                    }
                    Key.Four, Key.NumPad4 -> {
                        if (!shareActive) currentTab = Tab.History; true
                    }
                    Key.Escape -> when {
                        showSettings && currentTab == settingsTab -> {
                            showSettings = false; true
                        }
                        currentTab == Tab.Notes && editorState != null -> {
                            editorState = null; true
                        }
                        currentTab == Tab.Habits && trackerDetailId != null -> {
                            trackerDetailId = null; true
                        }
                        else -> false
                    }
                    else -> false
                }
            }
    ) {
        val compact = maxWidth < 600.dp
        val medium = !compact && maxWidth < 1200.dp
        // M15b: Overlays im Breitbild ohne aufgesetzten Top-Bar-Kasten
        // (Farbe = Seitenhintergrund) und mit gedeckelter Inhaltsspalte.
        val wide = !compact

        // Screen-Inhalt + Avatar — von allen drei Layouts genutzt (captured
        // VMs/States). [bottomPadding] = Platz unten: compact = BottomBar-Höhe
        // aus dem Scaffold, breit = 0 (Nav ist SEITLICH, kein Content drunter).
        // [showAvatar]: schwebender Einstellungs-Avatar oben rechts — im
        // Breitbild AUS (er überlappte dort die Quick-Add-Bar oben; das
        // Profil sitzt stattdessen unten im Drawer).
        val screens: @Composable (Dp, Boolean) -> Unit = { bottomPadding, showAvatar ->
            // Todos-Tab: KEIN bottom-Padding — die Quick-Add-Box positioniert
            // sich selbst mit max(ime, BottomBar-Höhe) (s. TodosScreen): so
            // fährt sie beim Tastatur-Öffnen/-Schließen WEICH mit, ohne
            // Sprung (die Liste bekommt ihr bottom-clearance via contentPadding).
            // Andere Tabs: wie gehabt Content endet über der BottomBar.
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = if (currentTab == Tab.Todos) 0.dp else bottomPadding)
            ) {
            when (currentTab) {
                Tab.Todos -> TodosScreen(
                    todos = openTodos,
                    // M16: Erstellen während einer Share-Session (Prefill im
                    // Feld) → danach direkt die Endbedingung (Sync + zurück
                    // zur absendenden App).
                    onCreateTodo = { form ->
                        todoVm.createTodo(form)
                        if (shareActive) finishShare()
                    },
                    onEditTodo = todoVm::updateTodo,
                    onCompleteTodo = todoVm::completeTodo,
                    onDeleteTodo = todoVm::deleteTodo,
                    modifier = Modifier.fillMaxSize(),
                    // NavBar-Höhe (px) für die Quick-Add-Position (max mit
                    // ime). Breit: 0 — Nav ist seitlich, keine BottomBar.
                    bottomBarPadding = with(LocalDensity.current) { bottomPadding.toPx().toInt() },
                    // M16 Share: Prefill (einmalig) + Notebook-Knopf,
                    // solange die Session läuft (shareActive).
                    sharedPrefill = sharePrefill,
                    onSharedPrefillConsumed = { sharePrefill = null },
                    sendToNotesVisible = shareActive,
                    onSendToNotes = {
                        sharePickActive = true
                        currentTab = Tab.Notes
                    },
                    // F7: Link-Vorschauen in den Aufgaben-Zeilen.
                    linkPreviews = container.linkPreviewRepository,
                    // M15c: N-Kuerzel → Schnellerfassung fokussieren.
                    quickAddFocus = quickAddFocusSignal,
                    onQuickAddFocusConsumed = { quickAddFocusSignal = 0 }
                )
                Tab.Habits -> HabitsScreen(
                    habits = habitsWithProgress,
                    onCreateHabit = habitVm::createHabit,
                    onEditHabit = habitVm::updateHabit,
                    onLogHabit = habitVm::logHabit,
                    onDeleteHabit = habitVm::deleteHabit,
                    onFinishPeriod = habitVm::finishCurrentPeriod,
                    onRatingChange = habitVm::changeRating,
                    onOpenTracker = { trackerDetailId = it },
                    onSwapHabits = habitVm::reorderHabits,
                    onBeginHabitReorder = habitVm::beginHabitReorder,
                    onCommitHabitReorder = habitVm::commitHabitReorder,
                    modifier = Modifier.fillMaxSize()
                )
                Tab.Notes -> NotesScreen(
                    notesVm = notesVm,
                    pickModeText = if (sharePickActive) shareText else null,
                    onPicked = { noteId ->
                        // Geteilten Text ans Ende der Notiz/Chat hängen —
                        // NOTIZ WIRD NICHT GEÖFFNET (Nutzer-Regel M16).
                        val text = shareText
                        if (text != null) {
                            container.appScope.launch {
                                val note = container.noteRepository.getById(noteId)
                                if (note != null) {
                                    if (note.type == NoteType.CHAT) {
                                        container.chatMessageRepository.sendMessage(noteId, text)
                                    } else {
                                        container.noteRepository.appendSharedText(noteId, text)
                                    }
                                    finishShare()
                                } else {
                                    // Notiz gelöscht in der Zwischenzeit → Abbruch.
                                    shareText = null
                                    sharePrefill = null
                                    shareActive = false
                                    sharePickActive = false
                                    container.sharedText = null
                                }
                            }
                        }
                    },
                    onPickCancelled = { finishShare() },
                    onOpenNote = { id, isNew, type ->
                        // Optimistic: initial-Daten aus der Liste uebergeben,
                        // damit der Editor sofort rendert (kein DB-Roundtrip).
                        val note = notesVm.browserState.value.notes.firstOrNull { it.id == id }
                        val initialTitle = if (!isNew) note?.title else null
                        val initialBody = if (!isNew) note?.bodyJson else null
                        editorState = EditorTarget(id, isNew, isChat = type == com.earendil.todonotes.data.entity.NoteType.CHAT, initialTitle = initialTitle, initialBody = initialBody)
                    },
                    onOpenChat = { id, isNew ->
                        val note = notesVm.browserState.value.notes.firstOrNull { it.id == id }
                        val initialTitle = if (!isNew) note?.title else null
                        val initialBody = if (!isNew) note?.bodyJson else null
                        editorState = EditorTarget(id, isNew, isChat = true, initialTitle = initialTitle, initialBody = initialBody)
                    },
                    modifier = Modifier.fillMaxSize()
                )
                Tab.History -> HistoryScreen(
                    completedTodos = completedTodos,
                    habitHistory = habitHistory,
                    onReopenTodo = todoVm::reopenTodo,
                    onDeleteTodo = todoVm::deleteTodo,
                    onDeleteHistoryEntry = habitVm::deleteHistoryEntry,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Avatar oben rechts → öffnet Settings
            // (Breitbild: Profil im Drawer statt schwebend — überlappte dort
            // die oben liegende Quick-Add-Bar, Nutzer-Report)
            if (showAvatar) {
                AvatarTopRight(
                    avatarBytes = avatarBytes,
                    displayName = profile?.displayName ?: profile?.username,
                    onClick = { showSettings = true; settingsTab = currentTab },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(end = 16.dp, top = 12.dp)  // M14: mehr Luft zur Statusleiste
                )
            }
            }
        }

        // ---- M15b: Overlays als Lambda ----
        // Breitbild: INLINE im Content-Bereich neben dem Navigator
        // (Desktop-Konvention — Navigator bleibt sichtbar/klickbar).
        // Kompakt: Fullscreen über allem (Handy-Konvention).
        // Overlays „parken“ pro Tab (Nutzer-Wunsch): Editor/Chat nur auf
        // Notizen sichtbar, Tracker nur auf Gewohnheiten, Settings nur auf
        // dem Tab, von dem aus sie geöffnet wurden — Tab-Wechsel blendet
        // sie aus, Rückkehr blendet sie (mit Inhalt) wieder ein.
        val overlays: @Composable () -> Unit = {
            if (showSettings && currentTab == settingsTab) {
                SettingsScreen(
                    vm = authVm,
                    onBack = { showSettings = false },
                    themePref = themePref,
                    onThemePrefChange = onThemePrefChange,
                    onLogout = {
                        showSettings = false
                        container.sseClient.stop()
                        authVm.logout()
                        isAuthenticated = false
                    },
                    onWipeComplete = {
                        // Nach Wipe: lokale DB leeren + ausloggen.
                        showSettings = false
                        container.sseClient.stop()
                        container.appScope.launch { container.clearAllLocalData() }
                        authVm.logout()
                        isAuthenticated = false
                    },
                    onClearLinkCache = {
                        container.appScope.launch { container.linkPreviewRepository.clearCache() }
                    }
                )
            }

            // Editor/Chat-Overlay — nur auf dem Notizen-Tab sichtbar.
            if (currentTab == Tab.Notes) editorState?.let { target ->
                if (target.isChat) {
                    ChatScreen(
                        noteId = target.id,
                        initialTitle = target.initialTitle,
                        vm = chatVm,
                        onBack = { editorState = null },
                        syncState = syncState,
                        linkPreviews = container.linkPreviewRepository,
                        wideLayout = wide
                    )
                } else {
                    NoteEditorScreen(
                        noteId = target.id,
                        isNew = target.isNew,
                        initialTitle = target.initialTitle,
                        initialBody = target.initialBody,
                        vm = editorVm,
                        onBack = { editorState = null },
                        syncState = syncState,
                        wideLayout = wide
                    )
                }
            }

            // Zufriedenheits-Tracker-Detail — nur auf dem Gewohnheiten-Tab.
            // Habit live aus dem State → optimistic rating-Updates rendern sofort.
            if (currentTab == Tab.Habits) trackerDetailId?.let { id ->
                val habit = habitsWithProgress.firstOrNull { it.habit.id == id }?.habit
                // Reaktive Log-Liste für die Perioden-Grafik (HABIT-Typ).
                val logs by remember(id) { habitVm.observeLogs(id) }.collectAsState(initial = emptyList())
                if (habit != null) {
                    TrackerDetailScreen(
                        habit = habit,
                        history = habitHistory.filter { it.habitId == id },
                        logs = logs,
                        onRatingChange = habitVm::changeRating,
                        onLogHabit = habitVm::logHabit,
                        onSetPeriodCount = habitVm::setPeriodCount,
                        onEditHabit = habitVm::updateHabit,
                        onBack = { trackerDetailId = null },
                        wideLayout = wide
                    )
                }
            }
        }

        // ---- Die drei Layouts ----
        // Breit: Inhalt horizontal zentriert, max 720dp (Rail) bzw. 1200dp
        // (Drawer) — Riesen-Breitwand nicht aufreissen. [showAvatar]: im
        // Drawer-Modus AUS (Profil sitzt im Drawer), im Rail-Modus AN.
        val centeredContent: @Composable (Boolean) -> Unit = { showAvatar ->
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = if (medium) 720.dp else 1200.dp)
                        .fillMaxHeight()
                ) {
                    // M15b-Rest: Notiz-Editor/Chat im Drawer-Layout NEBEN
                    // der Liste (300dp) statt darüber — Notizen wechseln ohne
                    // Zurück-Pfeil (Claude-Plan, Nutzer-Wunsch).
                    if (!medium && currentTab == Tab.Notes && editorState != null) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.width(notesPaneWidth).fillMaxHeight()) {
                                screens(0.dp, false)
                            }
                            // Ziehbarer Trenner Liste/Editor (Nutzer-Wunsch):
                            // 16dp Grifffläche, 2dp Linie, Hand-Cursor,
                            // Breite klemmt zwischen 240 und 560dp.
                            Box(
                                Modifier
                                    .width(16.dp)
                                    .fillMaxHeight()
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .pointerInput(Unit) {
                                        var grabOffset = 8.dp
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                grabOffset = offset.x.toDp()
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                // Fix (Nutzer-Report „Balken rennt
                                                // schneller als die Maus“): Drag-
                                                // Deltas NICHT akkumulieren (sie
                                                // kommen überhöht an). Stattdessen
                                                // wird der Zeiger STABIL im Koordinaten-
                                                // raum der umgebenden Row gemessen:
                                                // Trenner-Linkskante (= notesPaneWidth)
                                                // + lokale Pointer-x = Maus-x in Row-
                                                // Koordinaten → der Trenner klebt exakt
                                                // an der Maus; doppelte Events sind
                                                // idempotent. [grabOffset] = wo inner-
                                                // halb des Griffs der Zeiger landete
                                                // (kein Snap auf Mitte).
                                                notesPaneWidth = (notesPaneWidth
                                                    + change.position.x.toDp()
                                                    - grabOffset)
                                                    .coerceIn(240.dp, 560.dp)
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier
                                        .width(2.dp)
                                        .fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.outlineVariant)
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) { overlays() }
                        }
                    } else {
                        screens(0.dp, showAvatar)
                        // Overlays NACH den Screens = darüber, aber NUR im
                        // Content-Bereich — der Navigator bleibt links sichtbar.
                        overlays()
                    }
                }
            }
        }

        if (compact) {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    // M16: Während einer Share-Session KEINE Navigation — man
                    // soll die geteilte Aufgabe speichern oder eine Notiz dafür
                    // aussuchen, nicht versehentlich durch die App springen.
                    if (!shareActive) NavigationBar(
                        // Bug 2: windowInsetsPadding auf dem Modifier hob die
                        // GANZE Surface über den System-Nav-Streifen (durchs-
                        // achten). M3-NavigationBar polstert nur ihren CONTENT
                        // (windowInsets-Parameter) — Surface füllt bis zum Rand.
                        windowInsets = NavigationBarDefaults.windowInsets
                    ) {
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        if (currentTab == tab) tab.selected else tab.unselected,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurface
                                )
                            )
                        }
                    }
                }
            ) { padding ->
                screens(padding.calculateBottomPadding(), true)
            }
        } else if (medium) {
            // 600–1199dp: NUN AUCH die neue AppSidebar (Nutzer-Entscheid:
            // keine Differenzierung mehr zur Breitwand — die Leiste lässt
            // sich ja einklappen). Profil unten in der Leiste → KEIN
            // schwebender Avatar mehr. Share-Session → Leiste weg wie die
            // BottomBar (dann Floating-Avatar als Profil-Ersatz).
            if (shareActive) {
                centeredContent(true)
            } else {
                Row(Modifier.fillMaxSize()) {
                    AppSidebar(
                        currentTab = currentTab,
                        avatarBytes = avatarBytes,
                        displayName = profile?.displayName ?: profile?.username,
                        onSelect = { currentTab = it },
                        onProfileClick = { showSettings = true; settingsTab = currentTab },
                        collapsed = drawerCollapsed,
                        onToggleCollapse = { drawerCollapsed = !drawerCollapsed }
                    )
                    Box(Modifier.weight(1f)) { centeredContent(false) }
                }
            }
        } else {
            // >= 1200dp: EIGENE animierte Seitenleiste (M15c-Polish) —
            // statt Komponentenwechsel PermanentDrawer<->Rail eine
            // Selbstbau-Leiste, deren Breite 240dp <-> 80dp animiert.
            // Share-Session → Navigator weg.
            if (shareActive) {
                centeredContent(true)
            } else {
                Row(Modifier.fillMaxSize()) {
                    AppSidebar(
                        currentTab = currentTab,
                        avatarBytes = avatarBytes,
                        displayName = profile?.displayName ?: profile?.username,
                        onSelect = { currentTab = it },
                        onProfileClick = { showSettings = true; settingsTab = currentTab },
                        collapsed = drawerCollapsed,
                        onToggleCollapse = { drawerCollapsed = !drawerCollapsed }
                    )
                    Box(Modifier.weight(1f)) { centeredContent(false) }
                }
            }
        }

        // Kompakt: Overlays VOLLBILD über dem Scaffold (Handy-Konvention).
        if (compact) overlays()
    }

    // System-Back: Overlays schließen statt App zu beenden (Android-Back-Taste).
    // Zuletzt registrierter Handler gewinnt — Overlays liegen über dem Scaffold.
    BackHandler(
        enabled = editorState == null && trackerDetailId == null &&
            showSettings && currentTab == settingsTab
    ) {
        showSettings = false
    }

    // M15b: Settings/Editor/Chat/Tracker-Detail sind in das [overlays]-
    // Lambda gewandert: INLINE neben dem Navigator (breit) bzw. Vollbild
    // (kompakt). Hier bleiben nur die NICHT-visuellen Handler.

    // Gelöschter Tracker → Overlay schließen.
    LaunchedEffect(trackerDetailId, habitsWithProgress) {
        if (trackerDetailId != null &&
            habitsWithProgress.none { it.habit.id == trackerDetailId }
        ) {
            trackerDetailId = null
        }
    }

    // M16: System-Back während einer Share-Session (Prefill im Feld oder
    // Pick-Modus) = Abbrechen → die durchs Teilen geöffnete App WIRKLICH
    // schließen (finish, s. finishShare) — nicht nur in den Hintergrund
    // (Nutzer-Report: App lag sonst mehrfach in den Recents + Notebook-
    // Knopf überlebte). NACH allen anderen BackHandlern registriert →
    // gewinnt, solange die Session läuft.
    BackHandler(enabled = shareActive) {
        finishShare()
    }
}

/** M15c: EIGENE animierte Seitenleiste für >= 1200dp — ersetzt den
 *  PermanentNavigationDrawer/Rail-Komponentenwechsel. Breite animiert
 *  240dp <-> 80dp (250ms), Pille-Selektion mit 12dp Randabstand statt
 *  am Kanten klebend (Nutzer-Report), alle Icons auf einer Linie mit
 *  „TodoNotes“ und dem Profil-Avatar (x = 28dp), MenuOpen-Icon statt
 *  Burger (Nutzer-Report „burger sieht ass aus“). */
@Composable
private fun AppSidebar(
    currentTab: Tab,
    avatarBytes: ByteArray?,
    displayName: String?,
    onSelect: (Tab) -> Unit,
    onProfileClick: () -> Unit,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit
) {
    val width by animateDpAsState(
        targetValue = if (collapsed) 80.dp else 240.dp,
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
        label = "sidebar-width"
    )
    // Fix (Nutzer-Report „Titel/Icon schwarz“): background() setzt KEINE
    // contentColor — Titel + Knöpfe erbten Schwarz (unsichtbar im Dark-
    // Theme). Surface setzt LocalContentColor für alle Kinder.
    Surface(
        modifier = Modifier
            .fillMaxHeight()
            .width(width),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
    Column(Modifier.fillMaxHeight().statusBarsPadding()) {
        // Kopf: FESTE 64dp-Slot-Höhe, EIN durchgängiger Aufbau (Details s.
        // SidebarHead) — eigener Scope, damit das Titel-AnimatedVisibility
        // nicht an die ColumnScope-Erweiterung kollidiert.
        SidebarHead(collapsed = collapsed, onToggleCollapse = onToggleCollapse)
        Tab.entries.forEach { tab ->
            SidebarItem(
                label = tab.label,
                icon = if (currentTab == tab) tab.selected else tab.unselected,
                selected = currentTab == tab,
                collapsed = collapsed,
                onClick = { onSelect(tab) }
            )
        }
        Spacer(Modifier.weight(1f))
        // Profil unten: FESTE 72dp-Slot-Höhe, Pille IMMER gerendert (Details
        // s. SidebarProfile) — eigener Scope wie beim Kopf.
        SidebarProfile(
            collapsed = collapsed,
            avatarBytes = avatarBytes,
            displayName = displayName,
            onProfileClick = onProfileClick
        )
    }
    }
}

/** M15c: Kopf der Seitenleiste — FESTE 64dp-Slot-Höhe, EIN durchgängiger
 *  Aufbau statt Crossfade-Wechsel (Nutzer-Report: beim Zusammenklappen
 *  ploppte der Titel weg und das Icon hüpfte von rechts in die Mitte, während
 *  das alte am rechten Rand mitwanderte). Der Knopf wandert mit der SELBEN
 *  Breiten-Animation kontinuierlich zwischen rechtem Rand (240dp-Leiste)
 *  und Mitte (80dp-Leiste); der Titel blendet symmetrisch zu den Reiter-
 *  Labels aus/ein. Eigene Funktion = eigener Scope (das Titel-Animated-
 *  Visibility kollidiert sonst mit der ColumnScope-Erweiterung). */
@Composable
private fun SidebarHead(
    collapsed: Boolean,
    onToggleCollapse: () -> Unit
) {
    Box(Modifier.fillMaxWidth().height(64.dp)) {
        AnimatedVisibility(
            visible = !collapsed,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 28.dp)
        ) {
            Text(
                "TodoNotes",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
        val headButtonX by animateDpAsState(
            // Aufgeklappt: 8dp vom rechten Rand (240-48-8); zusammenge-
            // klappt: Mitte der 80dp-Leiste ((80-48)/2).
            targetValue = if (collapsed) 16.dp else 184.dp,
            animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
            label = "sidebar-head-button"
        )
        IconButton(
            onClick = onToggleCollapse,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = headButtonX)
        ) {
            Icon(
                AppIcons.PanelLeft,
                contentDescription = if (collapsed) "Navigator aufklappen" else "Navigator minimieren"
            )
        }
    }
}

/** M15c: Profil unten — FESTE 72dp-Slot-Höhe, KEIN hartes Umschalten
 *  breit/schmal (Nutzer-Report: Avatar ploppte in die Mitte, Pille
 *  verschwand sofort). Die Pille wird IMMER gerendert und schrumpft
 *  einfach mit der Breite mit; der Name blendet symmetrisch zu den
 *  Reitern aus — der Avatar bleibt sitzen (56er-Pill, gleiche x=28-
 *  Linie wie die Tab-Icons). Eigene Funktion = eigener Scope (s. Kopf). */
@Composable
private fun SidebarProfile(
    collapsed: Boolean,
    avatarBytes: ByteArray?,
    displayName: String?,
    onProfileClick: () -> Unit
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
            .padding(bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            onClick = onProfileClick,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .height(56.dp)
                .clipToBounds()
        ) {
            // Nutzer-Wunsch: Avatar GROSS (48dp) und mittig in der
            // minimierten Leiste, klein (36dp) auf der x=28-Linie wenn
            // ausgefahren — saubere Schrumpf/Wachs-Animation synchron zur
            // Breite (Start-Padding animiert mit: 16 -> 4, so sitzt der
            // 48er exakt mittig in der 56er-Pille).
            val avatarSize by animateDpAsState(
                targetValue = if (collapsed) 48.dp else 36.dp,
                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
                label = "profile-avatar-size"
            )
            val avatarStart by animateDpAsState(
                targetValue = if (collapsed) 4.dp else 16.dp,
                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
                label = "profile-avatar-start"
            )
            Row(
                // End-Padding nur 4dp (statt 16): Zusammengeklappt bleiben
                // der Pille exakt 56-4-4 = 48dp fuer den Avatar — mit 16
                // waere der Avatar auf 24dp Breite GEQUETSCHT worden
                // (Ellipse + sichtbarer Rest des ausblendenden Namens,
                // Nutzer-Report).
                Modifier.padding(start = avatarStart, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarImage(
                    bitmap = rememberImageBitmap(avatarBytes),
                    displayName = displayName,
                    sizeDp = avatarSize.value.toInt()
                )
                AnimatedVisibility(
                    visible = !collapsed,
                    enter = fadeIn() + expandHorizontally(),
                    exit = fadeOut() + shrinkHorizontally()
                ) {
                    Row {
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                displayName ?: "Einstellungen",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                            Text(
                                "Einstellungen",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Eintrag der Seitenleiste, wie in hermes-assistant: gewählt hellblau mit dunkler Schrift.
 *  Das Label blendet beim Zusammenklappen weich aus. */
@Composable
private fun SidebarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val color = if (selected) colors.onPrimaryContainer else colors.onSurface
    Row(
        Modifier
            .padding(horizontal = 14.dp, vertical = 1.dp)
            .fillMaxWidth()
            .softClick(Corners.row, if (selected) colors.primaryContainer else Color.Transparent, onClick = onClick)
            .height(50.dp)
            // Immer 14dp: so sitzt das Icon auch zusammengeklappt mittig (52dp breit, 24dp Icon).
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = color)
        AnimatedVisibility(
            visible = !collapsed,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally()
        ) {
            Row {
                Spacer(Modifier.width(14.dp))
                Text(
                    label,
                    color = color,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

/** Ziel des Editor-Overlays (Notiz-Editor oder Chat, M7d). */
private data class EditorTarget(
    val id: String,
    val isNew: Boolean,
    val isChat: Boolean,
    val initialTitle: String? = null,
    val initialBody: String? = null
)

private enum class Tab(val label: String) {
    Todos("Aufgaben"),
    Habits("Gewohnheiten"),
    Notes("Notizen"),
    History("Verlauf");

    // Als Getter, damit der Wechsel zwischen alten und neuen Symbolen sofort greift.
    val selected: ImageVector get() = when (this) {
        Todos -> AppIcons.CircleCheck
        Habits -> AppIcons.Repeat
        Notes -> AppIcons.SquarePen
        History -> AppIcons.History
    }
    val unselected: ImageVector get() = when (this) {
        Todos -> AppIcons.CheckCircleOutline
        Habits -> AppIcons.RepeatOutline
        Notes -> AppIcons.EditOutline
        History -> AppIcons.HistoryOutline
    }
}

@Composable
private fun ComingSoon(label: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            "$label — kommt in M7c/d",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Avatar oben rechts: Profilbild oder Initialen. */
@Composable
private fun AvatarTopRight(
    avatarBytes: ByteArray?,
    displayName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bitmap = rememberImageBitmap(avatarBytes)
    Surface(
        onClick = onClick,
        modifier = modifier.size(40.dp),
        shape = CircleShape,
        shadowElevation = 2.dp
    ) {
        AvatarImage(
            bitmap = bitmap,
            displayName = displayName,
            sizeDp = 40
        )
    }
}
