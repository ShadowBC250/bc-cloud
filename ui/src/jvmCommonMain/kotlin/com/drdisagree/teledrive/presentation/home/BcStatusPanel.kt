package com.drdisagree.teledrive.presentation.home

import com.drdisagree.teledrive.resources.bc_listed
import com.drdisagree.teledrive.resources.bc_new_appear
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.library.LibraryCatalogStatus
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.library.LibraryFileIndex
import com.drdisagree.teledrive.presentation.library.LibraryIndexCounts
import com.drdisagree.teledrive.presentation.library.LibrarySummarySource
import com.drdisagree.teledrive.presentation.shell.SpeedHistory
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.bc_games
import com.drdisagree.teledrive.resources.bc_no_list
import com.drdisagree.teledrive.resources.bc_note
import com.drdisagree.teledrive.resources.bc_ok
import com.drdisagree.teledrive.resources.bc_sent_at
import com.drdisagree.teledrive.resources.bc_updating
import com.drdisagree.teledrive.resources.bc_waiting
import com.drdisagree.teledrive.resources.speed_idle
import com.drdisagree.teledrive.resources.speed_now
import com.drdisagree.teledrive.resources.speed_title
import com.drdisagree.teledrive.resources.day_today
import com.drdisagree.teledrive.resources.day_yesterday
import com.drdisagree.teledrive.resources.week_title
import com.drdisagree.teledrive.resources.attention_see_all
import com.drdisagree.teledrive.resources.shell_attention
import com.drdisagree.teledrive.resources.library_why_other
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * What the BC-250 can see, told from the list it reads (Biblioteca/catalogo.json): the console sends
 * nothing back, so this never claims it received anything, only what is waiting for it in the cloud.
 */
data class BcStatus(
    /** Games in the list; null while there is no list in the cloud. */
    val listGames: Int?,
    val listTime: Long?,
    val updating: Boolean,
    /** Files of the library the list does not have yet: not sent, or sent after it was written. */
    val waiting: Int,
    val listed: Int? = null,
    val total: Int = 0
) {
    companion object {
        /**
         * The card shows whenever the list exists in the cloud, even with automatic writing off (then
         * it gives the games and the time of the last list), and while writing is on with no list yet.
         */
        fun shown(
            library: LibrarySummary,
            counts: LibraryIndexCounts,
            status: LibraryCatalogStatus,
            listTime: Long?
        ): BcStatus? = if (listTime != null || status.enabled) of(library, counts, status, listTime) else null

        fun of(
            library: LibrarySummary,
            counts: LibraryIndexCounts,
            status: LibraryCatalogStatus,
            listTime: Long?
        ): BcStatus = BcStatus(
            listGames = listTime?.let { library.systems.mapNotNull { it.games }.takeIf { it.isNotEmpty() }?.sum() },
            listTime = listTime,
            updating = status.updating,
            waiting = counts.outsideCloudTotal + status.pending,
            listed = counts.listed,
            total = counts.total
        )
    }
}

/** [LibraryOverview] fed from the live library, for the wide window's Início. */
@Composable
internal fun LiveLibraryOverview(
    library: LibrarySummary,
    connection: ConnectionStatus?,
    offline: Boolean,
    catalogStatus: LibraryCatalogStatus,
    recentFiles: List<com.drdisagree.teledrive.domain.model.DriveFile>,
    onOpenFolder: (String) -> Unit
) {
    val index = koinInject<LibraryFileIndex>()
    val source = koinInject<LibrarySummarySource>()
    val history = koinInject<SpeedHistory>()
    val counts = index.counts.collectAsStateWithLifecycle().value ?: LibraryIndexCounts()
    val listTime by source.catalogTime.collectAsStateWithLifecycle(null)
    val speed by history.samples.collectAsStateWithLifecycle()
    val scan = koinInject<com.drdisagree.teledrive.presentation.library.CollectionScan>()
    val collection by scan.state.collectAsStateWithLifecycle()
    val folderPicker = com.drdisagree.teledrive.presentation.platform.LocalFolderPicker.current
    LibraryOverview(
        library = library,
        connection = connection,
        offline = offline,
        catalogStatus = catalogStatus,
        recentFiles = recentFiles,
        onOpenFolder = onOpenFolder,
        counts = counts,
        bc = BcStatus.shown(library, counts, catalogStatus, listTime),
        speed = speed,
        collection = collection,
        onChooseCollection = {
            folderPicker.pick { result ->
                if (result is com.drdisagree.teledrive.presentation.platform.PickResult.Picked) scan.choose(result.path)
            }
        },
        onRecount = scan::recount
    )
}

@Composable
internal fun BcCard(bc: BcStatus) {
    val colors = MaterialTheme.colorScheme
    val (icon, tint, headline) = when {
        bc.listTime == null -> Triple(Icons.Outlined.VideogameAsset, colors.outline, stringResource(Res.string.bc_no_list))
        bc.updating -> Triple(Icons.Outlined.Sync, colors.tertiary, stringResource(Res.string.bc_updating))
        bc.waiting > 0 -> Triple(
            Icons.Outlined.HourglassTop, WARN,
            pluralStringResource(Res.plurals.bc_waiting, bc.waiting, Formatters.count(bc.waiting))
        )
        else -> Triple(Icons.Outlined.CheckCircle, OK, stringResource(Res.string.bc_ok))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant)
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text("BC-250", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Text(headline, fontWeight = FontWeight.Bold, color = colors.onSurface, style = MaterialTheme.typography.bodyLarge)
            if (bc.listGames != null && bc.listTime != null) {
                Text(
                    pluralStringResource(Res.plurals.bc_games, bc.listGames, Formatters.count(bc.listGames)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Text(
                    stringResource(Res.string.bc_sent_at, relativeDay(bc.listTime)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            if (bc.listed != null && bc.total > 0 && bc.listed < bc.total) {
                Text(
                    stringResource(Res.string.bc_listed, Formatters.count(bc.listed), Formatters.count(bc.total)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    modifier = Modifier.padding(top = 2.dp)
                )
                androidx.compose.foundation.layout.Box(
                    Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).background(colors.surfaceContainerHigh)
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth(bc.listed.toFloat() / bc.total).height(6.dp).background(colors.tertiary)
                    )
                }
            }
            if (bc.updating || bc.waiting > 0) {
                Text(
                    stringResource(Res.string.bc_new_appear),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Text(
                stringResource(Res.string.bc_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/**
 * Transfer speed of the last minutes: one series, so no legend; the peak is the only axis label, and
 * the current speed is written out, so the line is never the only way to read it.
 */
@Composable
internal fun SpeedChart(samples: List<Long>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val peak = samples.maxOrNull() ?: 0L
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(stringResource(Res.string.speed_title), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        if (peak <= 0L) {
            Text(
                stringResource(Res.string.speed_idle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                modifier = Modifier.padding(top = 4.dp)
            )
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.speed_now, mbps(samples.last())),
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            Text(mbps(peak), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        val line = colors.primary
        val grid = colors.outlineVariant
        Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            // The x axis grows with the history (at least a minute), so a fresh start is not a sliver.
            val n = samples.size.coerceAtLeast(MIN_POINTS)
            val step = size.width / (n - 1)
            val start = n - samples.size
            fun point(i: Int, v: Long) = Offset((start + i) * step, size.height - size.height * (v.toFloat() / peak))
            drawLine(grid, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f)
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
            val stroke = Path()
            val area = Path()
            samples.forEachIndexed { i, v ->
                val p = point(i, v)
                if (i == 0) {
                    stroke.moveTo(p.x, p.y); area.moveTo(p.x, size.height); area.lineTo(p.x, p.y)
                } else {
                    stroke.lineTo(p.x, p.y); area.lineTo(p.x, p.y)
                }
            }
            area.lineTo(size.width, size.height)
            area.close()
            drawPath(area, line.copy(alpha = 0.12f))
            drawPath(stroke, line, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

/** "hoje, 14:31", "ontem, 09:02" or the full date. */
@Composable
internal fun relativeDay(epochMillis: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val at = java.time.Instant.ofEpochMilli(epochMillis).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val time = String.format("%02d:%02d", at.hour, at.minute)
    return when (at.toLocalDate()) {
        today -> stringResource(Res.string.day_today, time)
        today.minusDays(1) -> stringResource(Res.string.day_yesterday, time)
        else -> Formatters.dateTime(epochMillis)
    }
}

/** Files that reached the cloud on each of the last 7 days: one bar per day, the count above it. */
@Composable
internal fun WeekBars(week: List<Pair<Long, Int>>) {
    if (week.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val peak = week.maxOf { it.second }.coerceAtLeast(1)
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(stringResource(Res.string.week_title), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(WEEK_HEIGHT), verticalAlignment = Alignment.Bottom) {
            week.forEachIndexed { i, (day, count) ->
                Column(
                    Modifier.weight(1f).padding(horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        Formatters.count(count),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = colors.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.wrapContentWidth(unbounded = true)
                    )
                    Spacer(Modifier.height(2.dp))
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxWidth()
                            .height((BAR_MAX * (count.toFloat() / peak)).coerceAtLeast(if (count > 0) 3.dp else 1.dp))
                            .background(if (i == week.lastIndex) colors.primary else colors.primary.copy(alpha = 0.35f))
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        Formatters.weekday(day),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** The first warnings of the game list, and the way to all of them. */
@Composable
internal fun AttentionCard(warnings: List<com.drdisagree.teledrive.core.library.LibraryWarning>) {
    val colors = MaterialTheme.colorScheme
    val reasons = libraryReasonTexts()
    val other = stringResource(Res.string.library_why_other)
    val actions = com.drdisagree.teledrive.presentation.shell.LocalShellActions.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(stringResource(Res.string.shell_attention), style = MaterialTheme.typography.labelLarge, color = WARN)
        warnings.take(3).forEach { w ->
            Text(
                w.subject.removePrefix("roms/").substringAfter('/').ifEmpty { w.subject },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                w.reason.split(",").joinToString("; ") { reasons[it] ?: other },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (actions != null) {
            Text(
                pluralStringResource(Res.plurals.attention_see_all, warnings.size, Formatters.count(warnings.size)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        actions.openView(com.drdisagree.teledrive.presentation.shell.LibraryView.ATTENTION)
                    }
            )
        }
    }
}

private val WEEK_HEIGHT = 92.dp
private const val MIN_POINTS = 30
private val BAR_MAX = 52.dp

private fun mbps(bytesPerSecond: Long): String =
    "${Formatters.decimal1(bytesPerSecond / 1_000_000.0)} MB/s"

private val CHART_HEIGHT = 84.dp
private val WARN: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn
private val OK: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.ok
