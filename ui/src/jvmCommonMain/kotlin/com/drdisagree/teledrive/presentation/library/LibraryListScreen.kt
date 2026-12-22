package com.drdisagree.teledrive.presentation.library

import com.drdisagree.teledrive.resources.list_cloud_only_hint
import com.drdisagree.teledrive.resources.list_on_pc_hint
import com.drdisagree.teledrive.resources.state_cloud_only
import com.drdisagree.teledrive.resources.shell_on_pc
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.drdisagree.teledrive.core.library.LibraryCatalogStatusHolder
import com.drdisagree.teledrive.core.library.LibraryWarning
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySummaryBuilder
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.home.libraryReasonTexts
import com.drdisagree.teledrive.presentation.navigation.Route
import com.drdisagree.teledrive.presentation.shell.LibraryView
import com.drdisagree.teledrive.presentation.shell.SystemStyle
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.ficha_size
import com.drdisagree.teledrive.resources.attention_open_system
import com.drdisagree.teledrive.resources.attention_locate
import com.drdisagree.teledrive.resources.attention_formats
import com.drdisagree.teledrive.resources.formats_title
import com.drdisagree.teledrive.resources.formats_unknown
import com.drdisagree.teledrive.resources.formats_intro
import com.drdisagree.teledrive.resources.library_catalog_close
import androidx.compose.runtime.setValue
import com.drdisagree.teledrive.resources.library_why_other
import com.drdisagree.teledrive.resources.list_attention_hint
import com.drdisagree.teledrive.resources.list_col_file
import com.drdisagree.teledrive.resources.list_col_reason
import com.drdisagree.teledrive.resources.list_col_state
import com.drdisagree.teledrive.resources.list_empty
import com.drdisagree.teledrive.resources.list_outside_hint
import com.drdisagree.teledrive.resources.list_portuguese_hint
import com.drdisagree.teledrive.resources.list_state_cloud
import com.drdisagree.teledrive.resources.list_state_waiting
import com.drdisagree.teledrive.resources.overview_col_system
import com.drdisagree.teledrive.resources.shell_attention
import com.drdisagree.teledrive.resources.shell_outside_cloud
import com.drdisagree.teledrive.resources.shell_portuguese
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

data class LibraryListState(
    val view: LibraryView = LibraryView.OUTSIDE_CLOUD,
    val entries: List<LibraryEntry> = emptyList(),
    val warnings: List<LibraryWarning> = emptyList(),
    /** System id (lowercase) to its folder, to open a row's system. */
    val folders: Map<String, String> = emptyMap(),
    val loaded: Boolean = false
)

class LibraryListViewModel(
    savedStateHandle: SavedStateHandle,
    index: LibraryFileIndex,
    summary: LibrarySummarySource,
    status: LibraryCatalogStatusHolder
) : ViewModel() {

    private val view = runCatching {
        LibraryView.valueOf(savedStateHandle.toRoute<Route.LibraryList>().view)
    }.getOrDefault(LibraryView.OUTSIDE_CLOUD)

    val state: StateFlow<LibraryListState> =
        combine(index.entries, summary.summary, status.status) { all, library: LibrarySummary, catalog ->
            LibraryListState(
                view = view,
                entries = when (view) {
                    LibraryView.OUTSIDE_CLOUD -> all.filter { !it.inCloud }
                    LibraryView.PORTUGUESE -> all.filter { it.portuguese }
                    LibraryView.CLOUD_ONLY -> all.filter { it.state == EntryState.CLOUD_ONLY }
                    LibraryView.ON_PC -> all.filter { it.onPc }
                    LibraryView.ATTENTION -> emptyList()
                },
                warnings = catalog.warnings,
                folders = library.systems.associate { it.id.lowercase() to it.folderId },
                loaded = true
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryListState(view))
}

/** "Fora da nuvem", "Em português" and "Precisam de atenção": one table over the whole library. */
@Composable
fun LibraryListScreen(
    onOpenFolder: (String) -> Unit,
    viewModel: LibraryListViewModel = koinViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LibraryListContent(state, onOpenFolder)
}

@Composable
internal fun LibraryListContent(state: LibraryListState, onOpenFolder: (String) -> Unit) {
    var formatsFor by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val drive = com.drdisagree.teledrive.presentation.platform.LocalLibraryDrive.current
    formatsFor?.let { system -> FormatsDialog(system) { formatsFor = null } }
    val colors = MaterialTheme.colorScheme
    val attention = state.view == LibraryView.ATTENTION
    val count = if (attention) state.warnings.size else state.entries.size
    Column(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp)) {
            Text(
                "${title(state.view)}, ${Formatters.count(count)}",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface
            )
            Text(
                stringResource(
                    when (state.view) {
                        LibraryView.OUTSIDE_CLOUD -> Res.string.list_outside_hint
                        LibraryView.PORTUGUESE -> Res.string.list_portuguese_hint
                        LibraryView.ATTENTION -> Res.string.list_attention_hint
                        LibraryView.CLOUD_ONLY -> Res.string.list_cloud_only_hint
                        LibraryView.ON_PC -> Res.string.list_on_pc_hint
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        HeaderRow(attention)
        if (state.loaded && count == 0) {
            Text(
                stringResource(Res.string.list_empty),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(20.dp)
            )
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (attention) {
                items(state.warnings) { warning ->
                    val folder = systemOfWarning(warning.subject)?.let { state.folders[it] }
                    val system = systemOfWarning(warning.subject)
                    val reasons = warning.reason.split(",")
                    // only a real file path can be shown; game ids and system names cannot
                    val filePath = warning.subject.takeIf { it.startsWith("roms/") && it.count { c -> c == '/' } >= 2 }
                    WarningRow(
                        warning,
                        onOpen = folder?.let { { onOpenFolder(it) } },
                        onLocate = if (filePath != null && drive?.label != null) {
                            { drive.reveal("Biblioteca/$filePath") }
                        } else null,
                        onFormats = if (system != null && reasons.any { it in FORMAT_REASONS }) {
                            { formatsFor = system }
                        } else null
                    )
                }
            } else {
                items(state.entries, key = { it.system + "/" + it.path }) { entry ->
                    EntryRow(entry) { state.folders[entry.system.lowercase()]?.let(onOpenFolder) }
                }
            }
        }
    }
}

@Composable
private fun title(view: LibraryView): String = stringResource(
    when (view) {
        LibraryView.OUTSIDE_CLOUD -> Res.string.shell_outside_cloud
        LibraryView.PORTUGUESE -> Res.string.shell_portuguese
        LibraryView.ATTENTION -> Res.string.shell_attention
        LibraryView.CLOUD_ONLY -> Res.string.state_cloud_only
        LibraryView.ON_PC -> Res.string.shell_on_pc
    }
)

@Composable
private fun HeaderRow(attention: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (attention) {
            Head(stringResource(Res.string.list_col_file), Modifier.weight(1f))
            Head(stringResource(Res.string.list_col_reason), Modifier.weight(1f))
        } else {
            Head(stringResource(Res.string.overview_col_system), Modifier.width(SYSTEM_COL))
            Head(stringResource(Res.string.list_col_file), Modifier.weight(1f))
            Head(stringResource(Res.string.ficha_size), Modifier.width(SIZE_COL), TextAlign.End)
            Head(stringResource(Res.string.list_col_state), Modifier.width(STATE_COL))
        }
    }
}

@Composable
private fun Head(text: String, modifier: Modifier, align: TextAlign = TextAlign.Start) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = align,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun EntryRow(entry: LibraryEntry, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.width(SYSTEM_COL), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 6.dp, height = 18.dp).background(SystemStyle.maker(entry.system).color))
                Text(
                    LibrarySummaryBuilder.displayName(entry.system),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
            Text(
                entry.path,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                Formatters.bytes(entry.size),
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(SIZE_COL)
            )
            StateCell(entry.state, selected = false, modifier = Modifier.width(STATE_COL))
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}

@Composable
private fun WarningRow(
    warning: LibraryWarning,
    onOpen: (() -> Unit)?,
    onLocate: (() -> Unit)? = null,
    onFormats: (() -> Unit)? = null
) {
    val reasons = libraryReasonTexts()
    val other = stringResource(Res.string.library_why_other)
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                warning.subject,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                warning.reason.split(",").joinToString("; ") { reasons[it] ?: other },
                style = MaterialTheme.typography.bodyMedium,
                color = WAITING,
                modifier = Modifier.weight(1f)
            )
            if (onLocate != null) {
                com.drdisagree.teledrive.presentation.shell.CommandButton(
                    label = stringResource(Res.string.attention_locate),
                    icon = null,
                    onClick = onLocate
                )
            }
            if (onFormats != null) {
                com.drdisagree.teledrive.presentation.shell.CommandButton(
                    label = stringResource(Res.string.attention_formats),
                    icon = null,
                    onClick = onFormats
                )
            }
            if (onOpen != null) {
                com.drdisagree.teledrive.presentation.shell.CommandButton(
                    label = stringResource(Res.string.attention_open_system),
                    icon = null,
                    onClick = onOpen
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}

private val SYSTEM_COL = 150.dp
private val SIZE_COL = 90.dp
private val STATE_COL = 140.dp
private val WAITING: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn

/** Warnings name "roms/<system>/...", a system, or a game id; the system's folder is opened when known. */
internal fun systemOfWarning(subject: String): String? {
    val parts = subject.split('/')
    return (if (parts.firstOrNull() == "roms") parts.getOrNull(1) else parts.firstOrNull())?.lowercase()
}

/** Reasons a list of accepted formats answers. */
private val FORMAT_REASONS = setOf("extensao_estranha", "sistema_desconhecido", "disco_solto")

/** Accepted file types of one system, from the system table the list uses; or why there are none. */
@Composable
internal fun FormatsDialog(system: String, onDismiss: () -> Unit) {
    val known = com.drdisagree.teledrive.core.library.LibrarySystems.byCode[system.lowercase()]
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        shape = com.drdisagree.teledrive.presentation.theme.AppButtonShape,
        title = { Text(stringResource(Res.string.formats_title, known?.name ?: system)) },
        text = {
            if (known == null || known.extensions.isEmpty()) {
                Text(stringResource(Res.string.formats_unknown, system))
            } else {
                Column {
                    Text(stringResource(Res.string.formats_intro))
                    Text(
                        known.extensions.sorted().joinToString("  ") { ".$it" },
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }
        },
        confirmButton = {
            com.drdisagree.teledrive.presentation.shell.CommandButton(
                label = stringResource(Res.string.library_catalog_close),
                icon = null,
                onClick = onDismiss
            )
        }
    )
}
