package com.drdisagree.teledrive.presentation.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.drdisagree.teledrive.core.library.LibrarySystems
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext

/** One system folder of the collection on this PC. */
@kotlinx.serialization.Serializable
data class CollectionSystem(val code: String, val name: String, val path: String, val games: Int, val bytes: Long)

sealed interface CollectionState {
    /** No folder chosen: nothing is read. */
    data object NotSet : CollectionState
    data class Counting(val folder: String, val systemsSoFar: Int) : CollectionState
    data class Ready(val folder: String, val systems: List<CollectionSystem>, val at: Long) : CollectionState
    data class Unreadable(val folder: String) : CollectionState
    /** Read fine, but no folder in it is named after a known system. */
    data class NoSystems(val folder: String) : CollectionState
}

@kotlinx.serialization.Serializable
private data class SavedCount(val folder: String, val systems: List<CollectionSystem>, val at: Long)

/**
 * "Pasta da coleção": where the user keeps the whole ROM collection on this PC. Empty until they pick
 * one. Counting only lists folders and reads sizes: it never opens a file, never hashes, runs on one
 * low-priority thread, and only when the folder changes or the user asks, so the uploads keep the disk.
 */
class CollectionScan(private val dataStore: DataStore<Preferences>) {

    private val key = stringPreferencesKey("library_collection_folder")
    private val resultKey = stringPreferencesKey("library_collection_result")
    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "collection-scan").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var job: Job? = null

    val folder: Flow<String?> = dataStore.data.map { it[key]?.takeIf(String::isNotBlank) }.distinctUntilChanged()

    private val _state = MutableStateFlow<CollectionState>(CollectionState.NotSet)
    val state: StateFlow<CollectionState> = _state.asStateFlow()

    init {
        // opening the app only shows the last count: the disk is busy with the uploads
        scope.launch {
            val prefs = dataStore.data.first()
            val path = prefs[key]?.takeIf(String::isNotBlank)
            val saved = prefs[resultKey]?.let { text -> runCatching { json.decodeFromString<SavedCount>(text) }.getOrNull() }
            when {
                path == null -> _state.value = CollectionState.NotSet
                saved != null && saved.folder == path -> _state.value =
                    if (saved.systems.isEmpty()) CollectionState.NoSystems(path)
                    else CollectionState.Ready(path, saved.systems, saved.at)
                // chosen but never counted to the end: count once now
                else -> count(path)
            }
        }
    }

    /** Remembers [path] and counts it; null forgets the folder and its count. */
    fun choose(path: String?) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs.remove(resultKey)
                if (path.isNullOrBlank()) prefs.remove(key) else prefs[key] = path
            }
            count(path?.takeIf(String::isNotBlank))
        }
    }

    fun recount() {
        scope.launch { count(folder.first()) }
    }

    private fun count(path: String?) {
        job?.cancel()
        if (path == null) {
            _state.value = CollectionState.NotSet
            return
        }
        job = scope.launch {
            _state.value = CollectionState.Counting(path, 0)
            val root = File(path)
            val found = try {
                scan(root) { n -> _state.value = CollectionState.Counting(path, n) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (!isActive) return@launch
            // a disk taken out midway leaves a partial count: say it could not be read instead
            val now = System.currentTimeMillis()
            _state.value = when {
                found == null || !root.isDirectory -> CollectionState.Unreadable(path)
                found.isEmpty() -> CollectionState.NoSystems(path)
                else -> CollectionState.Ready(path, found, now)
            }
            if (found != null && root.isDirectory) {
                val saved = json.encodeToString(SavedCount.serializer(), SavedCount(path, found, now))
                dataStore.edit { it[resultKey] = saved }
            }
        }
    }

    companion object {
        /** Not games: metadata and media that collections keep beside the ROMs. */
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        private val NOT_GAMES = setOf("txt", "xml", "nfo", "jpg", "jpeg", "png", "gif", "md", "ini", "cfg", "db", "dat")

        /**
         * Systems are the folders named by an ES-DE code, at the top or inside a "roms" folder. A game
         * is a top-level file with an accepted extension (any extension when the table has none), or a
         * top-level folder (multi-file games). Sizes come from the folder listing only.
         */
        suspend fun scan(root: File, progress: (Int) -> Unit = {}): List<CollectionSystem> {
            val base = root.listFiles()?.firstOrNull { it.isDirectory && it.name.equals("roms", true) } ?: root
            val dirs = base.listFiles()?.filter { it.isDirectory } ?: error("unreadable")
            val out = mutableListOf<CollectionSystem>()
            for (dir in dirs.sortedBy { it.name.lowercase() }) {
                coroutineContext.ensureActive()
                val code = dir.name.lowercase()
                val system = LibrarySystems.byCode[code] ?: continue
                val top = dir.listFiles() ?: continue
                val games = top.count { f ->
                    if (f.name.startsWith(".")) false
                    else if (f.isDirectory) true
                    else {
                        val ext = f.extension.lowercase()
                        ext !in NOT_GAMES && (system.extensions.isEmpty() || ext in system.extensions)
                    }
                }
                if (games == 0) continue
                val ctx = coroutineContext
                out += CollectionSystem(code, system.name, dir.path, games, sizeOf(dir.toPath()) { ctx.isActive })
                progress(out.size)
            }
            coroutineContext.ensureActive()
            return out
        }

        /** Sizes from the folder listing; stops as soon as [keepGoing] turns false. */
        private fun sizeOf(dir: Path, keepGoing: () -> Boolean): Long {
            var total = 0L
            runCatching {
                Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        total += attrs.size()
                        return if (keepGoing()) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                    }

                    override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult =
                        FileVisitResult.CONTINUE
                })
            }
            return total
        }
    }
}
