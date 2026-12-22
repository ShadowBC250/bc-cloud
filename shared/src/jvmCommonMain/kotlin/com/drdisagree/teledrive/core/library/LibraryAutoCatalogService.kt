package com.drdisagree.teledrive.core.library

import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.transfer.StreamTransferTracker
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.TransferDao
import com.drdisagree.teledrive.data.local.entity.LibraryFileRow
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.SyncRepository
import com.drdisagree.teledrive.domain.repository.TelegramAuthRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch

/**
 * Keeps `Biblioteca/catalogo.json` in step with the games copied into `Biblioteca/roms`, in the
 * background (Windows app only; the `--service` mode never starts it, so one computer writes the list).
 */
class LibraryAutoCatalogService(
    private val fileDao: FileDao,
    private val transferDao: TransferDao,
    private val tracker: StreamTransferTracker,
    private val settings: SettingsRepository,
    private val sync: SyncRepository,
    private val auth: TelegramAuthRepository,
    private val holder: LibraryCatalogStatusHolder,
    private val cloud: LibraryCloud,
    private val covers: CoverResolver,
    private val backupDir: File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    @Volatile private var chatId: Long? = null
    @Volatile private var syncActive = false
    @Volatile private var syncQuietSince = 0L
    private val startedAt = clock()

    private val state = object : LibraryState {
        override suspend fun files(): List<LibraryFileRow> = fileDao.observeLibraryFiles(chatId).first()
        override suspend fun systemFolders(): Set<String> =
            fileDao.observeLibrarySystems(chatId).first().map { it.name }.toSet()

        override suspend fun catalogKnown(): Boolean = fileDao.observeLibraryCatalogFile(chatId).first() != null
        override suspend fun catalogBusy(): Boolean {
            val file = fileDao.observeLibraryCatalogFile(chatId).first()
            val queued = file != null && file.backupState != BackupState.BACKED_UP
            val streaming = tracker.snapshot().any {
                it.type == TransferType.UPLOAD && it.displayName.equals("catalogo.json", ignoreCase = true)
            }
            return queued || streaming
        }

        override fun treeComplete(): Boolean {
            val now = clock()
            return auth.authState.value == TelegramAuthState.Ready && !syncActive &&
                now - syncQuietSince >= TREE_QUIET_MS && now - startedAt >= TREE_QUIET_MS
        }
    }

    private val runner = LibraryCatalogRunner(state, cloud, covers, backupDir, clock)

    fun start(scope: CoroutineScope): Job = scope.launch {
        sync.syncing.onEach {
            syncActive = it
            if (!it) syncQuietSince = clock()
        }.launchIn(this)
        settings.preferences.map { it.autoCatalogEnabled to it.storageChatId }.distinctUntilChanged()
            .collectLatest { (enabled, chat) ->
                chatId = chat
                holder.update { it.copy(enabled = enabled) }
                if (enabled && chat != null) watch()
                else holder.update { it.copy(updating = false) }
            }
    }

    private suspend fun watch() = kotlinx.coroutines.coroutineScope {
        var lastActivity = clock()
        var lastWrite = 0L
        var dirty = true
        var nextTry = 0L
        fun bump(changed: Boolean) {
            lastActivity = clock()
            if (changed) dirty = true
        }
        fileDao.observeLibraryFiles(chatId).distinctUntilChanged().onEach { bump(true) }.launchIn(this)
        transferDao.observeActiveCount().distinctUntilChanged().onEach { bump(false) }.launchIn(this)
        var lastStreams = 0
        while (true) {
            ensureActive()
            delay(TICK_MS)
            val streams = tracker.snapshot().count { it.type == TransferType.UPLOAD }
            if (streams != lastStreams) {
                lastStreams = streams
                bump(false)
            }
            val now = clock()
            val inFlight = streams > 0 || transferDao.observeActiveCount().first() > 0
            val busy = state.catalogBusy()
            val wroteRecently = lastWrite > 0 && now - lastWrite < UPDATING_MS
            holder.update { it.copy(updating = busy || wroteRecently) }
            if (!dirty || now < nextTry) continue
            val move = LibraryTiming.decide(now, lastActivity, lastWrite, inFlight, busy)
            if (move == LibraryTiming.Move.WAIT) continue
            val settled = move == LibraryTiming.Move.RUN_SETTLED
            holder.update { it.copy(updating = true) }
            val outcome = runCatching { runner.pass(settled) }
            val result = outcome.getOrNull()
            when {
                result is PassOutcome.Done -> {
                    val plan = result.plan
                    if (result.wrote) lastWrite = clock()
                    dirty = plan.pending > 0 || plan.coverRetry.isNotEmpty() || (settled && !result.removalsChecked)
                    nextTry = when {
                        plan.pending > 0 || (settled && !result.removalsChecked) -> clock() + RETRY_PENDING_MS
                        plan.coverRetry.isNotEmpty() -> clock() + COVER_RETRY_MS
                        else -> 0L
                    }
                    holder.update {
                        it.copy(
                            warnings = if (settled) plan.warnings else it.warnings,
                            pending = plan.pending,
                            error = plan.blocked
                        )
                    }
                }
                result is PassOutcome.Skipped -> {
                    nextTry = clock() + RETRY_MS
                    holder.update { it.copy(error = result.why.takeIf { w -> w != "not_mounted" }) }
                }
                else -> {
                    nextTry = clock() + RETRY_MS
                    holder.update { it.copy(error = outcome.exceptionOrNull()?.message ?: "error") }
                }
            }
            if (result is PassOutcome.Done && !result.wrote && !dirty) holder.update { it.copy(updating = false) }
        }
    }

    private companion object {
        const val TICK_MS = 5_000L
        const val UPDATING_MS = 30_000L
        const val RETRY_MS = 30_000L
        const val RETRY_PENDING_MS = 60_000L
        const val COVER_RETRY_MS = 15 * 60_000L
        const val TREE_QUIET_MS = 90_000L
    }
}
