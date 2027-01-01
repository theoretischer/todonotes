package com.earendil.todonotes.ui

import com.earendil.todonotes.data.entity.Folder
import com.earendil.todonotes.data.entity.Note
import com.earendil.todonotes.data.repo.FolderRepository
import com.earendil.todonotes.data.repo.NoteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Ein Breadcrumb-Eintrag (Ordner-Id + Name) auf dem Pfad vom Wurzel- zum
 * aktuellen Ordner. Wurzel wird durch [ROOT_CRUMB] repräsentiert.
 */
data class Crumb(val folderId: String?, val name: String)

/** Aktueller Stand der Notizen-Ansicht: wo bin ich + was liegt dort. */
data class NotesBrowserState(
    val currentFolderId: String?,
    val breadcrumbs: List<Crumb>,
    val folders: List<Folder>,
    val notes: List<Note>
) {
    companion object {
        val EMPTY = NotesBrowserState(null, listOf(Crumb(null, "Home")), emptyList(), emptyList())
    }
}

/**
 * Plain-Kotlin-ViewModel für den Notizen-Tab (M7d — commonMain).
 *
 * Optimistic Reorder (M7d-rev): Auf Wasm ist jeder DB-Swap ein asynchroner
 * Round-Trip zum Web Worker (getById×2 + getInFolder + setPosition×N). Bei
 * 5 Swaps = dutzende Round-Trips = 3-5s Verzögerung, und der reaktive Flow
 * liefert zwischendurch alte Listen → die Row springt zurück.
 *
 * Lösung: browserState ist ein MutableStateFlow, der von der DB gespeist
 * wird. reorderNotes/reorderFolders mutieren ihn SOFORT (optimistic), der
 * DB-Batch passiert erst am Ende des Drags (commitReorder) in einem Aufruf.
 * Während des Drags wird die DB-Flow ignoriert (isReordering-Flag).
 */
class NotesViewModel(
    private val folderRepo: FolderRepository,
    private val noteRepo: NoteRepository,
    scope: CoroutineScope
) {
    private val vmScope = CoroutineScope(scope.coroutineContext + SupervisorJob())

    // aktuell geöffneter Ordner (null = Wurzel) + Pfad dorthin.
    private val currentFolderId = MutableStateFlow<String?>(null)
    private val breadcrumbs = MutableStateFlow<List<Crumb>>(listOf(Crumb(null, "Home")))

    // Alles auf einmal im Speicher und erst hier nach Ordner gefiltert: so ist
    // beim Ordnerwechsel sofort der richtige Inhalt da, statt kurz der alte.
    private val hidden = Hidden()
    private val allFolders = hidden.filter(folderRepo.observeAll(), { it.id }, { it.updatedAt })
    private val allNotes = hidden.filter(noteRepo.observeAll(), { it.id }, { it.updatedAt })

    // DB-backed Flow → speist _state. Während isReordering=true wird die
    // DB-Flow ignoriert (optimistic Updates haben Vorrang).
    private val _browserState = MutableStateFlow(NotesBrowserState.EMPTY)
    val browserState: StateFlow<NotesBrowserState> = _browserState.asStateFlow()

    // True während eines Drag-Reorders → DB-Flow-Updates ignorieren.
    private var isReorderingNotes = false
    private var isReorderingFolders = false

    // Letzte DB-Aktualisierung zwischenspeichern während Reorder ignoriert wird.
    // Wenn isReordering=false wird, wird dieser State angewendet (damit die
    // DB-Realität nach dem Batch ins State übernommen wird).
    private var pendingDbFolders: List<Folder>? = null
    private var pendingDbNotes: List<Note>? = null

    init {
        vmScope.launch {
            combine(
                currentFolderId, breadcrumbs, allFolders, allNotes
            ) { id, crumbs, folders, notes ->
                NotesBrowserState(
                    id, crumbs,
                    folders.filter { it.parentId == id },
                    notes.filter { it.folderId == id }
                )
            }.collect { state ->
                // Während Reorder: DB-Update zwischenspeichern, nicht anwenden.
                if (isReorderingFolders) pendingDbFolders = state.folders
                if (isReorderingNotes) pendingDbNotes = state.notes
                _browserState.value = _browserState.value.copy(
                    currentFolderId = state.currentFolderId,
                    breadcrumbs = state.breadcrumbs,
                    folders = if (isReorderingFolders) _browserState.value.folders else state.folders,
                    notes = if (isReorderingNotes) _browserState.value.notes else state.notes
                )
            }
        }
    }

    // ---- Navigation ----

    fun openFolder(folder: Folder) {
        // Reorder-Flags zurücksetzen, damit der neue Ordner sofort geladen wird
        // (sonst wuerde die DB-Flow fuer den neuen Ordner ignoriert werden).
        isReorderingFolders = false
        isReorderingNotes = false
        pendingDbFolders = null
        pendingDbNotes = null
        currentFolderId.value = folder.id
        breadcrumbs.value = breadcrumbs.value + Crumb(folder.id, folder.name)
    }

    fun navigateToCrumb(crumb: Crumb) {
        val idx = breadcrumbs.value.indexOfFirst { it.folderId == crumb.folderId }
        if (idx < 0) return
        isReorderingFolders = false
        isReorderingNotes = false
        pendingDbFolders = null
        pendingDbNotes = null
        currentFolderId.value = crumb.folderId
        breadcrumbs.value = breadcrumbs.value.take(idx + 1)
    }

    fun goUp(): Boolean {
        if (breadcrumbs.value.size <= 1) return false
        val newCrumbs = breadcrumbs.value.dropLast(1)
        isReorderingFolders = false
        isReorderingNotes = false
        breadcrumbs.value = newCrumbs
        currentFolderId.value = newCrumbs.last().folderId
        return true
    }

    // ---- Erstellen / Löschen / Verschieben ----

    fun createFolder(name: String) {
        vmScope.launch { folderRepo.createFolder(name, currentFolderId.value) }
    }

    fun renameFolder(id: String, newName: String) {
        vmScope.launch { folderRepo.renameFolder(id, newName) }
    }

    fun deleteFolder(id: String) {
        _browserState.value.folders.firstOrNull { it.id == id }?.let { hidden.hide(it.id, it.updatedAt) }
        vmScope.launch { folderRepo.deleteFolder(id) }
    }

    fun createNote(onCreated: (String) -> Unit) {
        vmScope.launch {
            val note = noteRepo.createNote(folderId = currentFolderId.value)
            onCreated(note.id)
        }
    }

    fun createChatNote(onCreated: (String) -> Unit) {
        vmScope.launch {
            val note = noteRepo.createChatNote(folderId = currentFolderId.value)
            onCreated(note.id)
        }
    }

    fun updateNote(id: String, title: String, bodyJson: String) {
        vmScope.launch { noteRepo.updateNote(id, title, bodyJson) }
    }

    /** Optimistic: Notiz-Titel/Body sofort in browserState.notes updaten
     *  (ohne auf DB-Flow zu warten). Wird vom Editor beim flush aufgerufen. */
    fun updateNoteOptimistic(id: String, title: String, bodyJson: String) {
        _browserState.value = _browserState.value.copy(
            notes = _browserState.value.notes.map { n ->
                if (n.id == id) n.copy(title = title, bodyJson = bodyJson) else n
            }
        )
    }

    fun moveNote(id: String, newFolderId: String?) {
        // DB-Flow ignorieren bis der Move fertig ist — sonst feuert die
        // Flow mit der alten Liste (Notiz noch drin) und ueberschreibt
        // das optimistic Remove → Notiz blinkt wieder auf.
        isReorderingNotes = true
        // Optimistic: Notiz sofort aus aktueller Liste entfernen.
        _browserState.value = _browserState.value.copy(
            notes = _browserState.value.notes.filterNot { it.id == id }
        )
        val folderId = currentFolderId.value
        vmScope.launch {
            noteRepo.moveNote(id, newFolderId)
            // DB-Write fertig → Flow wieder zulassen + explicit neu laden.
            showNotes(folderId, noteRepo.getNotesInFolder(folderId))
            isReorderingNotes = false
            pendingDbNotes = null
        }
    }

    fun moveFolder(id: String, newParentId: String?) {
        vmScope.launch { folderRepo.moveFolder(id, newParentId) }
    }

    // ---- Optimistic Reorder ----

    /** Notiz-Swap: sofort im lokalen State (optimistic), DB erst am Ende. */
    fun reorderNotes(idA: String, idB: String) {
        val notes = _browserState.value.notes
        val ia = notes.indexOfFirst { it.id == idA }
        val ib = notes.indexOfFirst { it.id == idB }
        if (ia < 0 || ib < 0) return
        val swapped = notes.toMutableList()
        val tmp = swapped[ia]
        swapped[ia] = swapped[ib]
        swapped[ib] = tmp
        _browserState.value = _browserState.value.copy(notes = swapped)
    }

    /** Ordner-Swap: sofort im lokalen State (optimistic), DB erst am Ende. */
    fun reorderFolders(idA: String, idB: String) {
        val folders = _browserState.value.folders
        val ia = folders.indexOfFirst { it.id == idA }
        val ib = folders.indexOfFirst { it.id == idB }
        if (ia < 0 || ib < 0) return
        val swapped = folders.toMutableList()
        val tmp = swapped[ia]
        swapped[ia] = swapped[ib]
        swapped[ib] = tmp
        _browserState.value = _browserState.value.copy(folders = swapped)
    }

    /** Drag beginnt → DB-Flow für Notizen ignorieren. */
    fun beginNoteReorder() { isReorderingNotes = true }

    /** Drag beendet → finale Reihenfolge als Batch in DB schreiben,
     *  dann DB-Flow wieder zulassen. WICHTIG: isReordering bleibt true
     *  bis der Batch fertig ist, sonst liefert die DB-Flow zwischendurch
     *  die alte Reihenfolge und ueberschreibt das optimistic Update. */
    fun commitNoteReorder() {
        val finalIds = _browserState.value.notes.map { it.id }
        val folderId = currentFolderId.value
        vmScope.launch {
            noteRepo.applyOrder(finalIds)
            // Explicit neu aus DB laden (die reaktive Flow feuert evtl.
            // nicht zuverlaessig nach dem Batch auf Wasm).
            showNotes(folderId, noteRepo.getNotesInFolder(folderId))
            isReorderingNotes = false
            pendingDbNotes = null
        }
    }

    fun beginFolderReorder() { isReorderingFolders = true }

    fun commitFolderReorder() {
        val finalIds = _browserState.value.folders.map { it.id }
        val parentId = currentFolderId.value
        vmScope.launch {
            folderRepo.applyOrder(finalIds)
            val freshFolders = folderRepo.getFoldersIn(parentId)
            if (currentFolderId.value == parentId) {
                _browserState.value = _browserState.value.copy(folders = freshFolders)
            }
            isReorderingFolders = false
            pendingDbFolders = null
        }
    }

    /** Nur, wenn der Ordner inzwischen nicht gewechselt wurde. */
    private fun showNotes(folderId: String?, notes: List<Note>) {
        if (currentFolderId.value != folderId) return
        _browserState.value = _browserState.value.copy(notes = notes)
    }

    suspend fun getAllFoldersForMove() = folderRepo.getAllFolders()

    fun deleteNote(id: String) {
        _browserState.value.notes.firstOrNull { it.id == id }?.let { hidden.hide(it.id, it.updatedAt) }
        vmScope.launch { noteRepo.deleteNote(id) }
    }

    suspend fun getNote(id: String): Note? = noteRepo.getById(id)
}
