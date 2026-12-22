package com.drdisagree.teledrive.presentation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileSituation
import com.drdisagree.teledrive.domain.model.FileSortField
import com.drdisagree.teledrive.domain.model.SortDirection
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.files_col_date
import com.drdisagree.teledrive.resources.files_col_name
import com.drdisagree.teledrive.resources.files_col_size
import com.drdisagree.teledrive.resources.files_col_status
import com.drdisagree.teledrive.resources.situation_cloud_only
import com.drdisagree.teledrive.resources.situation_downloading
import com.drdisagree.teledrive.resources.situation_kept
import com.drdisagree.teledrive.resources.situation_on_computer
import com.drdisagree.teledrive.resources.situation_only_here
import com.drdisagree.teledrive.resources.situation_upload_failed
import com.drdisagree.teledrive.resources.situation_uploading
import org.jetbrains.compose.resources.stringResource

/** Widths shared by the header and the rows of the details list, so the columns line up. */
object DetailColumns {
    val size: Dp = 84.dp
    val date: Dp = 116.dp
    val status: Dp = 176.dp
    val gap: Dp = 12.dp
}

@Composable
fun FileSituation.label(): String = stringResource(
    when (this) {
        FileSituation.CLOUD_ONLY -> Res.string.situation_cloud_only
        FileSituation.ON_COMPUTER -> Res.string.situation_on_computer
        FileSituation.KEPT -> Res.string.situation_kept
        FileSituation.DOWNLOADING -> Res.string.situation_downloading
        FileSituation.UPLOADING -> Res.string.situation_uploading
        FileSituation.UPLOAD_FAILED -> Res.string.situation_upload_failed
        FileSituation.ONLY_HERE -> Res.string.situation_only_here
    }
)

/** Size, date and situation cells of a file row. */
@Composable
fun FileDetailCells(file: DriveFile) {
    DetailCell(Formatters.bytes(file.sizeBytes), DetailColumns.size)
    DetailCell(Formatters.date(file.modifiedAt), DetailColumns.date)
    DetailCell(FileSituation.of(file).label(), DetailColumns.status)
}

/** Size is empty for a folder; the situation shows only what is known without opening it. */
@Composable
fun FolderDetailCells(modifiedAt: Long, kept: Boolean) {
    DetailCell("", DetailColumns.size)
    DetailCell(Formatters.date(modifiedAt), DetailColumns.date)
    DetailCell(if (kept) FileSituation.KEPT.label() else "", DetailColumns.status)
}

@Composable
private fun DetailCell(text: String, width: Dp) {
    Spacer(Modifier.width(DetailColumns.gap))
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width)
    )
}

/**
 * Column titles for the details list. [leading] is the space the icon column takes, [trailing]
 * the room kept for the scroll bar. A click on a title sorts by it; a second click turns it over.
 */
@Composable
fun DetailsHeader(
    sortField: FileSortField,
    direction: SortDirection,
    leading: Dp,
    trailing: Dp,
    onSort: (FileSortField, SortDirection) -> Unit,
    modifier: Modifier = Modifier
) {
    fun click(field: FileSortField) {
        val next = if (sortField == field && direction == SortDirection.ASCENDING) {
            SortDirection.DESCENDING
        } else {
            SortDirection.ASCENDING
        }
        onSort(field, next)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = leading, end = trailing, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeaderTitle(
            text = stringResource(Res.string.files_col_name),
            field = FileSortField.NAME,
            sortField = sortField,
            direction = direction,
            modifier = Modifier.weight(1f),
            onClick = { click(FileSortField.NAME) }
        )
        Spacer(Modifier.width(DetailColumns.gap))
        HeaderTitle(
            text = stringResource(Res.string.files_col_size),
            field = FileSortField.SIZE,
            sortField = sortField,
            direction = direction,
            modifier = Modifier.width(DetailColumns.size),
            onClick = { click(FileSortField.SIZE) }
        )
        Spacer(Modifier.width(DetailColumns.gap))
        HeaderTitle(
            text = stringResource(Res.string.files_col_date),
            field = FileSortField.DATE_MODIFIED,
            sortField = sortField,
            direction = direction,
            modifier = Modifier.width(DetailColumns.date),
            onClick = { click(FileSortField.DATE_MODIFIED) }
        )
        Spacer(Modifier.width(DetailColumns.gap))
        HeaderTitle(
            text = stringResource(Res.string.files_col_status),
            field = FileSortField.BACKUP_STATUS,
            sortField = sortField,
            direction = direction,
            modifier = Modifier.width(DetailColumns.status),
            onClick = { click(FileSortField.BACKUP_STATUS) }
        )
    }
}

@Composable
private fun HeaderTitle(
    text: String,
    field: FileSortField,
    sortField: FileSortField,
    direction: SortDirection,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val active = sortField == field
    Row(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (active) {
            Icon(
                imageVector = if (direction == SortDirection.ASCENDING) {
                    Icons.Filled.ArrowUpward
                } else {
                    Icons.Filled.ArrowDownward
                },
                contentDescription = null,
                modifier = Modifier.width(16.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
