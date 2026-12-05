package com.avoenix.app.ui

import android.app.Application
import android.content.IntentSender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.avoenix.app.core.Core
import com.avoenix.app.core.CoreEvent
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.storage.MediaItem
import com.avoenix.app.storage.MediaKind
import com.avoenix.app.storage.MediaRepository
import com.avoenix.app.storage.OpResult
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LibFilter(val label: String) { ALL("All"), SCREENSHOTS("Screenshots"), RECORDINGS("Recordings") }
enum class LibSort(val label: String) { DATE("Date"), SIZE("Size"), TYPE("Type"), NAME("Name") }

data class LibraryState(
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<MediaItem> = emptyList(),
    val query: String = "",
    val filter: LibFilter = LibFilter.ALL,
    val sort: LibSort = LibSort.DATE,
    val ascending: Boolean = false,
    val grid: Boolean = true,
    val selected: Set<String> = emptySet(),
    val busy: String? = null,
    val message: String? = null,
    val consent: IntentSender? = null,
    val freeBytes: Long = 0,
    val totalBytes: Long = 0,
    val readGranted: Boolean = true
) {
    val visible: List<MediaItem>
        get() {
            val q = query.trim()
            val f = items.filter {
                (filter == LibFilter.ALL || (filter == LibFilter.SCREENSHOTS) == (it.kind == MediaKind.SCREENSHOT)) &&
                    (q.isEmpty() || it.name.contains(q, true))
            }
            val sorted = when (sort) {
                LibSort.DATE -> f.sortedBy { it.dateMs }
                LibSort.SIZE -> f.sortedBy { it.sizeBytes }
                LibSort.TYPE -> f.sortedWith(compareBy<MediaItem> { it.kind }.thenBy { it.dateMs })
                LibSort.NAME -> f.sortedBy { it.name.lowercase() }
            }
            return if (ascending) sorted else sorted.reversed()
        }
    val usedBytes get() = items.sumOf { it.sizeBytes }
    val selectionMode get() = selected.isNotEmpty()
}

private sealed interface Pending {
    class Delete(val items: List<MediaItem>) : Pending
    class Rename(val item: MediaItem, val name: String) : Pending
}

@OptIn(FlowPreview::class)
class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = MediaRepository(app)
    private val _state = MutableStateFlow(
        LibraryState(
            sort = runCatching { LibSort.valueOf(Core.store.librarySort) }.getOrDefault(LibSort.DATE),
            ascending = Core.store.libraryAscending, grid = Core.store.libraryGrid
        )
    )
    val state: StateFlow<LibraryState> = _state.asStateFlow()
    private var pending: Pending? = null

    init {
        viewModelScope.launch { repo.cleanupIncomplete(); repo.migrateLegacyPrivateFiles(); refresh() }
        // Pick up changes made by other apps, file managers or Avoenix itself.
        viewModelScope.launch { repo.changes().debounce(400).collect { refresh() } }
        viewModelScope.launch { Core.events.collect { if (it is CoreEvent.LibraryChanged) refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            runCatching { repo.list() }
                .onSuccess { list ->
                    val (free, total) = repo.deviceStorage()
                    // Drop selections for files that no longer exist (moved or deleted elsewhere).
                    val keys = list.map { it.uri.toString() }.toSet()
                    _state.update { it.copy(loading = false, error = null, items = list, freeBytes = free, totalBytes = total,
                        readGranted = Permissions.mediaRead(ctx), selected = it.selected.filter { s -> s in keys }.toSet()) }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Could not read the library") } }
        }
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun setFilter(f: LibFilter) = _state.update { it.copy(filter = f) }
    fun setSort(s: LibSort) { Core.store.librarySort = s.name; _state.update { it.copy(sort = s) } }
    fun toggleAscending() { val v = !_state.value.ascending; Core.store.libraryAscending = v; _state.update { it.copy(ascending = v) } }
    fun toggleGrid() { val v = !_state.value.grid; Core.store.libraryGrid = v; _state.update { it.copy(grid = v) } }
    fun toggleSelect(item: MediaItem) = _state.update {
        val k = item.uri.toString()
        it.copy(selected = if (k in it.selected) it.selected - k else it.selected + k)
    }
    fun selectAllVisible() = _state.update { it.copy(selected = it.visible.map { m -> m.uri.toString() }.toSet()) }
    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }
    fun messageShown() = _state.update { it.copy(message = null) }
    fun selectedItems(): List<MediaItem> = _state.value.let { s -> s.items.filter { it.uri.toString() in s.selected } }
    fun find(uri: String): MediaItem? = _state.value.items.firstOrNull { it.uri.toString() == uri }

    fun delete(items: List<MediaItem>) {
        if (items.isEmpty()) return
        run(Pending.Delete(items), "Deleting ${items.size} file(s)")
    }

    fun rename(item: MediaItem, name: String) = run(Pending.Rename(item, name), "Renaming")

    private fun run(p: Pending, label: String) {
        pending = p
        _state.update { it.copy(busy = label) }
        viewModelScope.launch {
            val r = when (p) {
                is Pending.Delete -> repo.delete(p.items)
                is Pending.Rename -> repo.rename(p.item, p.name)
            }
            when (r) {
                OpResult.Done -> {
                    pending = null
                    val msg = when (p) { is Pending.Delete -> "Deleted ${p.items.size} file(s)"; is Pending.Rename -> "Renamed" }
                    _state.update { it.copy(busy = null, message = msg, selected = emptySet()) }
                    refresh()
                }
                is OpResult.NeedsConsent -> _state.update { it.copy(busy = null, consent = r.sender) }
                is OpResult.Failed -> { pending = null; _state.update { it.copy(busy = null, message = r.message) } }
            }
        }
    }

    /** The system consent dialog (needed for files this install does not own) has been answered. */
    fun consentResult(ok: Boolean) {
        _state.update { it.copy(consent = null) }
        val p = pending
        if (!ok || p == null) { pending = null; _state.update { it.copy(message = "Cancelled. No files were changed.") }; return }
        run(p, "Applying")
    }
}
