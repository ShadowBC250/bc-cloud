package com.drdisagree.teledrive.presentation.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.filterNotNull
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.domain.model.LibraryCatalog
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySummaryBuilder
import com.drdisagree.teledrive.domain.repository.FileRepository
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

/**
 * Games and space per system under Biblioteca/roms, for Início and the window's system tree.
 * Games come from Biblioteca/catalogo.json (read only, never written here); space comes from the
 * files themselves. Until the catalog is read the counts fall back to files.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibrarySummarySource(
    private val fileRepository: FileRepository,
    private val fileDao: FileDao,
    private val activeChannel: ActiveChannel
) {

    private val catalog: Flow<LibraryCatalog?> = activeChannel.observe().flatMapLatest { chatId ->
        fileDao.observeLibraryCatalogFile(chatId)
            .map { file -> file?.let { Triple(it.id, it.sizeBytes, it.modifiedAt) } }
            .distinctUntilChanged()
            .mapLatest { key ->
                key ?: return@mapLatest null
                catalogCache?.takeIf { it.first == key }?.let { return@mapLatest it.second }
                // Right after start Telegram may still be connecting: keep trying, a newer list cancels it.
                untilRead {
                    (fileRepository.readNote(key.first) as? AppResult.Success)?.value?.let(LibraryCatalog::parse)
                }.also { catalogCache = key to it }
            }
            .onStart { emit(catalogCache?.second) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Null until the first reading, so a system folder is never taken for a plain one meanwhile. */
    val summaryState: StateFlow<LibrarySummary?> = activeChannel.observe().flatMapLatest { chatId ->
        combine(
            fileDao.observeLibrarySystems(chatId).throttleLatest(THROTTLE_MS),
            catalog
        ) { rows, catalog -> LibrarySummaryBuilder.build(rows, catalog) }
    }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(30_000), null)

    val summary: Flow<LibrarySummary> = summaryState.filterNotNull()

    /** When the catalog the BC-250 reads was last written; null while there is none. */
    val catalogTime: Flow<Long?> = activeChannel.observe().flatMapLatest { chatId ->
        fileDao.observeLibraryCatalogFile(chatId).map { it?.modifiedAt }
    }.distinctUntilChanged()

    internal companion object {
        private const val THROTTLE_MS = 500L
        private const val FIRST_RETRY_MS = 1_000L
        private const val MAX_RETRY_MS = 30_000L
        private const val READ_TIMEOUT_MS = 120_000L

        suspend fun <T : Any> untilRead(read: suspend () -> T?): T {
            var wait = FIRST_RETRY_MS
            while (true) {
                // Before Telegram is up the read throws, and an update lost in a busy queue can leave it
                // waiting: neither may end the screen's only reading of the list.
                val value = try {
                    withTimeoutOrNull(READ_TIMEOUT_MS) { read() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                value?.let { return it }
                kotlinx.coroutines.delay(wait)
                wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
            }
        }

        /** Shared by every screen: the catalog is one file, read once per change. */
        @Volatile private var catalogCache: Pair<Triple<String, Long, Long>, LibraryCatalog>? = null
    }
}
