package com.drdisagree.teledrive.presentation.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.core.transfer.StreamTransferTracker
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.LibrarySummaryBuilder
import com.drdisagree.teledrive.domain.model.TransferSection
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTask
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.home.relativeDay
import com.drdisagree.teledrive.presentation.library.LibraryFileIndex
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.tp_cancel
import com.drdisagree.teledrive.resources.tp_col_game
import com.drdisagree.teledrive.resources.tp_col_left
import com.drdisagree.teledrive.resources.tp_col_progress
import com.drdisagree.teledrive.resources.tp_col_speed
import com.drdisagree.teledrive.resources.tp_col_type
import com.drdisagree.teledrive.resources.tp_done_at
import com.drdisagree.teledrive.resources.tp_download
import com.drdisagree.teledrive.resources.tp_empty
import com.drdisagree.teledrive.resources.tp_failed
import com.drdisagree.teledrive.resources.tp_more
import com.drdisagree.teledrive.resources.tp_pause
import com.drdisagree.teledrive.resources.tp_paused
import com.drdisagree.teledrive.resources.tp_queue
import com.drdisagree.teledrive.resources.tp_resume
import com.drdisagree.teledrive.resources.tp_retry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** One line of the panel: the transfer, the system it belongs to and, if queued, its place in line. */
data class PanelRow(
    val task: TransferTask,
    val system: String?,
    /** 1-based place among the queued, in the order the app sends them; null when not queued. */
    val queuePlace: Int? = null
)

data class PanelState(
    val rows: List<PanelRow> = emptyList(),
    /** Queued beyond what the list shows. */
    val moreQueued: Int = 0
)

/**
 * The proposal's transfer table. Running first, then the line in send order (priority, then age, as
 * the queue picks them), then paused, stopped and the recently sent. A failed upload whose file is in
 * the cloud and readable anyway is left out: there is nothing to send again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TransfersPanelViewModel(
    private val transfers: TransferRepository,
    private val files: FileRepository,
    index: LibraryFileIndex,
    streams: StreamTransferTracker
) : ViewModel() {

    private val sections = combine(
        transfers.observeSection(TransferSection.ACTIVE, LIMIT),
        transfers.observeSection(TransferSection.PAUSED, LIMIT),
        transfers.observeSection(TransferSection.FAILED, LIMIT),
        transfers.observeSection(TransferSection.COMPLETED, DONE_LIMIT),
        transfers.observeSectionCount(TransferSection.ACTIVE)
    ) { active, paused, failed, done, activeCount -> Sections(active, paused, failed, done, activeCount) }

    /** Files of the failed uploads, to tell a real failure from one that reached the cloud anyway. */
    private val failedFiles = sections
        .map { s -> s.failed.mapNotNull { it.fileId }.distinct().sorted() }
        .distinctUntilChanged()
        .flatMapLatest { ids -> if (ids.isEmpty()) flowOf(emptyList()) else files.observeFilesByIds(ids) }

    private val systems = index.entries.map { all -> all.associate { it.id to it.system } }.distinctUntilChanged()

    val state: StateFlow<PanelState> = combine(sections, failedFiles, systems, streams.tasks) { s, failedFiles, systems, streamed ->
        build(s, failedFiles.associateBy { it.id }, systems, streamed)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PanelState())

    fun pause(id: String) = viewModelScope.launch { if (!StreamTransferTracker.isStreamId(id)) transfers.pause(id) }
    fun resume(id: String) = viewModelScope.launch { transfers.resume(id) }
    fun cancel(id: String) = viewModelScope.launch { if (!StreamTransferTracker.isStreamId(id)) transfers.cancel(id) }
    fun retry(id: String) = viewModelScope.launch { transfers.retry(id) }

    internal class Sections(
        val active: List<TransferTask>,
        val paused: List<TransferTask>,
        val failed: List<TransferTask>,
        val done: List<TransferTask>,
        val activeCount: Int
    )

    companion object {
        private const val LIMIT = 500
        private const val DONE_LIMIT = 50

        /** The queue's own order (TransferDao: priority DESC, createdAt ASC). */
        val QUEUE_ORDER: Comparator<TransferTask> =
            compareByDescending<TransferTask> { it.priority }.thenBy { it.createdAt }

        /** An upload marked failed whose file is already sent: a stale failure, not a problem. */
        fun isStaleFailure(task: TransferTask, file: DriveFile?): Boolean =
            task.type == TransferType.UPLOAD && file != null &&
                file.backupState == BackupState.BACKED_UP && file.hasRemoteCopy

        internal fun build(
            s: Sections,
            files: Map<String, DriveFile> = emptyMap(),
            systems: Map<String, String> = emptyMap(),
            streamed: List<TransferTask> = emptyList()
        ): PanelState {
            fun row(t: TransferTask, place: Int? = null) = PanelRow(t, t.fileId?.let(systems::get), place)
            val running = (streamed + s.active.filter { it.state == TransferState.RUNNING })
                .sortedByDescending { it.progress }
            val queued = s.active.filter { it.state == TransferState.QUEUED }.sortedWith(QUEUE_ORDER)
            val failed = s.failed.filterNot { t -> isStaleFailure(t, t.fileId?.let(files::get)) }
            val rows = running.map { row(it) } +
                queued.mapIndexed { i, t -> row(t, i + 1) } +
                s.paused.map { row(it) } +
                failed.map { row(it) } +
                s.done.sortedByDescending { it.completedAt ?: it.updatedAt }.map { row(it) }
            // sections are read one by one, so a task changing state can show up in two: keep the first
            val unique = rows.distinctBy { it.task.id }
            val shownActive = s.active.size
            return PanelState(unique, moreQueued = (s.activeCount - shownActive).coerceAtLeast(0))
        }
    }
}

@Composable
fun TransfersPanelList(viewModel: TransfersPanelViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TransfersPanelTable(
        state,
        onPause = viewModel::pause,
        onResume = viewModel::resume,
        onCancel = viewModel::cancel,
        onRetry = viewModel::retry
    )
}

/** Stateless, so tests can draw it. */
@Composable
fun TransfersPanelTable(
    state: PanelState,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        Row(
            Modifier.fillMaxWidth().height(34.dp).background(colors.surfaceContainerHigh).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Head(stringResource(Res.string.tp_col_game), Modifier.weight(1f))
            Head(stringResource(Res.string.tp_col_type), Modifier.width(TYPE_COL))
            Head(stringResource(Res.string.tp_col_progress), Modifier.width(PROGRESS_COL))
            Head(stringResource(Res.string.tp_col_speed), Modifier.width(SPEED_COL), TextAlign.End)
            Head(stringResource(Res.string.tp_col_left), Modifier.width(LEFT_COL), TextAlign.End)
            Spacer(ACTIONS_COL)
        }
        if (state.rows.isEmpty()) {
            Text(stringResource(Res.string.tp_empty), color = colors.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.rows, key = { it.task.id }) { row ->
                PanelLine(row, onPause, onResume, onCancel, onRetry)
                HorizontalDivider(color = colors.surfaceContainerHigh)
            }
            if (state.moreQueued > 0) {
                item(key = "more") {
                    Text(
                        pluralStringResource(Res.plurals.tp_more, state.moreQueued, Formatters.count(state.moreQueued)),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelLine(
    row: PanelRow,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit
) {
    val t = row.task
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            t.displayName.substringBeforeLast('.').ifEmpty { t.displayName },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (t.state == TransferState.RUNNING) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            row.system?.let { LibrarySummaryBuilder.displayName(it) }
                ?: if (t.type == TransferType.DOWNLOAD || t.type == TransferType.RESTORE) stringResource(Res.string.tp_download) else "–",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(TYPE_COL)
        )
        Box(Modifier.width(PROGRESS_COL)) { ProgressCell(row) }
        Mono(
            if (t.state == TransferState.RUNNING && t.speedBytesPerSecond > 0) Formatters.speed(t.speedBytesPerSecond) else "",
            Modifier.width(SPEED_COL)
        )
        Mono(
            when {
                t.state == TransferState.COMPLETED -> Formatters.bytes(t.sizeBytes)
                t.state == TransferState.RUNNING -> t.etaSeconds?.let(Formatters::eta) ?: ""
                else -> Formatters.bytes((t.sizeBytes - t.transferredBytes).coerceAtLeast(0))
            },
            Modifier.width(LEFT_COL)
        )
        Row(Modifier.width(ACTIONS_COL), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            when (t.state) {
                TransferState.RUNNING -> {
                    if (!StreamTransferTracker.isStreamId(t.id)) {
                        Small(stringResource(Res.string.tp_pause)) { onPause(t.id) }
                        Small(stringResource(Res.string.tp_cancel)) { onCancel(t.id) }
                    }
                }
                TransferState.QUEUED -> Small(stringResource(Res.string.tp_cancel)) { onCancel(t.id) }
                TransferState.PAUSED -> {
                    Small(stringResource(Res.string.tp_resume)) { onResume(t.id) }
                    Small(stringResource(Res.string.tp_cancel)) { onCancel(t.id) }
                }
                TransferState.FAILED -> {
                    Small(stringResource(Res.string.tp_retry), primary = true) { onRetry(t.id) }
                    Small(stringResource(Res.string.tp_cancel)) { onCancel(t.id) }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ProgressCell(row: PanelRow) {
    val t = row.task
    val colors = MaterialTheme.colorScheme
    when (t.state) {
        TransferState.RUNNING, TransferState.PAUSED -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(8.dp).background(colors.surfaceContainerHighest)) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(t.progress)
                        .background(if (t.state == TransferState.PAUSED) colors.outline else colors.primary)
                )
            }
            Text(
                if (t.state == TransferState.PAUSED) stringResource(Res.string.tp_paused) else "${(t.progress * 100).toInt()}%",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = colors.onSurface,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        TransferState.QUEUED -> StateText(
            row.queuePlace?.let { stringResource(Res.string.tp_queue, it) } ?: "", colors.onSurfaceVariant
        )
        TransferState.FAILED -> StateText(stringResource(Res.string.tp_failed), WARN)
        TransferState.COMPLETED -> StateText(
            stringResource(Res.string.tp_done_at, relativeDay(t.completedAt ?: t.updatedAt)), OK
        )
        TransferState.CANCELLED -> StateText("", colors.onSurfaceVariant)
    }
}

@Composable
private fun StateText(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Mono(text: String, modifier: Modifier) {
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun Small(label: String, primary: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .height(30.dp)
            .background(if (primary) colors.primary else colors.surface)
            .border(1.dp, if (primary) colors.primary else colors.outline)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) colors.onPrimary else colors.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun Head(text: String, modifier: Modifier, align: TextAlign = TextAlign.Start) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = align,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun Spacer(width: androidx.compose.ui.unit.Dp) = androidx.compose.foundation.layout.Spacer(Modifier.width(width))

private val TYPE_COL = 110.dp
private val PROGRESS_COL = 190.dp
private val SPEED_COL = 84.dp
private val LEFT_COL = 84.dp
private val ACTIONS_COL = 190.dp
private val WARN: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn
private val OK: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.ok
