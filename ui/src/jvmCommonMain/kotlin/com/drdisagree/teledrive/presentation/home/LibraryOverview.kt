package com.drdisagree.teledrive.presentation.home

import com.drdisagree.teledrive.presentation.shell.CommandButton
import com.drdisagree.teledrive.presentation.shell.LocalShellActions
import com.drdisagree.teledrive.resources.overview_choose_to_send
import com.drdisagree.teledrive.resources.overview_col_last
import com.drdisagree.teledrive.resources.overview_col_on_pc
import com.drdisagree.teledrive.resources.overview_games_share
import com.drdisagree.teledrive.resources.overview_more_hint
import com.drdisagree.teledrive.resources.overview_more_title
import androidx.compose.ui.graphics.Color
import com.drdisagree.teledrive.presentation.library.LibraryIndexCounts
import com.drdisagree.teledrive.resources.overview_col_pt
import com.drdisagree.teledrive.resources.overview_sending
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drdisagree.teledrive.core.library.LibraryCatalogStatus
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.components.ConnectionDot
import com.drdisagree.teledrive.presentation.shell.SystemStyle
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.home_section_recent
import com.drdisagree.teledrive.resources.home_status_connected
import com.drdisagree.teledrive.resources.overview_catalog
import com.drdisagree.teledrive.resources.overview_col_games
import com.drdisagree.teledrive.resources.overview_col_space
import com.drdisagree.teledrive.resources.overview_col_system
import com.drdisagree.teledrive.resources.overview_connection
import com.drdisagree.teledrive.resources.overview_empty
import com.drdisagree.teledrive.resources.overview_share
import com.drdisagree.teledrive.resources.overview_title
import com.drdisagree.teledrive.resources.overview_files_outside_list
import com.drdisagree.teledrive.resources.overview_files_cell
import com.drdisagree.teledrive.resources.overview_today
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** True inside the wide "Fichário" window, where Início becomes the library table. */
val LocalFicharioWindow = compositionLocalOf { false }

/**
 * Início in the wide window: every system as a table row (games, files, space) and, on the right,
 * what is happening today. Reuses the Home data; no new numbers are made up here.
 */
@Composable
internal fun LibraryOverview(
    library: LibrarySummary,
    connection: ConnectionStatus?,
    offline: Boolean,
    catalogStatus: LibraryCatalogStatus,
    recentFiles: List<DriveFile>,
    onOpenFolder: (String) -> Unit,
    counts: LibraryIndexCounts = LibraryIndexCounts(),
    bc: BcStatus? = null,
    speed: List<Long> = emptyList(),
    collection: com.drdisagree.teledrive.presentation.library.CollectionState =
        com.drdisagree.teledrive.presentation.library.CollectionState.NotSet,
    onChooseCollection: () -> Unit = {},
    onRecount: () -> Unit = {}
) {
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
        ) {
            OverviewHeader(library)
            SystemTable(library, counts, onOpenFolder, Modifier.weight(1f), collection, onChooseCollection, onRecount)
        }
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant)
        )
        TodayPanel(connection, offline, catalogStatus, recentFiles, bc, speed, counts.week)
    }
}

@Composable
private fun OverviewHeader(library: LibrarySummary) {
    // games come from the list; systems the list does not have yet are counted in files, and said so
    // (before the list is read at all, files stand for games instead of a false "0 jogos")
    val listRead = library.systems.any { it.games != null }
    val games = library.systems.sumOf { it.games ?: if (listRead) 0 else it.files }
    val looseFiles = if (listRead) library.systems.filter { it.games == null }.sumOf { it.files } else 0
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp)) {
        Text(
            pluralStringResource(
                Res.plurals.overview_title, games, Formatters.count(games),
                Formatters.bytes(library.cloudBytes)
            ),
            fontSize = 28.sp,
            lineHeight = 32.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (looseFiles > 0) {
            Text(
                pluralStringResource(Res.plurals.overview_files_outside_list, looseFiles, Formatters.count(looseFiles)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        val biggest = library.systems.maxByOrNull { it.bytes }
        if (biggest != null && library.totalBytes > 0) {
            Text(
                stringResource(
                    Res.string.overview_share, biggest.name,
                    Formatters.percent(biggest.bytes.toFloat() / library.totalBytes)
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        val top = library.systems.sortedByDescending { it.games ?: it.files }.take(2)
        val topGames = top.sumOf { it.games ?: it.files }
        if (top.size == 2 && games > 0 && library.systems.size > 2) {
            Text(
                stringResource(
                    Res.string.overview_games_share, top[0].name, top[1].name,
                    Formatters.percent(topGames.toFloat() / games)
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SystemTable(
    library: LibrarySummary,
    counts: LibraryIndexCounts,
    onOpenFolder: (String) -> Unit,
    modifier: Modifier,
    collection: com.drdisagree.teledrive.presentation.library.CollectionState,
    onChooseCollection: () -> Unit,
    onRecount: () -> Unit
) {
    val widest = library.systems.maxOfOrNull { it.bytes }?.coerceAtLeast(1) ?: 1
    val rows = library.systems.sortedWith(
        compareBy<LibrarySystem> { SystemStyle.maker(it.id).ordinal }.thenBy { it.name.lowercase() }
    )
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeaderCell(stringResource(Res.string.overview_col_system), Modifier.weight(1f).padding(start = 20.dp))
            HeaderCell(stringResource(Res.string.overview_col_games), Modifier.width(NUMBER_WIDTH), end = true)
            HeaderCell(stringResource(Res.string.overview_col_pt), Modifier.width(NUMBER_WIDTH), end = true)
            HeaderCell(stringResource(Res.string.overview_col_space), Modifier.width(SPACE_WIDTH).padding(start = 18.dp))
            HeaderCell(stringResource(Res.string.overview_col_on_pc), Modifier.width(NUMBER_WIDTH), end = true)
            HeaderCell(stringResource(Res.string.overview_col_last), Modifier.width(LAST_WIDTH).padding(start = 18.dp))
        }
        if (rows.isEmpty()) {
            Text(
                stringResource(Res.string.overview_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp)
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(rows, key = { it.folderId }) { system ->
                SystemRow(
                    system, widest,
                    portuguese = counts.portuguese[system.id.lowercase()] ?: 0,
                    onPc = counts.onPc[system.id.lowercase()] ?: 0,
                    sending = counts.sending[system.id.lowercase()] ?: 0,
                    lastSent = counts.lastSent[system.id.lowercase()]
                ) { onOpenFolder(system.folderId) }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            }
            item(key = "more") { MoreSystemsRow(collection, library, onChooseCollection, onRecount) }
        }
    }
}

@Composable
private fun SystemRow(system: LibrarySystem, widest: Long, portuguese: Int, onPc: Int, sending: Int, lastSent: Long?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .weight(1f)
                .padding(start = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(width = 8.dp, height = 20.dp)
                    .background(SystemStyle.maker(system.id).color)
            )
            Spacer(Modifier.width(10.dp))
            Icon(
                SystemStyle.icon(SystemStyle.kind(system.id)),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                system.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                // two lines rather than a cut: "Capcom CPS-2" and "Capcom CPS-3" must stay apart
                maxLines = 2,
                lineHeight = 18.sp,
                overflow = TextOverflow.Ellipsis
            )
        }
        NumberCell(system.games?.let(Formatters::count) ?: stringResource(Res.string.overview_files_cell, Formatters.count(system.files)))
        NumberCell(Formatters.count(portuguese))
        Row(
            Modifier
                .width(SPACE_WIDTH)
                .padding(start = 18.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .width(BAR_MAX * (system.bytes.toFloat() / widest))
                    .height(12.dp)
                    .background(MaterialTheme.colorScheme.onSurface)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                Formatters.bytes(system.bytes),
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        NumberCell(Formatters.count(onPc))
        Text(
            when {
                sending > 0 -> pluralStringResource(Res.plurals.overview_sending, sending, Formatters.count(sending))
                lastSent != null -> relativeDay(lastSent)
                else -> "–"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (sending > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (sending > 0) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(LAST_WIDTH).padding(start = 18.dp, end = 12.dp)
        )
    }
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier, end: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = if (end) TextAlign.End else TextAlign.Start,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun RowScope.NumberCell(text: String, modifier: Modifier = Modifier.width(NUMBER_WIDTH), color: Color? = null) {
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        fontSize = 14.sp,
        color = color ?: MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun TodayPanel(
    connection: ConnectionStatus?,
    offline: Boolean,
    catalogStatus: LibraryCatalogStatus,
    recentFiles: List<DriveFile>,
    bc: BcStatus?,
    speed: List<Long>,
    week: List<Pair<Long, Int>>
) {
    Column(
        Modifier
            .width(PANEL_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(Res.string.overview_today),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (bc != null) BcCard(bc)
        SpeedChart(speed)
        WeekBars(week)
        if (catalogStatus.warnings.isNotEmpty()) AttentionCard(catalogStatus.warnings)
        PanelCard(stringResource(Res.string.overview_connection)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (connection != null) {
                    ConnectionDot(status = connection.indicator)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    stringResource(connection?.labelRes ?: Res.string.home_status_connected),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (offline) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (catalogStatus.enabled) {
            PanelCard(stringResource(Res.string.overview_catalog)) {
                CatalogStatusLine(catalogStatus, inset = 0.dp)
            }
        }
        if (recentFiles.isNotEmpty()) {
            Text(
                stringResource(Res.string.home_section_recent),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 6.dp)
            )
            recentFiles.take(RECENT_SHOWN).forEach { file ->
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        Formatters.bytes(file.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        content()
    }
}

private val NUMBER_WIDTH: Dp = 60.dp
private val LAST_WIDTH: Dp = 134.dp
private val SPACE_WIDTH: Dp = 166.dp
private val BAR_MAX: Dp = 56.dp
private val WARN: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn
private val PANEL_WIDTH: Dp = 284.dp
private const val RECENT_SHOWN = 6
