package com.drdisagree.teledrive.core.library

import com.drdisagree.teledrive.data.local.entity.LibraryFileRow
import com.drdisagree.teledrive.domain.model.BackupState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface CatalogRead {
    data object Absent : CatalogRead
    data class Text(val text: String) : CatalogRead
    data class Unreadable(val why: String) : CatalogRead
}

/** What the service needs from the cloud drive (T: on Windows). */
interface LibraryCloud {
    val mounted: Boolean
    fun readCatalog(): CatalogRead
    fun writeCatalog(text: String)

    /** A small text file of the library (a .cue, .gdi or .m3u); null when it cannot be read. */
    fun readText(system: String, file: LibraryFile): String?

    /** SHA-256 of the real content, read from the cloud; null when it cannot be read. */
    fun hash(system: String, file: LibraryFile): String?
}

/** What the app's database and queues say right now. */
interface LibraryState {
    suspend fun files(): List<LibraryFileRow>
    suspend fun systemFolders(): Set<String>

    /** `catalogo.json` is known to the app, whatever its state. */
    suspend fun catalogKnown(): Boolean

    /** The catalog is waiting in the queue or being sent. */
    suspend fun catalogBusy(): Boolean

    /** The cloud tree is fully loaded: removals are safe. */
    fun treeComplete(): Boolean
}

/** What the Home screen shows about the automatic list. */
data class LibraryCatalogStatus(
    val enabled: Boolean = false,
    val updating: Boolean = false,
    val warnings: List<LibraryWarning> = emptyList(),
    val pending: Int = 0,
    val error: String? = null
)

class LibraryCatalogStatusHolder {
    private val _status = MutableStateFlow(LibraryCatalogStatus())
    val status: StateFlow<LibraryCatalogStatus> = _status.asStateFlow()
    fun update(block: (LibraryCatalogStatus) -> LibraryCatalogStatus) = _status.update(block)
}

/** When to look: after the folder was quiet for a while, or now and then during a long copy. */
object LibraryTiming {
    const val QUIET_MS = 30_000L
    const val LONG_COPY_MS = 10 * 60_000L

    enum class Move { WAIT, RUN_SETTLED, RUN_PARTIAL }

    fun decide(now: Long, lastActivity: Long, lastWrite: Long, inFlight: Boolean, catalogBusy: Boolean): Move {
        // Never replace a catalog that is still on its way up: that cancels its upload.
        if (catalogBusy) return Move.WAIT
        if (now - lastActivity >= QUIET_MS && !inFlight) return Move.RUN_SETTLED
        if (inFlight && now - lastWrite >= LONG_COPY_MS) return Move.RUN_PARTIAL
        return Move.WAIT
    }
}

sealed interface PassOutcome {
    data class Done(val plan: LibraryPlan, val wrote: Boolean, val removalsChecked: Boolean) : PassOutcome
    data class Skipped(val why: String) : PassOutcome
}

/**
 * One look at the library: reads the tree from the database, asks [LibraryCatalogEngine] what the catalog
 * should say, keeps a copy of the old catalog and writes the new one. Timing lives in the caller.
 */
class LibraryCatalogRunner(
    private val state: LibraryState,
    private val cloud: LibraryCloud,
    private val covers: CoverResolver,
    private val backupDir: File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val hashes = HashMap<String, String>()
    private var coverRetry: Set<String> = emptySet()
    private val sha = Regex("^[0-9a-f]{64}$")

    suspend fun pass(settled: Boolean): PassOutcome {
        if (!cloud.mounted) return PassOutcome.Skipped("not_mounted")
        val rows = state.files()
        val folders = state.systemFolders()
        val systems = rows.groupBy { it.system }.mapValues { (system, list) ->
            list.map { row ->
                val ready = row.backupState == BackupState.BACKED_UP && row.messageId != null
                var hash = row.contentHash?.lowercase()?.takeIf { sha.matches(it) }
                val file = LibraryFile(row.path, row.size, hash, ready, row.backupState == BackupState.FAILED)
                if (hash == null && ready && settled) {
                    val key = "$system/${row.path}#${row.size}"
                    hash = hashes[key] ?: cloud.hash(system, file)?.also { hashes[key] = it }
                    file.copy(sha256 = hash)
                } else file
            }
        }
        val read = cloud.readCatalog()
        val text = when (read) {
            is CatalogRead.Text -> read.text
            CatalogRead.Absent -> if (state.catalogKnown()) return PassOutcome.Skipped("catalog_unreadable") else null
            is CatalogRead.Unreadable -> return PassOutcome.Skipped("catalog_unreadable")
        }
        val complete = state.treeComplete() && folders.isNotEmpty()
        val plan = LibraryCatalogEngine.plan(
            LibraryEngineInput(
                systems = systems, folders = folders, catalogText = text, settled = settled,
                allowRemovals = settled && complete, allowCreate = text == null && settled && complete,
                readText = { sys, f -> cloud.readText(sys, f) }, covers = covers,
                coverRetry = coverRetry, now = { CatalogJson.now(clock) }
            )
        )
        coverRetry = plan.coverRetry
        val newText = plan.newCatalog ?: return PassOutcome.Done(plan, false, settled && complete)
        // The copy of what is there now, then a last look: if someone else wrote meanwhile, start over.
        if (text != null) backup(text)
        if (cloud.readCatalog() != read) return PassOutcome.Skipped("catalog_changed")
        cloud.writeCatalog(newText)
        return PassOutcome.Done(plan, true, settled && complete)
    }

    private fun backup(text: String) {
        backupDir.mkdirs()
        val name = "catalogo-" + SimpleDateFormat("yyyyMMdd-HHmmss").format(Date(clock())) + ".json"
        File(backupDir, name).writeText(text)
        backupDir.listFiles { f -> f.name.startsWith("catalogo-") }?.sortedBy { it.name }
            ?.dropLast(KEEP_BACKUPS)?.forEach { it.delete() }
    }

    private companion object {
        const val KEEP_BACKUPS = 20
    }
}
