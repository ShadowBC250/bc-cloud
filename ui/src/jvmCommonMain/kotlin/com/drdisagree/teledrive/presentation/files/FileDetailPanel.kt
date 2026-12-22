package com.drdisagree.teledrive.presentation.files

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.VideogameAsset
import com.drdisagree.teledrive.resources.ficha_in_list
import com.drdisagree.teledrive.resources.ficha_not_in_list
import com.drdisagree.teledrive.resources.menu_reveal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drdisagree.teledrive.core.library.LibraryScanner
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.common.UiText
import com.drdisagree.teledrive.presentation.shell.CommandButton
import com.drdisagree.teledrive.presentation.shell.SelectionCommands
import com.drdisagree.teledrive.presentation.shell.SystemStyle
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.common_free_space
import com.drdisagree.teledrive.resources.ficha_cloud
import com.drdisagree.teledrive.resources.ficha_empty
import com.drdisagree.teledrive.resources.ficha_file
import com.drdisagree.teledrive.resources.ficha_language
import com.drdisagree.teledrive.resources.ficha_not_here
import com.drdisagree.teledrive.resources.ficha_other_language
import com.drdisagree.teledrive.resources.ficha_portuguese
import com.drdisagree.teledrive.resources.ficha_sending
import com.drdisagree.teledrive.resources.ficha_sent
import com.drdisagree.teledrive.resources.ficha_size
import com.drdisagree.teledrive.resources.ficha_this_pc
import com.drdisagree.teledrive.resources.ficha_where
import com.drdisagree.teledrive.resources.files_show_in_file_manager
import com.drdisagree.teledrive.resources.shell_keep
import org.jetbrains.compose.resources.stringResource

/**
 * The game's "ficha" beside the list in the wide window: what it is, where it is, and the two
 * actions that matter. Keep and free go through the screen's own selection commands, so the
 * confirmation and the rules (never free what is still uploading) stay in one place.
 */
@Composable
internal fun FileDetailPanel(
    file: DriveFile?,
    breadcrumbs: List<FolderCrumb>,
    entry: com.drdisagree.teledrive.presentation.library.LibraryEntry? = null,
    commands: SelectionCommands?,
    onReveal: ((String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .width(PANEL_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(18.dp)
    ) {
        val systemId = entry?.system ?: systemOf(breadcrumbs)
        if (file == null) {
            Text(
                stringResource(Res.string.ficha_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }
        SystemTile(systemId)
        Spacer(Modifier.height(14.dp))
        Text(
            file.name.substringBeforeLast('.').ifEmpty { file.name },
            fontSize = 20.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(12.dp))
        val path = breadcrumbs.joinToString("/") { (it.name as? UiText.Plain)?.value.orEmpty() }
        val portuguese = LibraryScanner.nameMeta(file.name, "$path/${file.name}").portuguese
        Fact(
            stringResource(Res.string.ficha_language),
            stringResource(if (portuguese) Res.string.ficha_portuguese else Res.string.ficha_other_language)
        )
        Fact(stringResource(Res.string.ficha_size), Formatters.bytes(file.sizeBytes))
        Fact(stringResource(Res.string.ficha_sent), Formatters.dateTime(file.addedAt))
        if (file.extension.isNotEmpty()) {
            Fact(stringResource(Res.string.ficha_file), ".${file.extension.lowercase()}")
        }
        Text(
            stringResource(Res.string.ficha_where),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
        )
        val here = file.isAvailableOffline || file.hasLocalCopy
        Place(
            if (file.hasRemoteCopy) Icons.Outlined.Cloud else Icons.Outlined.CloudUpload,
            stringResource(if (file.hasRemoteCopy) Res.string.ficha_cloud else Res.string.ficha_sending),
            MaterialTheme.colorScheme.tertiary
        )
        Place(
            if (here) Icons.Outlined.Computer else Icons.Outlined.OfflinePin,
            stringResource(if (here) Res.string.ficha_this_pc else Res.string.ficha_not_here),
            if (here) OK_GREEN else MaterialTheme.colorScheme.onSurfaceVariant
        )
        entry?.inList?.let { listed ->
            Place(
                Icons.Outlined.VideogameAsset,
                stringResource(if (listed) Res.string.ficha_in_list else Res.string.ficha_not_in_list),
                if (listed) OK_GREEN else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(16.dp))
        if (commands != null) {
            if (here) {
                CommandButton(
                    label = stringResource(Res.string.common_free_space),
                    icon = Icons.Outlined.Cloud,
                    onClick = commands.free,
                    dark = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                CommandButton(
                    label = stringResource(Res.string.shell_keep),
                    icon = Icons.Outlined.Computer,
                    onClick = commands.keep,
                    dark = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        val drive = com.drdisagree.teledrive.presentation.platform.LocalLibraryDrive.current
        val driveLabel = drive?.label
        if (entry != null && drive != null && driveLabel != null) {
            Spacer(Modifier.height(8.dp))
            CommandButton(
                label = stringResource(Res.string.menu_reveal, driveLabel),
                icon = Icons.Outlined.FolderOpen,
                onClick = { drive.reveal("Biblioteca/roms/${entry.system}/${entry.path}") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        val local = file.localPath
        if (onReveal != null && local != null) {
            Spacer(Modifier.height(8.dp))
            CommandButton(
                label = stringResource(Res.string.files_show_in_file_manager),
                icon = Icons.Outlined.FolderOpen,
                onClick = { onReveal(local) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Biblioteca/roms/<system>/... gives the system; anything else has none. */
private fun systemOf(breadcrumbs: List<FolderCrumb>): String? {
    val names = breadcrumbs.map { (it.name as? UiText.Plain)?.value }
    val roms = names.indexOfFirst { it.equals("roms", ignoreCase = true) }
    return if (roms >= 0) names.getOrNull(roms + 1) else null
}

@Composable
private fun SystemTile(systemId: String?) {
    val maker = systemId?.let(SystemStyle::maker)
    Box(
        Modifier
            .size(96.dp)
            .background(maker?.color ?: MaterialTheme.colorScheme.outline),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                SystemStyle.icon(SystemStyle.kind(systemId.orEmpty())),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(40.dp)
            )
            if (systemId != null) {
                Text(
                    systemId.uppercase(),
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(10.dp))
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun Place(icon: ImageVector, text: String, tint: Color) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

private val PANEL_WIDTH = 284.dp
private val OK_GREEN = Color(0xFF0C7A43)

/** Arquivos with the ficha on its right in the wide window; the list alone everywhere else. */
@Composable
internal fun FilesWithDetail(
    folderId: String? = null,
    pickUpload: Boolean = false,
    content: @Composable (FilesViewModel) -> Unit
) {
    val viewModel: FilesViewModel = org.koin.compose.viewmodel.koinViewModel()
    if (!com.drdisagree.teledrive.presentation.home.LocalFicharioWindow.current) {
        content(viewModel)
        return
    }
    val summary = org.koin.compose.koinInject<com.drdisagree.teledrive.presentation.library.LibrarySummarySource>()
    val loadedLibrary by summary.summaryState.collectAsStateWithLifecycle()
    val index = org.koin.compose.koinInject<com.drdisagree.teledrive.presentation.library.LibraryFileIndex>()
    val entries by index.entries.collectAsStateWithLifecycle(emptyList())
    val library = loadedLibrary
    if (folderId != null && library == null) {
        // not known yet whether this is a system: draw neither screen, so neither flashes or opens a picker
        Box(Modifier.fillMaxSize())
        return
    }
    val isSystem = folderId != null && library!!.systems.any { it.folderId == folderId }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selected by viewModel.selectedFile.collectAsStateWithLifecycle()
    val bridge = org.koin.compose.koinInject<com.drdisagree.teledrive.presentation.shell.SelectionBridge>()
    val commands by bridge.commands.collectAsStateWithLifecycle()
    val revealer = com.drdisagree.teledrive.presentation.platform.LocalFileRevealer.current
    // the ficha only shows where the list beside it still has room for names
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val showFicha = maxWidth >= FICHA_MIN_WIDTH
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (isSystem) {
                com.drdisagree.teledrive.presentation.library.SystemGamesScreen(folderId!!, viewModel, pickUpload)
            } else {
                content(viewModel)
            }
        }
        if (showFicha) {
            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            FileDetailPanel(
                file = selected,
                entry = selected?.let { f -> entries.firstOrNull { it.id == f.id } },
                breadcrumbs = state.breadcrumbs,
                commands = commands,
                onReveal = revealer?.let { r -> { path: String -> r.reveal(path); Unit } }
            )
        }
    }
    }
}

/** Below this, the list and the ficha side by side would leave the names no room. */
private val FICHA_MIN_WIDTH = 900.dp
