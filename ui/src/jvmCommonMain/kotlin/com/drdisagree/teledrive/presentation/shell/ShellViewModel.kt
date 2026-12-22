package com.drdisagree.teledrive.presentation.shell

import kotlinx.coroutines.flow.filterNotNull
import com.drdisagree.teledrive.core.network.NetworkMonitor
import com.drdisagree.teledrive.core.network.NetworkStatus
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramConnectionState
import com.drdisagree.teledrive.domain.repository.TelegramAuthRepository
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch
import com.drdisagree.teledrive.core.library.LibraryCatalogStatusHolder
import com.drdisagree.teledrive.presentation.library.LibraryFileIndex
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTask
import com.drdisagree.teledrive.presentation.library.LibrarySummarySource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** What the window frame shows around every screen: the system tree and where new games go. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShellViewModel(
    librarySummarySource: LibrarySummarySource,
    private val folderDao: FolderDao,
    index: LibraryFileIndex,
    catalogStatus: LibraryCatalogStatusHolder,
    networkMonitor: NetworkMonitor,
    authRepository: TelegramAuthRepository,
    private val telegramClient: TelegramClient,
    transferRepository: com.drdisagree.teledrive.domain.repository.TransferRepository
) : ViewModel() {

    /** When the connection dropped; null while connected. Transfers wait and resume by themselves. */
    val offlineSince: StateFlow<Long?> = combine(networkMonitor.status, authRepository.connectionState) { net, tg ->
        net == NetworkStatus.UNAVAILABLE || tg == TelegramConnectionState.WAITING_FOR_NETWORK
    }.distinctUntilChanged()
        .scan(null as Long?) { since, offline -> if (offline) since ?: System.currentTimeMillis() else null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** "Tentar agora": asks Telegram to connect again now instead of waiting for its next try. */
    fun retryConnection() {
        viewModelScope.launch { runCatching { telegramClient.reconnect() } }
    }

    /** Counts beside "Precisam de atenção", "Fora da nuvem" and "Em português". */
    val views: StateFlow<ShellViews> = combine(index.counts.filterNotNull(), catalogStatus.status) { counts, status ->
        ShellViews(
            attention = status.warnings.size,
            outsideCloud = counts.outsideCloudTotal,
            portuguese = counts.portugueseTotal,
            cloudOnly = counts.cloudOnlyTotal,
            onPc = counts.onPcTotal
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShellViews())

    val library: StateFlow<LibrarySummary> = librarySummarySource.summary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibrarySummary())

    /** Biblioteca/roms, the parent of every system folder: where "Enviar jogos" starts. */
    val romsFolderId: StateFlow<String?> = library
        .map { summary -> summary.systems.firstOrNull()?.folderId }
        .distinctUntilChanged()
        .mapLatest { systemId -> systemId?.let { folderDao.byId(it)?.parentId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The strip's totals from the whole queue, added up in the database (not the first page). */
    val transfers: StateFlow<ShellTransfers> = transferRepository.observeTotals()
        .map(::summarize)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShellTransfers())

    companion object {
        fun summarize(t: com.drdisagree.teledrive.domain.model.TransferTotals): ShellTransfers {
            if (t.active == 0) return ShellTransfers()
            val eta = if (t.speed > 0) (t.totalBytes - t.doneBytes).coerceAtLeast(0) / t.speed else null
            return ShellTransfers(t.active, t.doneBytes.coerceAtMost(t.totalBytes), t.totalBytes, t.speed, eta)
        }

        /** Adds up the transfers that are moving now; queued ones count toward the total only. */
        fun summarize(active: List<TransferTask>, activeTotal: Int): ShellTransfers {
            if (active.isEmpty()) return ShellTransfers()
            val total = active.sumOf { it.sizeBytes }
            val done = active.sumOf { it.transferredBytes.coerceAtMost(it.sizeBytes) }
            val speed = active.filter { it.state == TransferState.RUNNING }.sumOf { it.speedBytesPerSecond }
            val eta = if (speed > 0) (total - done).coerceAtLeast(0) / speed else null
            return ShellTransfers(activeTotal, done, total, speed, eta)
        }
    }
}
