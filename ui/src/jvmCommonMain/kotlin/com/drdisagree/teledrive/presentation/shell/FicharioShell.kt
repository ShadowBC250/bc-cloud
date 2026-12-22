package com.drdisagree.teledrive.presentation.shell

import androidx.compose.foundation.layout.BoxWithConstraints
import com.drdisagree.teledrive.resources.state_cloud_only
import com.drdisagree.teledrive.resources.offline_title
import com.drdisagree.teledrive.resources.offline_since
import com.drdisagree.teledrive.resources.offline_retry
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.collapse
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.WarningAmber
import org.jetbrains.compose.resources.pluralStringResource
import com.drdisagree.teledrive.resources.shell_on_pc
import com.drdisagree.teledrive.resources.collection_favorites_title
import com.drdisagree.teledrive.resources.common_free_space
import com.drdisagree.teledrive.resources.shell_attention
import com.drdisagree.teledrive.resources.shell_close_transfers
import com.drdisagree.teledrive.resources.shell_keep
import com.drdisagree.teledrive.resources.shell_outside_cloud
import com.drdisagree.teledrive.resources.shell_portuguese
import com.drdisagree.teledrive.resources.shell_selected
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.common.Formatters
import org.jetbrains.compose.resources.stringResource
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.home_active_transfers
import com.drdisagree.teledrive.resources.nav_files
import com.drdisagree.teledrive.resources.nav_gallery
import com.drdisagree.teledrive.resources.nav_settings
import com.drdisagree.teledrive.resources.shell_all_library
import com.drdisagree.teledrive.resources.shell_eta
import com.drdisagree.teledrive.resources.shell_library_empty
import com.drdisagree.teledrive.resources.shell_maker_other
import com.drdisagree.teledrive.resources.shell_maker_arcade
import com.drdisagree.teledrive.resources.shell_open_drive
import com.drdisagree.teledrive.resources.shell_open_transfers
import com.drdisagree.teledrive.resources.shell_progress
import com.drdisagree.teledrive.resources.shell_search
import com.drdisagree.teledrive.resources.shell_send_games
import com.drdisagree.teledrive.resources.transfers_no_transfers
import com.drdisagree.teledrive.resources.trash

/** Where the window is, so the tree can mark it. */
enum class ShellPlace { LIBRARY, SYSTEM, VIEW, FAVORITES, ON_PC, FILES, GALLERY, TRASH, SETTINGS, TRANSFERS, OTHER }

/** Lists of the whole library the tree opens. */
enum class LibraryView { ATTENTION, OUTSIDE_CLOUD, PORTUGUESE, CLOUD_ONLY, ON_PC }

/** Counts beside the library's lists in the tree. */
data class ShellViews(
    val attention: Int = 0,
    val outsideCloud: Int = 0,
    val portuguese: Int = 0,
    val cloudOnly: Int = 0,
    val onPc: Int = 0
)

/** Sum of what is moving now, for the strip at the bottom. */
data class ShellTransfers(
    val count: Int = 0,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val bytesPerSecond: Long = 0,
    val etaSeconds: Long? = null
) {
    val fraction: Float get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * The "Fichário" window: command strip on top, system tree on the left, the current screen in the
 * middle and the transfers strip at the bottom. Stateless, so it can be drawn in tests.
 */
@Composable
fun FicharioShell(
    library: LibrarySummary,
    transfers: ShellTransfers,
    place: ShellPlace,
    selectedFolderId: String?,
    driveLabel: String?,
    onLibrary: () -> Unit,
    onSystem: (String) -> Unit,
    onFiles: () -> Unit,
    onGallery: () -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
    onTransfers: () -> Unit,
    onSendGames: () -> Unit,
    onOpenDrive: () -> Unit,
    onSearch: () -> Unit,
    selection: SelectionCommands? = null,
    views: ShellViews = ShellViews(),
    selectedView: LibraryView? = null,
    onView: (LibraryView) -> Unit = {},
    onFavorites: () -> Unit = {},
    onOnPc: () -> Unit = {},
    transfersPanel: (@Composable () -> Unit)? = null,
    offlineSince: Long? = null,
    onRetryConnection: () -> Unit = {},
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.outlineVariant),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        CommandStrip(driveLabel, selection, onSendGames, onOpenDrive, onSearch)
        if (offlineSince != null) OfflineBanner(offlineSince, onRetryConnection)
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            SystemTree(
                library = library,
                place = place,
                selectedFolderId = selectedFolderId,
                onLibrary = onLibrary,
                onSystem = onSystem,
                onFiles = onFiles,
                onGallery = onGallery,
                onTrash = onTrash,
                onSettings = onSettings,
                views = views,
                selectedView = selectedView,
                onView = onView,
                onFavorites = onFavorites,
                onOnPc = onOnPc,
                modifier = Modifier
                    .width(TREE_WIDTH)
                    .fillMaxHeight()
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(colors.background)
            ) {
                content()
                if (transfersPanel != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.32f))
                            .clickable(role = Role.Button, onClick = onTransfers)
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(PANEL_FRACTION)
                            .background(colors.background)
                            .border(BorderStroke(1.dp, colors.outline))
                            // clicks on the panel stay in the panel, never reach the screen under it
                            .clickable(
                                interactionSource = androidx.compose.runtime.remember {
                                    androidx.compose.foundation.interaction.MutableInteractionSource()
                                },
                                indication = null,
                                onClick = {}
                            )
                    ) { transfersPanel() }
                }
            }
        }
        TransferStrip(transfers, open = transfersPanel != null, onTransfers)
    }
}

@Composable
private fun CommandStrip(
    driveLabel: String?,
    selection: SelectionCommands?,
    onSendGames: () -> Unit,
    onOpenDrive: () -> Unit,
    onSearch: () -> Unit
): Unit = BoxWithConstraints {
    // With games selected the strip gains two buttons: in a narrow window the rest gives way to them.
    val tight = selection != null && maxWidth < 1080.dp
    val tiny = selection != null && maxWidth < 800.dp
    Row(
        Modifier
            .fillMaxWidth()
            .height(COMMAND_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.width(TREE_WIDTH - 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BcCloudLogo(Modifier.size(34.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "BC Cloud",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        if (!tiny) CommandButton(
            label = stringResource(Res.string.shell_send_games),
            icon = Icons.Outlined.CloudUpload,
            primary = true,
            onClick = onSendGames
        )
        if (driveLabel != null && !tight) {
            CommandButton(
                label = stringResource(Res.string.shell_open_drive, driveLabel),
                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                onClick = onOpenDrive
            )
        }
        Spacer(Modifier.weight(1f))
        if (selection != null) {
            if (!tight) Text(
                pluralStringResource(Res.plurals.shell_selected, selection.count, Formatters.count(selection.count)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1
            )
            if (selection.canKeep) {
                CommandButton(
                    label = stringResource(Res.string.shell_keep),
                    icon = Icons.Outlined.Computer.takeUnless { tight },
                    onClick = selection.keep,
                    dark = true
                )
            }
            CommandButton(
                label = stringResource(Res.string.common_free_space),
                icon = Icons.Outlined.Cloud.takeUnless { tight },
                onClick = selection.free
            )
            Spacer(Modifier.width(8.dp))
        }
        Row(
            Modifier
                .width(if (tight) BUTTON_HEIGHT else SEARCH_WIDTH)
                .height(BUTTON_HEIGHT)
                .background(MaterialTheme.colorScheme.surface)
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline))
                .clickable(role = Role.Button, onClick = onSearch)
                .padding(horizontal = if (tight) 10.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Search,
                contentDescription = stringResource(Res.string.shell_search),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            if (!tight) Spacer(Modifier.width(9.dp))
            if (!tight) Text(
                stringResource(Res.string.shell_search),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1
            )
        }
    }
}

@Composable
fun CommandButton(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    dark: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val (fill, ink, edge) = when {
        primary -> Triple(colors.primary, colors.onPrimary, colors.primary)
        dark -> Triple(colors.inverseSurface, colors.inverseOnSurface, colors.inverseSurface)
        else -> Triple(colors.surface, colors.onSurface, colors.outline)
    }
    Row(
        modifier
            .height(BUTTON_HEIGHT)
            .background(fill, RectangleShape)
            .border(BorderStroke(1.dp, edge))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(9.dp))
        }
        Text(
            label,
            color = ink,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1
        )
    }
}

@Composable
private fun SystemTree(
    library: LibrarySummary,
    place: ShellPlace,
    selectedFolderId: String?,
    onLibrary: () -> Unit,
    onSystem: (String) -> Unit,
    onFiles: () -> Unit,
    onGallery: () -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
    views: ShellViews,
    selectedView: LibraryView?,
    onView: (LibraryView) -> Unit,
    onFavorites: () -> Unit,
    onOnPc: () -> Unit,
    modifier: Modifier
) {
    val groups = library.systems
        .groupBy { SystemStyle.maker(it.id) }
        .toSortedMap(compareBy { it.ordinal })
    val totalGames = library.systems.sumOf { it.games ?: it.files }
    var openMakers by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // A system opened from elsewhere must be visible in the tree.
    val selectedMaker = library.systems.takeIf { place == ShellPlace.SYSTEM }
        ?.firstOrNull { it.folderId == selectedFolderId }?.let { SystemStyle.maker(it.id).name }
    LaunchedEffect(selectedFolderId, selectedMaker) {
        if (selectedMaker != null && selectedMaker !in openMakers) openMakers = openMakers + selectedMaker
    }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            item {
                TreeRow(
                    label = stringResource(Res.string.shell_all_library),
                    count = totalGames,
                    icon = Icons.Outlined.GridView,
                    selected = place == ShellPlace.LIBRARY,
                    bold = true,
                    onClick = onLibrary
                )
            }
            if (views.attention > 0) {
                item {
                    TreeRow(
                        label = stringResource(Res.string.shell_attention),
                        count = views.attention,
                        icon = Icons.Outlined.WarningAmber,
                        selected = place == ShellPlace.VIEW && selectedView == LibraryView.ATTENTION,
                        tint = WARN,
                        onClick = { onView(LibraryView.ATTENTION) }
                    )
                }
            }
            if (views.outsideCloud > 0) {
                item {
                    TreeRow(
                        label = stringResource(Res.string.shell_outside_cloud),
                        count = views.outsideCloud,
                        icon = Icons.Outlined.CloudOff,
                        selected = place == ShellPlace.VIEW && selectedView == LibraryView.OUTSIDE_CLOUD,
                        onClick = { onView(LibraryView.OUTSIDE_CLOUD) }
                    )
                }
            }
            item {
                TreeRow(
                    label = stringResource(Res.string.state_cloud_only),
                    count = views.cloudOnly,
                    icon = Icons.Outlined.Cloud,
                    selected = place == ShellPlace.VIEW && selectedView == LibraryView.CLOUD_ONLY,
                    onClick = { onView(LibraryView.CLOUD_ONLY) }
                )
            }
            item {
                TreeRow(
                    label = stringResource(Res.string.shell_on_pc),
                    count = views.onPc,
                    icon = Icons.Outlined.Computer,
                    selected = place == ShellPlace.VIEW && selectedView == LibraryView.ON_PC,
                    onClick = { onView(LibraryView.ON_PC) }
                )
            }
            item {
                TreeRow(
                    label = stringResource(Res.string.shell_portuguese),
                    count = views.portuguese,
                    icon = Icons.Outlined.Translate,
                    selected = place == ShellPlace.VIEW && selectedView == LibraryView.PORTUGUESE,
                    onClick = { onView(LibraryView.PORTUGUESE) }
                )
            }
            item {
                HorizontalDivider(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
            if (library.isEmpty) {
                item {
                    Text(
                        stringResource(Res.string.shell_library_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
            groups.forEach { (maker, systems) ->
                val open = maker.name in openMakers
                item(key = "maker-${maker.name}") {
                    MakerRow(maker, systems.sumOf { it.games ?: it.files }, open) {
                        openMakers = if (open) openMakers - maker.name else openMakers + maker.name
                    }
                }
                if (open) items(systems, key = { it.folderId }) { system ->
                    SystemRow(
                        system = system,
                        selected = place == ShellPlace.SYSTEM && system.folderId == selectedFolderId,
                        onClick = { onSystem(system.folderId) }
                    )
                }
            }
            item {
                HorizontalDivider(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
            item {
                TreeRow(
                    stringResource(Res.string.nav_files), null,
                    Icons.AutoMirrored.Outlined.InsertDriveFile,
                    selected = place == ShellPlace.FILES, onClick = onFiles
                )
            }
            item {
                TreeRow(
                    stringResource(Res.string.collection_favorites_title), null, Icons.Outlined.StarOutline,
                    selected = place == ShellPlace.FAVORITES, onClick = onFavorites
                )
            }
            item {
                TreeRow(
                    stringResource(Res.string.nav_gallery), null, Icons.Outlined.Photo,
                    selected = place == ShellPlace.GALLERY, onClick = onGallery
                )
            }
            item {
                TreeRow(
                    stringResource(Res.string.trash), null, Icons.Outlined.Delete,
                    selected = place == ShellPlace.TRASH, onClick = onTrash
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        TreeRow(
            stringResource(Res.string.nav_settings), null, Icons.Outlined.Settings,
            selected = place == ShellPlace.SETTINGS, onClick = onSettings,
            modifier = Modifier.padding(vertical = 6.dp)
        )
    }
}

@Composable
private fun MakerRow(maker: SystemMaker, games: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { if (open) collapse { onToggle(); true } else expand { onToggle(); true } }
            .padding(start = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 8.dp, height = 18.dp)
                .background(maker.color)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            makerName(maker),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        CountText(games, selected = false)
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Outlined.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp).rotate(if (open) 0f else -90f)
        )
    }
}

@Composable
private fun SystemRow(system: LibrarySystem, selected: Boolean, onClick: () -> Unit) {
    TreeRow(
        label = system.name,
        count = system.games ?: system.files,
        icon = SystemStyle.icon(SystemStyle.kind(system.id)),
        selected = selected,
        indent = 22.dp,
        onClick = onClick
    )
}

@Composable
private fun TreeRow(
    label: String,
    count: Int?,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    indent: androidx.compose.ui.unit.Dp = 0.dp,
    bold: Boolean = false,
    tint: Color? = null
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.onPrimary else colors.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .background(if (selected) colors.primary else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(start = 14.dp + indent, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) ink else tint ?: ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = ink,
            fontWeight = if (selected || bold) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (count != null) CountText(count, selected)
    }
}

@Composable
private fun CountText(count: Int, selected: Boolean) {
    Text(
        Formatters.count(count),
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        color = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1
    )
}

@Composable
private fun makerName(maker: SystemMaker): String = when (maker) {
    SystemMaker.NINTENDO -> "Nintendo"
    SystemMaker.SONY -> "Sony"
    SystemMaker.SEGA -> "Sega"
    SystemMaker.MICROSOFT -> "Microsoft"
    SystemMaker.ATARI -> "Atari"
    SystemMaker.ARCADE -> stringResource(Res.string.shell_maker_arcade)
    SystemMaker.OTHER -> stringResource(Res.string.shell_maker_other)
}

@Composable
private fun TransferStrip(transfers: ShellTransfers, open: Boolean, onOpen: () -> Unit) {
    val ink = STRIP_INK
    Row(
        Modifier
            .fillMaxWidth()
            .height(STRIP_HEIGHT)
            .background(STRIP_BG)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        if (transfers.count == 0) {
            StripText(stringResource(Res.string.transfers_no_transfers), ink.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
        } else {
            StripText(
                stringResource(Res.string.home_active_transfers, transfers.count),
                ink,
                bold = true
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(12.dp)
                    .background(STRIP_TRACK)
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(transfers.fraction)
                        .background(STRIP_FILL)
                )
            }
            Text(
                stringResource(
                    Res.string.shell_progress,
                    Formatters.bytes(transfers.doneBytes),
                    Formatters.bytes(transfers.totalBytes),
                    Formatters.speed(transfers.bytesPerSecond)
                ),
                color = ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp,
                maxLines = 1
            )
            transfers.etaSeconds?.let {
                StripText(stringResource(Res.string.shell_eta, Formatters.eta(it)), ink, bold = true)
            }
        }
        OpenTransfersButton(open, onOpen)
    }
}

@Composable
private fun RowScope.OpenTransfersButton(open: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier
            .height(40.dp)
            .background(STRIP_BUTTON)
            .border(BorderStroke(1.dp, STRIP_BUTTON_EDGE))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(if (open) Res.string.shell_close_transfers else Res.string.shell_open_transfers),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            if (open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun StripText(text: String, color: Color, bold: Boolean = false) {
    Text(
        text,
        color = color,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1
    )
}

private val TREE_WIDTH = 248.dp
private const val PANEL_FRACTION = 0.72f
private val WARN: Color
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = com.drdisagree.teledrive.presentation.theme.StatusColors.warn
private val COMMAND_HEIGHT = 68.dp
private val BUTTON_HEIGHT = 46.dp
private val SEARCH_WIDTH = 240.dp
private val ROW_HEIGHT = 34.dp
private val STRIP_HEIGHT = 58.dp
/** The strip stays ink-dark in both themes, like the mock-up. */
private val STRIP_BG = Color(0xFF111215)
private val STRIP_INK = Color(0xFFF1F2F4)
private val STRIP_TRACK = Color(0xFF4A4E56)
private val STRIP_FILL = Color(0xFFFF5A6E)
private val STRIP_BUTTON = Color(0xFF363A42)
private val STRIP_BUTTON_EDGE = Color(0xFF6A6F79)

/** The proposal's "Sem conexão": when it stopped, that nothing is lost, and a way to try now. */
@Composable
private fun OfflineBanner(since: Long, onRetry: () -> Unit) {
    val time = java.time.Instant.ofEpochMilli(since).atZone(java.time.ZoneId.systemDefault())
    Row(
        Modifier
            .fillMaxWidth()
            .background(OFFLINE_BG)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.offline_title), color = Color.White, fontWeight = FontWeight.Bold)
            Text(
                stringResource(Res.string.offline_since, String.format("%02d:%02d", time.hour, time.minute)),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Row(
            Modifier
                .height(38.dp)
                .border(BorderStroke(1.dp, Color.White))
                .clickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(Res.string.offline_retry), color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val OFFLINE_BG = Color(0xFF8A1020)
