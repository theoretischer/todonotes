@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.earendil.todonotes.ui.notes

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.*
import com.earendil.todonotes.ui.theme.filledTextFieldColors
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.earendil.todonotes.data.entity.Folder
import com.earendil.todonotes.data.entity.Note
import com.earendil.todonotes.data.entity.NoteType
import com.earendil.todonotes.ui.BackHandler
import com.earendil.todonotes.data.richtext.NoteTextBody
import com.earendil.todonotes.ui.Crumb
import com.earendil.todonotes.ui.NotesViewModel
import com.earendil.todonotes.ui.components.ScreenTitle
import com.earendil.todonotes.ui.components.SwipeOrReorderRow
import androidx.compose.runtime.collectAsState

/**
 * Special-Key im [folderBounds]-Registry für die Wurzel-Breadcrumb.
 */
internal const val ROOT_DROP_KEY = "__root__"

/**
 * Notizen-Tab: Ordner- & Notiz-Übersicht.
 *
 * Aufbau:
 *  - Breadcrumb-Pfad oben (Wurzel › Ordner › …) — tapbar zum Navigieren.
 *  - Liste: erst Ordner, dann Notizen des aktuellen Ordners.
 *  - FAB `+`: „Neue Notiz" / „Neuer Ordner" / „Neuer Chat".
 *  - Tippen Ordner → rein. Tippen Notiz → Editor/Chat.
 *  - Long-press + hoch/runter: Reorder. Notiz auf Ordner ziehen: Verschieben.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    notesVm: NotesViewModel,
    onOpenNote: (noteId: String, isNew: Boolean, type: NoteType) -> Unit,
    onOpenChat: (noteId: String, isNew: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** „Teilen mit der App" (M16): Pick-Modus — Ordner-Klicks navigieren
     *  normal, Notiz/Chat-Klick hängen den geteilten Text ans Ende
     *  (Chat: als neue Nachricht) und rufen [onPicked] — die Notiz wird
     *  NICHT geöffnet. Null = normaler Modus. */
    pickModeText: String? = null,
    onPicked: (noteId: String) -> Unit = {},
    onPickCancelled: () -> Unit = {}
) {
    val state by notesVm.browserState.collectAsState()

    // System-Back: einen Ordner hoch statt App beenden (nur wenn wir NICHT
    // in der Wurzel sind). Registriert VOR den Overlays in TodoNotesApp —
    // die Editor/Settings-Handler liegen darüber und gewinnen entsprechend.
    BackHandler(enabled = state.currentFolderId != null) {
        notesVm.goUp()
    }

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Folder?>(null) }
    var moveFolderTarget by remember { mutableStateOf<Folder?>(null) }
    var showNewMenu by remember { mutableStateOf(false) }

    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    val folderBounds = remember { mutableStateMapOf<String, Rect>() }  // für Breadcrumb-Drop (unbenutzt, Drag deaktiviert)

    Box(modifier = modifier.fillMaxSize()) {
        if (state.folders.isEmpty() && state.notes.isEmpty()) {
            ScreenTitle("Notizen", modifier = Modifier.align(Alignment.TopStart))
            EmptyNotesHint()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().clipToBounds(),
                contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Bug 6: Titel scrollt MIT der Liste (erstes Listenelement
                // statt fixiert) — Avatar oben rechts bleibt fix (TodoNotesApp).
                item(key = "title") { ScreenTitle("Notizen") }
                // M14e: Breadcrumb-Pfad — die kleine
                // blaue CAPS-Zeile sitzt damit exakt dort, wo bei Aufgaben der
                // erste Sektions-Header („HEUTE“) sitzt: 96dp unten, gleiche
                // Typo/Paddings → erste Karte/Notiz überall auf gleicher Höhe.
                // Die Box drum herum liefert die ROOT-Drop-Hitbox (Notiz auf
                // HOME ziehen = in die Wurzel verschieben).
                // M16 Share-Pick-Modus: Banner statt des normalen Titels —
                // der Nutzer soll eine NOTIZ/CHAT auswählen, an die der
                // geteilte Text angehängt wird.
                if (pickModeText != null) {
                    item(key = "share-banner") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Geteilten Text anhängen",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        if (pickModeText.length > 60) pickModeText.take(57) + "…" else pickModeText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                        maxLines = 1
                                    )
                                }
                                TextButton(onClick = onPickCancelled) { Text("Abbrechen") }
                            }
                        }
                    }
                }
                item(key = "breadcrumb") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                folderBounds[ROOT_DROP_KEY] = coords.boundsInRoot()
                            }
                    ) {
                        NotesBreadcrumb(
                            crumbs = state.breadcrumbs,
                            onCrumb = notesVm::navigateToCrumb
                        )
                    }
                }
                items(state.folders, key = { it.id }) { folder ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { rowHeights[folder.id] = it.height }
                            .onGloballyPositioned { folderBounds[folder.id] = it.boundsInRoot() }
                    ) {
                        SwipeOrReorderRow(
                            onDelete = { notesVm.deleteFolder(folder.id) },
                            onClick = { notesVm.openFolder(folder) },
                            reorderEnabled = true,
                            itemId = folder.id,
                            repositories = state.folders.map { it.id },
                            heightPx = rowHeights[folder.id] ?: 0,
                            onSwap = { a, b -> notesVm.reorderFolders(a, b) },
                            onReorderBegin = { notesVm.beginFolderReorder() },
                            onReorderEnd = { notesVm.commitFolderReorder() }
                        ) {
                            FolderRow(
                                folder = folder,
                                onRename = { renameTarget = folder },
                                onMove = { moveFolderTarget = folder }
                            )
                        }
                    }
                }
                if (state.folders.isNotEmpty() && state.notes.isNotEmpty()) {
                    item { Spacer(Modifier.height(4.dp)) }
                }
                items(state.notes, key = { it.id }) { note ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { rowHeights[note.id] = it.height }
                    ) {
                        SwipeOrReorderRow(
                            onDelete = { if (pickModeText == null) notesVm.deleteNote(note.id) },
                            onClick = {
                                if (pickModeText != null) {
                                    // Pick-Modus: NICHT oeffnen — Text anhaengen
                                    // (TodoNotesApp macht das + Endbedingung).
                                    onPicked(note.id)
                                } else onOpenNote(note.id, false, note.type)
                            },
                            reorderEnabled = true,
                            itemId = note.id,
                            repositories = state.notes.map { it.id },
                            heightPx = rowHeights[note.id] ?: 0,
                            onSwap = { a, b -> notesVm.reorderNotes(a, b) },
                            onReorderBegin = { notesVm.beginNoteReorder() },
                            onReorderEnd = { notesVm.commitNoteReorder() },
                            folderBounds = folderBounds,
                            onDropOnFolder = { noteId, folderId ->
                                // ROOT_DROP_KEY (Breadcrumb) bedeutet Root-Ordner = null
                                val targetFolderId = if (folderId == ROOT_DROP_KEY) null else folderId
                                notesVm.moveNote(noteId, targetFolderId)
                            }
                        ) {
                            NoteRow(note = note)
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showNewMenu = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .zIndex(20f)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Neu")
        }
    }

    if (showNewMenu) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            containerColor = MaterialTheme.colorScheme.surface,
            onDismissRequest = { showNewMenu = false },
            sheetState = sheetState
        ) {
            Text(
                "Neu erstellen",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 8.dp)
            )
            NewMenuItem(
                icon = { Icon(Icons.Default.NoteAdd, contentDescription = null) },
                text = "Neue Notiz",
                onClick = {
                    showNewMenu = false
                    notesVm.createNote(onCreated = { id -> onOpenNote(id, true, NoteType.NOTE) })
                }
            )
            NewMenuItem(
                icon = { Icon(Icons.Default.Chat, contentDescription = null) },
                text = "Neuer Chat",
                onClick = {
                    showNewMenu = false
                    notesVm.createChatNote(onCreated = { id -> onOpenChat(id, true) })
                }
            )
            NewMenuItem(
                icon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                text = "Neuer Ordner",
                onClick = {
                    showNewMenu = false
                    showCreateFolderDialog = true
                }
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            onDismiss = { showCreateFolderDialog = false },
            onCreate = { name ->
                notesVm.createFolder(name)
                showCreateFolderDialog = false
            }
        )
    }

    renameTarget?.let { folder ->
        CreateFolderDialog(
            initialName = folder.name,
            title = "Ordner umbenennen",
            confirmLabel = "Speichern",
            onDismiss = { renameTarget = null },
            onCreate = { name ->
                notesVm.renameFolder(folder.id, name)
                renameTarget = null
            }
        )
    }

    // Notizen: ⋮-Menü entfernt (Verschieben geht per Drag auf Ordner/
    // Reorder — das Menü war redundant). Ordner behalten ihr Menü
    // (Umbenennen + Verschieben — Ordner-Drag verschiebt IN Ordner,
    // nicht den Ordner selbst).
    moveFolderTarget?.let { folder ->
        MoveFolderSheet(
            folder = folder,
            currentParentId = folder.parentId,
            onMove = { targetParentId ->
                notesVm.moveFolder(folder.id, targetParentId)
                moveFolderTarget = null
            },
            onDismiss = { moveFolderTarget = null },
            loadFolders = { notesVm.getAllFoldersForMove() }
        )
    }
}

@Composable
private fun NotesBreadcrumb(
    crumbs: List<Crumb>,
    onCrumb: (Crumb) -> Unit,
    modifier: Modifier = Modifier
) {
    // M14e: Pfad als kleine blaue CAPS-Zeile — baugleich mit dem
    // SectionHeader der Aufgaben (gleiche Typo, gleiche Paddings
    // top=8/bottom=4 → erste Karte überall auf gleicher Höhe).
    // HOME und Vorgänger-Ordner sind klickbar (navigieren dorthin),
    // der aktuelle Ordner (letzter Crumb) ist nur Anzeige.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        crumbs.forEachIndexed { idx, crumb ->
            if (idx > 0) {
                Text(
                    "/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(horizontal = 3.dp)
                )
            }
            val isLast = idx == crumbs.lastIndex
            if (isLast && crumbs.size > 1) {
                // Aktueller Ordner: halbfette Anzeige in normaler Farbe
                // (wie der letzte Crumb vorher).
                Text(
                    text = crumb.name.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                // HOME und Vorgänger-Ordner: blau, klickbar. KEIN extra
                // vertikales Padding — sonst sitzt HOME 6dp tiefer als die
                // Sektions-Header der Aufgaben (Nutzer-Report).
                Text(
                    text = crumb.name.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp)) // Bug 8
                        .combinedClickable(onClick = { onCrumb(crumb) })
                )
            }
        }
    }
}

@Composable
private fun NewMenuItem(
    icon: @Composable () -> Unit,
    text: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .combinedClickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FolderRow(
    folder: Folder,
    onRename: () -> Unit,
    onMove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(16.dp))
            Text(
                folder.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // ⋮-Menü
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Optionen")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Umbenennen") },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Verschieben") },
                        onClick = { menuExpanded = false; onMove() }
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteRow(
    note: Note
) {
    val preview = remember(note.bodyJson) { notePreview(note) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (note.type == NoteType.CHAT) Icons.Default.Chat else Icons.Default.TextSnippet,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    note.title.ifBlank { "Ohne Titel" },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (preview.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyNotesHint(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.TextSnippet,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text("Keine Notizen", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Tippe auf „Neu“, um eine Notiz oder einen Ordner zu erstellen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
private fun CreateFolderDialog(
    initialName: String = "",
    title: String = "Neuer Ordner",
    confirmLabel: String = "Erstellen",
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
        title = { Text(title) },
        text = {
            TextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                // Satzanfang groß (Nutzer-Report: Notiz-/Ordner-Namen
                // wurden am Handy klein angeschlagen)
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences
                ),
                colors = filledTextFieldColors(),
                shape = RoundedCornerShape(16.dp)
            )
        }
    )
}

/** Extrahiert reinen Text aus dem ersten Paragraph als Listen-Vorschau. */
private fun notePreview(note: Note): String {
    if (note.type == NoteType.CHAT) return "Chat-Notiz"
    val text = NoteTextBody.migrateFromBlocks(note.bodyJson)
    return text.lineSequence()
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.let { NoteTextBody.stripPrefix(it).trim() }
        ?: ""
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveFolderSheet(
    folder: Folder,
    currentParentId: String?,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
    loadFolders: suspend () -> List<Folder>
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var folders by remember { mutableStateOf<List<Folder>>(emptyList()) }
    LaunchedEffect(Unit) { folders = loadFolders() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            "Ordner verschieben",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 8.dp)
        )
        if (currentParentId != null) {
            MoveTargetRow(
                icon = { Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                name = "Hauptebene",
                onClick = { onMove(null) }
            )
            HorizontalDivider()
        }
        // Eigenen Ordner + Nachfahren herausfiltern (Zyklen-Vermeidung).
        val candidates = folders.filter { it.id != folder.id && it.id != currentParentId }
        if (candidates.isEmpty() && currentParentId == null) {
            Text(
                "Keine Ziel-Ordner vorhanden.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp)
            )
        } else {
            candidates.forEach { target ->
                MoveTargetRow(
                    icon = { Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    name = target.name,
                    onClick = { onMove(target.id) }
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun MoveTargetRow(
    icon: @Composable () -> Unit,
    name: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp)) // Bug 8
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Spacer(Modifier.width(16.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge)
    }
}
