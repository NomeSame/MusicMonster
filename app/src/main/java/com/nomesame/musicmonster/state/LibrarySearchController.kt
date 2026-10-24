package com.nomesame.musicmonster.state

import androidx.lifecycle.SavedStateHandle
import com.nomesame.musicmonster.Song
import com.nomesame.musicmonster.model.SearchDocument
import com.nomesame.musicmonster.search.SongSearchIndex
import kotlinx.coroutines.*

/** Main-thread owner; bounded, cancellable CPU work runs on the supplied worker dispatcher. */
class LibrarySearchController(
    private val scope: CoroutineScope,
    private val saved: SavedStateHandle,
    private val onChanged: () -> Unit,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    var query: String = (saved.get<Any>("library_query") as? String).orEmpty().take(SongSearchIndex.MAX_QUERY_LENGTH)
        private set
    var searching = false
        private set
    var ids: List<String> = emptyList()
        private set
    val active get() = query.isNotBlank()
    private var documents: List<SearchDocument> = emptyList()
    private var index: SongSearchIndex? = null
    private var job: Job? = null
    private var generation = 0L

    fun update(songs: List<Song>) {
        val changed = documents.size != songs.size || songs.indices.any { i ->
            val old = documents[i]; val new = songs[i]
            old.id != new.id || old.title != new.title || old.fileName != new.fileName
        }
        if (!changed) return // Duration-only updates neither reindex nor cancel active searches.
        documents = songs.map { SearchDocument(it.id, it.title, it.fileName) }
        index = null
        if (active) launchSearch(debounce = false)
    }

    fun setQuery(value: String) {
        val bounded = value.take(SongSearchIndex.MAX_QUERY_LENGTH)
        if (query == bounded) return
        query = bounded
        saved["library_query"] = query
        launchSearch(debounce = true)
    }

    private fun launchSearch(debounce: Boolean) {
        job?.cancel()
        val request = ++generation
        ids = emptyList()
        searching = active
        onChanged()
        if (!active) return
        val snapshot = documents
        val text = query
        val cached = index
        job = scope.launch {
            if (debounce) delay(120)
            val (built, result) = withContext(worker) {
                val context = currentCoroutineContext()
                val check = { context.ensureActive() }
                val built = cached ?: SongSearchIndex(snapshot, check)
                built to built.search(text, check)
            }
            if (generation == request) {
                index = built
                ids = result
                searching = false
                onChanged()
            }
        }
    }
}
