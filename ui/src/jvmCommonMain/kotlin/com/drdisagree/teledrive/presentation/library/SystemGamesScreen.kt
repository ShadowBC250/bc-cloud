package com.drdisagree.teledrive.presentation.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.library.GameSets
import com.drdisagree.teledrive.core.library.SetRegion
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.common.CollectSnackbarMessages
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.components.FileInfoSheet
import com.drdisagree.teledrive.presentation.files.FilesViewModel
import com.drdisagree.teledrive.presentation.home.relativeDay
import com.drdisagree.teledrive.presentation.platform.LocalLibraryDrive
import com.drdisagree.teledrive.presentation.platform.LocalMultiFilePicker
import com.drdisagree.teledrive.presentation.shell.CommandButton
import com.drdisagree.teledrive.presentation.shell.LocalShellActions
import com.drdisagree.teledrive.presentation.shell.SelectionBridge
import com.drdisagree.teledrive.presentation.shell.SelectionCommands
import com.drdisagree.teledrive.presentation.shell.SystemStyle
import com.drdisagree.teledrive.presentation.theme.AppButtonShape
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.common_cancel
import com.drdisagree.teledrive.resources.common_free_space
import com.drdisagree.teledrive.resources.ficha_size
import com.drdisagree.teledrive.resources.free_after
import com.drdisagree.teledrive.resources.free_cloud
import com.drdisagree.teledrive.resources.free_free
import com.drdisagree.teledrive.resources.free_has
import com.drdisagree.teledrive.resources.free_in_list
import com.drdisagree.teledrive.resources.free_message
import com.drdisagree.teledrive.resources.free_message_many
import com.drdisagree.teledrive.resources.free_originals
import com.drdisagree.teledrive.resources.free_still_used
import com.drdisagree.teledrive.resources.free_unlink_confirm
import com.drdisagree.teledrive.resources.free_unlink_title
import com.drdisagree.teledrive.resources.free_not_in_list
import com.drdisagree.teledrive.resources.free_now
import com.drdisagree.teledrive.resources.free_place
import com.drdisagree.teledrive.resources.free_this_pc
import com.drdisagree.teledrive.resources.free_title
import com.drdisagree.teledrive.resources.games_col_date
import com.drdisagree.teledrive.resources.games_col_name
import com.drdisagree.teledrive.resources.games_empty_hint
import com.drdisagree.teledrive.resources.games_empty_title
import com.drdisagree.teledrive.resources.games_filter_all
import com.drdisagree.teledrive.resources.games_filter_attention
import com.drdisagree.teledrive.resources.games_filter_sending
import com.drdisagree.teledrive.resources.games_subtitle
import com.drdisagree.teledrive.resources.games_subtitle_files
import com.drdisagree.teledrive.resources.list_col_state
import com.drdisagree.teledrive.resources.menu_details
import com.drdisagree.teledrive.resources.menu_keep
import com.drdisagree.teledrive.resources.menu_free
import com.drdisagree.teledrive.resources.menu_reveal
import com.drdisagree.teledrive.resources.menu_trash
import com.drdisagree.teledrive.resources.set_missing
import com.drdisagree.teledrive.resources.shell_send_games
import com.drdisagree.teledrive.resources.state_attention
import com.drdisagree.teledrive.resources.state_cloud_only
import com.drdisagree.teledrive.resources.state_on_pc
import com.drdisagree.teledrive.resources.state_sending
import com.drdisagree.teledrive.resources.state_waiting
import com.drdisagree.teledrive.resources.overview_col_pt
import com.drdisagree.teledrive.resources.overview_col_on_pc
import com.drdisagree.teledrive.resources.ficha_not_here
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** Filters of a system's game table, as in the proposal. */
enum class GameFilter { ALL, CLOUD_ONLY, ON_PC, PORTUGUESE, SENDING, ATTENTION }

/** Which rows a filter keeps. */
fun GameFilter.keeps(entry: LibraryEntry): Boolean = when (this) {
    GameFilter.ALL -> true
    GameFilter.CLOUD_ONLY -> entry.state == EntryState.CLOUD_ONLY
    GameFilter.ON_PC -> entry.onPc
    GameFilter.PORTUGUESE -> entry.portuguese
    GameFilter.SENDING -> entry.state == EntryState.SENDING || entry.state == EntryState.WAITING
    GameFilter.ATTENTION -> entry.state == EntryState.FAILED
}

/**
 * A system's games in the wide window: name, size, date and where each one is, with the proposal's
 * filters and right-click menu. Every action goes through the Arquivos view model of this folder, so
 * the rules (never free what is not in the cloud yet, trash is undoable) stay where they were.
 */
@Composable
fun SystemGamesScreen(
    folderId: String,
    viewModel: FilesViewModel,
    pickUploadOnOpen: Boolean
) {
    val index = koinInject<LibraryFileIndex>()
    val source = koinInject<LibrarySummarySource>()
    val loaded by index.entriesState.collectAsStateWithLifecycle()
    val all = loaded.orEmpty()
    val library by source.summary.collectAsStateWithLifecycle(LibrarySummary())
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val info by viewModel.infoTarget.collectAsStateWithLifecycle()
    val system = library.systems.firstOrNull { it.folderId == folderId } ?: return
    val entries = remember(all, system.id) { all.filter { it.system.equals(system.id, ignoreCase = true) } }

    val paths = remember(entries) { entries.filter { it.inCloud }.mapTo(HashSet()) { it.path } }
    val setStatus by androidx.compose.runtime.produceState<SetStatus?>(null, system.id, paths) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            GameSets.of(system.id)?.let { SetStatus(it, GameSets.owned(it, paths)) }
        }
    }

    val snackbar = remember { SnackbarHostState() }
    CollectSnackbarMessages(viewModel.messages, snackbar)
    val picker = LocalMultiFilePicker.current
    var pickHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pickUploadOnOpen) {
        if (pickUploadOnOpen && !pickHandled) {
            pickHandled = true
            picker.pick { refs -> if (refs.isNotEmpty()) viewModel.importAndUpload(refs) }
        }
    }

    var confirmFree by remember { mutableStateOf(false) }
    val selected = entries.filter { it.id in state.selection }
    val bridge = koinInject<SelectionBridge>()
    val owner = remember { Any() }
    val commands = if (selected.isNotEmpty()) {
        SelectionCommands(
            count = selected.size,
            canKeep = selected.any { !it.onPc && it.inCloud },
            keep = { viewModel.setSelectedAvailableOffline(true) },
            free = { confirmFree = true }
        )
    } else {
        null
    }
    LaunchedEffect(commands?.count, commands?.canKeep) { bridge.publish(owner, commands) }
    DisposableEffect(owner) { onDispose { bridge.withdraw(owner) } }

    Box(Modifier.fillMaxSize()) {
        SystemGamesBody(
            system = system,
            entries = entries,
            loading = loaded == null,
            setStatus = setStatus,
            onFilterChange = viewModel::clearSelection,
            selection = state.selection,
            onSelect = { entry, add ->
                if (add) viewModel.toggleSelection(entry.id) else viewModel.selectOnly(entry.id, null, byClick = true)
            },
            onMenu = { entry, action ->
                if (entry.id !in state.selection) viewModel.selectOnly(entry.id, null, byClick = true)
                when (action) {
                    GameAction.KEEP -> viewModel.setSelectedAvailableOffline(true)
                    GameAction.FREE -> confirmFree = true
                    GameAction.DETAILS -> viewModel.showInfoForSelection()
                    GameAction.TRASH -> viewModel.trashSelected()
                    GameAction.REVEAL -> Unit
                }
            }
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (confirmFree) {
        val repository = org.koin.compose.koinInject<com.drdisagree.teledrive.domain.repository.FileRepository>()
        FreeSpaceDialog(
            files = selected.filter { it.onPc },
            isAppCopy = { path -> repository.isAppCopy(path) },
            onConfirm = {
                confirmFree = false
                viewModel.freeUpSelected()
            },
            onDismiss = { confirmFree = false }
        )
    }
    info?.let { FileInfoSheet(file = it, onDismiss = viewModel::dismissInfo) }
}

enum class GameAction { REVEAL, KEEP, FREE, DETAILS, TRASH }

/** The table part, without view models, so tests can draw it. */
@Composable
internal fun SystemGamesBody(
    system: LibrarySystem,
    entries: List<LibraryEntry>,
    selection: Set<String>,
    onSelect: (LibraryEntry, Boolean) -> Unit,
    onMenu: (LibraryEntry, GameAction) -> Unit,
    initialFilter: GameFilter = GameFilter.ALL,
    loading: Boolean = false,
    onFilterChange: () -> Unit = {},
    setStatus: SetStatus? = null,
    initialMissing: Boolean = false
) {
    var missing by rememberSaveable(system.folderId) { mutableStateOf(initialMissing) }
    var region by rememberSaveable(system.folderId, setStatus?.set?.version) {
        mutableStateOf(setStatus?.set?.defaultRegion ?: SetRegion.ALL)
    }
    var filter by rememberSaveable(system.folderId) { mutableStateOf(initialFilter) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        GamesHeader(system)
        if (loading) {
            // still reading: say nothing rather than "empty"
        } else if (entries.isEmpty()) {
            EmptySystem(system)
        } else {
            val showMissing = missing && setStatus != null
            FilterTabs(
                entries, filter.takeUnless { showMissing },
                missing = setStatus?.missing(region)?.size,
                onMissing = {
                    onFilterChange()
                    missing = true
                }
            ) {
                // a selection must never act on games the filter hides
                if (it != filter || missing) onFilterChange()
                filter = it
                missing = false
            }
            if (showMissing && setStatus != null) {
                SetPanel(setStatus, region) { region = it }
            } else {
                GamesTable(entries.filter(filter::keeps), selection, onSelect, onMenu)
            }
        }
    }
}

@Composable
private fun GamesHeader(system: LibrarySystem) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 8.dp, height = 26.dp).background(SystemStyle.maker(system.id).color))
            Spacer(Modifier.width(12.dp))
            Text(system.name, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        val games = system.games
        Text(
            if (games != null) {
                pluralStringResource(Res.plurals.games_subtitle, games, Formatters.count(games), Formatters.bytes(system.bytes))
            } else {
                pluralStringResource(Res.plurals.games_subtitle_files, system.files, Formatters.count(system.files), Formatters.bytes(system.bytes))
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun EmptySystem(system: LibrarySystem) {
    val actions = LocalShellActions.current
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Outlined.CloudUpload, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(48.dp))
        Text(
            stringResource(Res.string.games_empty_title, system.name),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 12.dp)
        )
        Text(
            stringResource(Res.string.games_empty_hint, system.id),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
        )
        if (actions != null) {
            CommandButton(
                label = stringResource(Res.string.shell_send_games),
                icon = Icons.Outlined.CloudUpload,
                primary = true,
                onClick = { actions.sendGames(system.folderId) }
            )
        }
    }
}

@Composable
private fun FilterTabs(
    entries: List<LibraryEntry>,
    current: GameFilter?,
    missing: Int?,
    onMissing: () -> Unit,
    onPick: (GameFilter) -> Unit
) {
    val shown = GameFilter.entries.filter { f ->
        f == GameFilter.ALL || f == GameFilter.CLOUD_ONLY || f == GameFilter.ON_PC || f == GameFilter.PORTUGUESE ||
            entries.any(f::keeps)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        shown.forEach { f ->
            FilterTab("${filterLabel(f)} ${Formatters.count(entries.count(f::keeps))}", f == current) { onPick(f) }
        }
        if (missing != null) {
            FilterTab("${stringResource(Res.string.set_missing)} ${Formatters.count(missing)}", current == null, onMissing)
        }
    }
}

@Composable
private fun FilterTab(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .height(34.dp)
            .background(if (on) colors.inverseSurface else colors.surface)
            .border(1.dp, if (on) colors.inverseSurface else colors.outlineVariant)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = if (on) colors.inverseOnSurface else colors.onSurface,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1
        )
    }
}

@Composable
private fun filterLabel(f: GameFilter): String = when (f) {
    GameFilter.ALL -> stringResource(Res.string.games_filter_all)
    GameFilter.CLOUD_ONLY -> stringResource(Res.string.ficha_not_here)
    GameFilter.ON_PC -> stringResource(Res.string.overview_col_on_pc)
    GameFilter.PORTUGUESE -> stringResource(Res.string.overview_col_pt)
    GameFilter.SENDING -> stringResource(Res.string.games_filter_sending)
    GameFilter.ATTENTION -> stringResource(Res.string.games_filter_attention)
}

@Composable
private fun GamesTable(
    rows: List<LibraryEntry>,
    selection: Set<String>,
    onSelect: (LibraryEntry, Boolean) -> Unit,
    onMenu: (LibraryEntry, GameAction) -> Unit
) = androidx.compose.foundation.layout.BoxWithConstraints {
    // narrow windows drop the date, then the size, so the game's name always has room
    val showDate = maxWidth >= WIDE_TABLE
    val showSize = maxWidth >= MEDIUM_TABLE
    Column {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(34.dp).background(colors.surfaceContainer).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Head(stringResource(Res.string.games_col_name), Modifier.weight(1f))
        if (showSize) Head(stringResource(Res.string.ficha_size), Modifier.width(SIZE_COL), TextAlign.End)
        if (showDate) Head(stringResource(Res.string.games_col_date), Modifier.width(DATE_COL))
        Head(stringResource(Res.string.list_col_state), Modifier.width(STATE_COL))
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.id }) { entry ->
            GameRow(entry, entry.id in selection, onSelect, onMenu, showSize, showDate)
            HorizontalDivider(color = colors.surfaceContainerHigh)
        }
    }
    }
}

@Composable
private fun GameRow(
    entry: LibraryEntry,
    selected: Boolean,
    onSelect: (LibraryEntry, Boolean) -> Unit,
    onMenu: (LibraryEntry, GameAction) -> Unit,
    showSize: Boolean = true,
    showDate: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    // the pointer handler lives across selections: read the current ones, not the first
    val isSelected by androidx.compose.runtime.rememberUpdatedState(selected)
    val select by androidx.compose.runtime.rememberUpdatedState(onSelect)
    val drive = LocalLibraryDrive.current
    val ink = if (selected) colors.onPrimary else colors.onSurface
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(if (selected) colors.primary else Color.Transparent)
                .pointerInput(entry.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type != PointerEventType.Press) continue
                            if (event.buttons.isSecondaryPressed) {
                                if (!isSelected) select(entry, false)
                                menu = true
                            } else {
                                select(entry, event.keyboardModifiers.isCtrlPressed)
                            }
                        }
                    }
                }
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                entry.name.substringBeforeLast('.').ifEmpty { entry.name },
                color = ink,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (showSize) Text(
                Formatters.bytes(entry.size),
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                color = ink,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(SIZE_COL)
            )
            if (showDate) Text(
                if (entry.addedAt > 0) relativeDay(entry.addedAt) else "–",
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) ink else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(DATE_COL)
            )
            StateCell(entry.state, selected, Modifier.width(STATE_COL))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = AppButtonShape) {
            if (drive?.label != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.menu_reveal, drive.label.orEmpty())) },
                    onClick = { menu = false; drive.reveal("Biblioteca/roms/${entry.system}/${entry.path}") }
                )
            }
            if (entry.inCloud && !entry.onPc) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.menu_keep)) },
                    onClick = { menu = false; onMenu(entry, GameAction.KEEP) }
                )
            }
            if (entry.inCloud && entry.onPc) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.menu_free)) },
                    onClick = { menu = false; onMenu(entry, GameAction.FREE) }
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.menu_details)) },
                onClick = { menu = false; onMenu(entry, GameAction.DETAILS) }
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.menu_trash), color = colors.error) },
                onClick = { menu = false; onMenu(entry, GameAction.TRASH) }
            )
        }
    }
}

@Composable
internal fun StateCell(state: EntryState, selected: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val (text, color) = when (state) {
        EntryState.CLOUD_ONLY -> stringResource(Res.string.state_cloud_only) to colors.tertiary
        EntryState.ON_PC -> stringResource(Res.string.state_on_pc) to OK
        EntryState.SENDING -> stringResource(Res.string.state_sending) to colors.primary
        EntryState.WAITING -> stringResource(Res.string.state_waiting) to WARN
        EntryState.FAILED -> stringResource(Res.string.state_attention) to WARN
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(if (selected) colors.onPrimary else color))
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) colors.onPrimary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The proposal's confirmation: what each place has now and after. Only copies on this computer go;
 * the cloud and the BC-250's list keep the game.
 */
@Composable
internal fun FreeSpaceDialog(
    files: List<LibraryEntry>,
    isAppCopy: (String) -> Boolean = { true },
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    // the user's own files, sent from where they are, are never deleted: only forgotten
    val (copies, originals) = androidx.compose.runtime.remember(files) {
        files.partition { entry -> entry.localPath?.let(isAppCopy) != false }
    }
    val bytes = copies.sumOf { it.size }
    val kept = originals.sumOf { it.size }
    val inList = files.all { it.inList == true }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = AppButtonShape,
        title = { Text(stringResource(if (copies.isEmpty()) Res.string.free_unlink_title else Res.string.free_title)) },
        text = {
            Column {
                if (copies.isNotEmpty()) {
                    Text(
                        if (copies.size == 1) {
                            stringResource(Res.string.free_message, copies.first().name.substringBeforeLast('.'))
                        } else {
                            pluralStringResource(Res.plurals.free_message_many, copies.size, Formatters.count(copies.size))
                        }
                    )
                }
                if (originals.isNotEmpty()) {
                    Text(
                        pluralStringResource(Res.plurals.free_originals, originals.size, Formatters.count(originals.size)),
                        modifier = Modifier.padding(top = if (copies.isEmpty()) 0.dp else 8.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                val colors = MaterialTheme.colorScheme
                Column(Modifier.border(1.dp, colors.outlineVariant)) {
                    FreeRow(stringResource(Res.string.free_place), stringResource(Res.string.free_now), stringResource(Res.string.free_after), head = true)
                    val has = stringResource(Res.string.free_has)
                    FreeRow(stringResource(Res.string.free_cloud), has, has)
                    val list = stringResource(if (inList) Res.string.free_in_list else Res.string.free_not_in_list)
                    FreeRow("BC-250", list, list)
                    FreeRow(
                        stringResource(Res.string.free_this_pc),
                        Formatters.bytes(bytes + kept),
                        if (kept == 0L) stringResource(Res.string.free_free)
                        else stringResource(Res.string.free_still_used, Formatters.bytes(kept))
                    )
                }
            }
        },
        confirmButton = {
            CommandButton(
                label = stringResource(if (copies.isEmpty()) Res.string.free_unlink_confirm else Res.string.common_free_space),
                icon = null, primary = true, onClick = onConfirm
            )
        },
        dismissButton = {
            CommandButton(label = stringResource(Res.string.common_cancel), icon = null, onClick = onDismiss)
        }
    )
}

@Composable
private fun FreeRow(place: String, now: String, after: String, head: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (head) colors.surfaceContainer else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        val weight = if (head) FontWeight.SemiBold else FontWeight.Normal
        Text(place, Modifier.weight(1.2f), fontWeight = weight, style = MaterialTheme.typography.bodyMedium)
        Text(now, Modifier.weight(1f), fontWeight = weight, style = MaterialTheme.typography.bodyMedium)
        Text(after, Modifier.weight(1f), fontWeight = weight, style = MaterialTheme.typography.bodyMedium)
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

private val SIZE_COL = 84.dp
private val WIDE_TABLE = 620.dp
private val MEDIUM_TABLE = 470.dp
private val DATE_COL = 132.dp
private val STATE_COL = 150.dp
private val WARN: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn
private val OK: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.ok
