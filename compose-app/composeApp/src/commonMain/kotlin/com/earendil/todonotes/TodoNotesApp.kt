package com.earendil.todonotes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    // >= 1200dp: PermanentNavigationDrawer links, Inhalt max 1200dp zentriert
    //
    // BUG (Nutzer-Report „Hintergrund bleibt weiß"): Im Kompakt-Layout füllte
    // der M3-Scaffold die Fensterfläche mit colorScheme.background — aber in
    // den Rail/Drawer-Layouts gibt es KEINEN Scaffold mehr, der Compose-
    // Canvas blieb TRANSPARENT und der weiße HTML-Body schien durch. Die
    // Wurzel füllt den Hintergrund jetzt selbst (alle Layouts).
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val compact = maxWidth < 600.dp
        val medium = !compact && maxWidth < 1200.dp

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
                    linkPreviews = container.linkPreviewRepository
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
                    onClick = { showSettings = true },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(end = 16.dp, top = 12.dp)  // M14: mehr Luft zur Statusleiste
                )
            }
            }
        }

        // ---- Die drei Layouts ----
        // Breit: Inhalt horizontal zentriert, max 720dp (Rail) bzw. 1200dp
        // (Drawer) — Riesen-Breitwand nicht aufreissen.
        val centeredContent: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = if (medium) 720.dp else 1200.dp)
                        .fillMaxHeight()
                ) {
                    screens(0.dp, true)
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
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            ) { padding ->
                screens(padding.calculateBottomPadding(), true)
            }
        } else if (medium) {
            // 600–1199dp: Rail links. Share-Session → Rail weg wie die BottomBar.
            Row(Modifier.fillMaxSize()) {
                if (!shareActive) {
                    AppNavigationRail(currentTab = currentTab, onSelect = { currentTab = it })
                }
                Box(Modifier.weight(1f)) { centeredContent() }
            }
        } else {
            // >= 1200dp: PermanentDrawer. Share-Session → Drawer weg.
            if (shareActive) {
                centeredContent()
            } else {
                PermanentNavigationDrawer(
                    drawerContent = {
                        // M3-Konvention: Drawer-Inhalt MUSS eine feste Breite
                        // haben (PermanentDrawerSheet + width). Ohne sie misst
                        // der Drawer seine Breite am Inhalt — die Items füllen
                        // dann die GESAMTE Fensterbreite und dem Content bleibt
                        // nichts (Nutzer-Report: nur weißer Screen + Reiter).
                        PermanentDrawerSheet(modifier = Modifier.width(240.dp)) {
                            AppDrawerContent(
                                currentTab = currentTab,
                                avatarBytes = avatarBytes,
                                displayName = profile?.displayName ?: profile?.username,
                                onSelect = { currentTab = it },
                                onProfileClick = { showSettings = true }
                            )
                        }
                    }
                ) {
                    screens(0.dp, false)
                }
            }
        }
    }

    // System-Back: Overlays schließen statt App zu beenden (Android-Back-Taste).
    // Zuletzt registrierter Handler gewinnt — Overlays liegen über dem Scaffold.
    BackHandler(enabled = editorState == null && trackerDetailId == null && showSettings) {
        showSettings = false
    }

    // Settings als Fullscreen-Overlay
    if (showSettings) {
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

    // Editor/Chat als Fullscreen-Overlay über dem Scaffold
    editorState?.let { target ->
        if (target.isChat) {
            ChatScreen(
                noteId = target.id,
                initialTitle = target.initialTitle,
                vm = chatVm,
                onBack = { editorState = null },
                syncState = syncState,
                linkPreviews = container.linkPreviewRepository
            )
        } else {
            NoteEditorScreen(
                noteId = target.id,
                isNew = target.isNew,
                initialTitle = target.initialTitle,
                initialBody = target.initialBody,
                vm = editorVm,
                onBack = { editorState = null },
                syncState = syncState
            )
        }
    }

    // Zufriedenheits-Tracker-Detail als Fullscreen-Overlay.
    // Habit live aus dem State → optimistic Rating-Updates rendern sofort.
    trackerDetailId?.let { id ->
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
                onBack = { trackerDetailId = null }
            )
        }
    }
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

/** M15a: NavigationRail für 600–1199dp (Tablets/Handy quer).
 *  Gleiche 4 Tabs wie die BottomBar, gleiche Icons — nur vertikal links. */
@Composable
private fun AppNavigationRail(
    currentTab: Tab,
    onSelect: (Tab) -> Unit
) {
    NavigationRail {
        Tab.entries.forEach { tab ->
            NavigationRailItem(
                selected = currentTab == tab,
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        if (currentTab == tab) tab.selected else tab.unselected,
                        contentDescription = tab.label
                    )
                },
                label = { Text(tab.label) }
            )
        }
    }
}

/** M15a: PermanentDrawer-Inhalt für >= 1200dp (Desktop/große Tablets).
 *  Desktop-üblich: App-Titel über den Einträgen, unten das Profil
 *  (Avatar + Name → Einstellungen) — ersetzt den schwebenden Avatar oben
 *  rechts, der im Breitbild die Quick-Add-Bar überlappte. */
@Composable
private fun AppDrawerContent(
    currentTab: Tab,
    avatarBytes: ByteArray?,
    displayName: String?,
    onSelect: (Tab) -> Unit,
    onProfileClick: () -> Unit
) {
    Column(Modifier.fillMaxHeight().padding(vertical = 16.dp)) {
        Text(
            "TodoNotes",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 20.dp)
        )
        Tab.entries.forEach { tab ->
            NavigationDrawerItem(
                label = { Text(tab.label) },
                selected = currentTab == tab,
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        if (currentTab == tab) tab.selected else tab.unselected,
                        contentDescription = tab.label
                    )
                }
            )
        }
        Spacer(Modifier.weight(1f))
        // Profil unten im Drawer: Avatar + Name, Tap öffnet Einstellungen.
        Surface(
            onClick = onProfileClick,
            shape = CircleShape,
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarImage(
                    bitmap = rememberImageBitmap(avatarBytes),
                    displayName = displayName,
                    sizeDp = 36
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        displayName ?: "Einstellungen",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Einstellungen",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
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

private enum class Tab(val label: String, val selected: ImageVector, val unselected: ImageVector) {
    Todos("Aufgaben", Icons.Filled.CheckCircle, Icons.Outlined.CheckCircle),
    Habits("Gewohnheiten", Icons.Filled.Repeat, Icons.Outlined.Repeat),
    Notes("Notizen", Icons.Filled.Edit, Icons.Outlined.Edit),
    History("Verlauf", Icons.Filled.History, Icons.Outlined.History)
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
