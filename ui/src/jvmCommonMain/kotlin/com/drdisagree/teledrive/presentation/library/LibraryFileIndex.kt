package com.drdisagree.teledrive.presentation.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.filterNotNull
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.library.CatalogJson
import com.drdisagree.teledrive.core.library.LibraryScanner
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.repository.FileRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Where a file of the library stands, in the words of the game table. */
enum class EntryState { CLOUD_ONLY, ON_PC, SENDING, FAILED, WAITING }

/** One file of Biblioteca/roms, as the window's lists need it. */
data class LibraryEntry(
    val system: String,
    val path: String,
    val size: Long,
    /** False while it was never sent: the BC-250 cannot see it yet. */
    val inCloud: Boolean,
    val portuguese: Boolean,
    val id: String = "",
    val onPc: Boolean = false,
    val addedAt: Long = 0,
    val backupState: BackupState = BackupState.BACKED_UP,
    /** In the list the BC-250 reads (Biblioteca/catalogo.json); null while there is no list. */
    val inList: Boolean? = null,
    /** Where the copy on this PC is: the app's own copy, or the user's original sent in place. */
    val localPath: String? = null
) {
    val name: String get() = path.substringAfterLast('/')

    val state: EntryState
        get() = when {
            backupState == BackupState.FAILED -> EntryState.FAILED
            backupState == BackupState.UPLOADING -> EntryState.SENDING
            !inCloud && backupState == BackupState.QUEUED -> EntryState.SENDING
            !inCloud -> EntryState.WAITING
            onPc -> EntryState.ON_PC
            else -> EntryState.CLOUD_ONLY
        }
}

/** Per lowercase system id, and the totals the tree and Início show. */
data class LibraryIndexCounts(
    val outsideCloud: Map<String, Int> = emptyMap(),
    val portuguese: Map<String, Int> = emptyMap(),
    val onPc: Map<String, Int> = emptyMap(),
    val sending: Map<String, Int> = emptyMap(),
    /** Newest addedAt of a file that reached the cloud. */
    val lastSent: Map<String, Long> = emptyMap(),
    /** Files that reached the cloud on each of the last 7 days, oldest first; their day starts. */
    val week: List<Pair<Long, Int>> = emptyList(),
    /** Files the BC-250's list has, out of [total]; null while there is no list. */
    val listed: Int? = null,
    val total: Int = 0,
    /** Sent and not on this computer. */
    val cloudOnlyTotal: Int = 0
) {
    val outsideCloudTotal: Int get() = outsideCloud.values.sum()
    val onPcTotal: Int get() = onPc.values.sum()

    val portugueseTotal: Int get() = portuguese.values.sum()
}

/**
 * Every file under Biblioteca/roms with what the window shows about it: whether it reached the cloud,
 * whether a copy is here, whether the list the BC-250 reads has it, and whether its name or folder
 * marks it as Portuguese (the same rule the catalog uses). Only reads.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryFileIndex(
    private val fileDao: FileDao,
    private val fileRepository: FileRepository,
    private val activeChannel: ActiveChannel
) {

    /** Lowercase "roms/<system>/<path>" of every file in the catalog; null while there is none. */
    private val listed: Flow<Set<String>?> = activeChannel.observe().flatMapLatest { chatId ->
        fileDao.observeLibraryCatalogFile(chatId)
            .map { file -> file?.let { Triple(it.id, it.sizeBytes, it.modifiedAt) } }
            .distinctUntilChanged()
            .mapLatest { key ->
                key ?: return@mapLatest null
                listedCache?.takeIf { it.first == key }?.let { return@mapLatest it.second }
                val text = LibrarySummarySource.untilRead {
                    (fileRepository.readNote(key.first) as? AppResult.Success)?.value
                }
                runCatching {
                    val root = Json.parseToJsonElement(text).jsonObject
                    CatalogJson.games(root).flatMap(CatalogJson::paths).map(::normalize).toSet()
                }.getOrNull()?.also { listedCache = key to it }
            }
            .onStart { emit(listedCache?.second) }
    }

    /** One reading for every screen, off the interface thread; shared while anyone watches. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Null until the first reading: "loading", never "empty". */
    val entriesState: StateFlow<List<LibraryEntry>?> = activeChannel.observe().flatMapLatest { chatId ->
        combine(fileDao.observeLibraryGames(chatId).throttleLatest(THROTTLE_MS), listed) { rows, listed ->
            rows.map { row ->
                val name = row.path.substringAfterLast('/')
                val full = "roms/${row.system}/${row.path}"
                LibraryEntry(
                    system = row.system,
                    path = row.path,
                    size = row.size,
                    inCloud = row.messageId != null,
                    portuguese = LibraryScanner.nameMeta(name, full).portuguese,
                    id = row.id,
                    onPc = row.onPc,
                    addedAt = row.addedAt,
                    backupState = row.backupState,
                    inList = listed?.let { normalize(full) in it },
                    localPath = row.localPath
                )
            }
        }
    }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(KEEP_MS), null)

    val entries: Flow<List<LibraryEntry>> = entriesState.filterNotNull()

    val counts: StateFlow<LibraryIndexCounts?> = entries.map { all -> countsOf(all) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(KEEP_MS), null)

    companion object {
        private const val THROTTLE_MS = 1_000L
        private const val KEEP_MS = 30_000L

        @Volatile private var listedCache: Pair<Triple<String, Long, Long>, Set<String>>? = null

        /** Catalog paths may carry the Biblioteca/ prefix; compare from roms/ on, case ignored. */
        fun normalize(path: String): String {
            val p = path.replace('\\', '/').lowercase()
            val at = p.indexOf("roms/")
            return if (at >= 0) p.substring(at) else p
        }

        fun countsOf(all: List<LibraryEntry>, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): LibraryIndexCounts {
            fun key(e: LibraryEntry) = e.system.lowercase()
            val sent = all.filter { it.inCloud }
            val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
            val perDay = sent.groupingBy { Instant.ofEpochMilli(it.addedAt).atZone(zone).toLocalDate() }.eachCount()
            return LibraryIndexCounts(
                outsideCloud = all.filter { !it.inCloud }.groupingBy(::key).eachCount(),
                portuguese = all.filter { it.portuguese }.groupingBy(::key).eachCount(),
                onPc = all.filter { it.onPc }.groupingBy(::key).eachCount(),
                sending = all.filter { it.state == EntryState.SENDING }.groupingBy(::key).eachCount(),
                lastSent = sent.groupBy(::key).mapValues { (_, files) -> files.maxOf { it.addedAt } },
                week = days.map { day -> day.atStartOfDay(zone).toInstant().toEpochMilli() to (perDay[day] ?: 0) },
                listed = if (all.any { it.inList != null }) all.count { it.inList == true } else null,
                total = all.size,
                cloudOnlyTotal = all.count { it.state == EntryState.CLOUD_ONLY }
            )
        }
    }
}
