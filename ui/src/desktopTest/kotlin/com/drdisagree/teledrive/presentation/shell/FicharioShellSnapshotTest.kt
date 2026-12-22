package com.drdisagree.teledrive.presentation.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.presentation.common.UiText
import com.drdisagree.teledrive.presentation.files.FileDetailPanel
import com.drdisagree.teledrive.presentation.files.FolderCrumb
import com.drdisagree.teledrive.presentation.home.BcStatus
import com.drdisagree.teledrive.presentation.library.LibraryEntry
import com.drdisagree.teledrive.presentation.library.LibraryIndexCounts
import com.drdisagree.teledrive.presentation.library.LibraryListContent
import com.drdisagree.teledrive.presentation.library.LibraryListState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.drdisagree.teledrive.core.library.LibraryCatalogStatus
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.presentation.home.LibraryOverview
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.theme.TeleDriveTheme
import java.io.File
import org.junit.Test
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTask
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.presentation.library.CollectionState
import com.drdisagree.teledrive.presentation.library.CollectionSystem
import com.drdisagree.teledrive.core.library.LibraryWarning
import com.drdisagree.teledrive.presentation.library.EntryState
import com.drdisagree.teledrive.presentation.library.FreeSpaceDialog
import com.drdisagree.teledrive.presentation.library.SystemGamesBody
import org.junit.Assert.assertTrue
import org.jetbrains.skia.EncodedImageFormat

/**
 * Draws the window frame with sample data and saves it as PNG, so the look can be checked without
 * starting the app. Set -Dsnapshots.dir to keep the images; otherwise they go to the build folder.
 */
class FicharioShellSnapshotTest {

    private val library = LibrarySummary(
        listOf(
            LibrarySystem("f-nes", "nes", "NES", 261, 261, 55L shl 20),
            LibrarySystem("f-gb", "gb", "Game Boy", 499, 499, 95L shl 20),
            LibrarySystem("f-n64", "n64", "Nintendo 64", 345, 346, 5427L shl 20),
            LibrarySystem("f-snes", "snes", "SNES", 2, 2, 4L shl 20),
            LibrarySystem("f-psp", "psp", "PSP", 3, 3, 377L shl 20),
            LibrarySystem("f-psx", "psx", "PlayStation 1", 1, 2, 60L shl 20),
            LibrarySystem("f-md", "megadrive", "Mega Drive", 2, 2, 3L shl 20),
            LibrarySystem("f-arc", "arcade", "Fliperama", 0, 1, 1L shl 20),
            LibrarySystem("f-cps2", "cps2", "Capcom CPS-2", 41, 41, 912L shl 20),
            LibrarySystem("f-cps3", "cps3", "Capcom CPS-3", 6, 6, 388L shl 20)
        )
    )

    private val moving = ShellTransfers(
        count = 6,
        doneBytes = 2_900_000_000,
        totalBytes = 24_100_000_000,
        bytesPerSecond = 15_500_000,
        etaSeconds = 1_380
    )

    @Test
    fun frameLight() = snap("shell-claro", dark = false, ShellPlace.SYSTEM, moving)

    @Test
    fun libraryLight() = snap("inicio-claro", dark = false, ShellPlace.LIBRARY, moving) { overview() }

    @Test
    fun libraryDark() = snap("inicio-escuro", dark = true, ShellPlace.LIBRARY, moving) { overview() }

    @Composable
    private fun overview() = LibraryOverview(
        library = library,
        connection = null,
        offline = false,
        catalogStatus = LibraryCatalogStatus(enabled = true, warnings = warnings),
        recentFiles = emptyList(),
        onOpenFolder = {},
        counts = LibraryIndexCounts(
            outsideCloud = mapOf("n64" to 12, "psx" to 1),
            portuguese = mapOf("nes" to 38, "gb" to 21, "snes" to 2, "psx" to 1),
            onPc = mapOf("nes" to 12, "gb" to 30, "psp" to 1),
            sending = mapOf("n64" to 6),
            lastSent = mapOf("nes" to now - 3_600_000, "gb" to now - 90_000_000, "psp" to now - 5 * 86_400_000L,
                "snes" to now - 7_200_000, "psx" to now - 2 * 86_400_000L, "megadrive" to now - 3 * 86_400_000L),
            week = List(7) { i -> (now - (6 - i) * 86_400_000L) to listOf(0, 0, 1, 0, 0, 5, 1107)[i] }
        ),
        bc = BcStatus(listGames = 1_113, listTime = now - 1_800_000, updating = true, waiting = 13, listed = 780, total = 1_113),
        speed = List(70) { i -> (9_000_000 + 6_000_000 * kotlin.math.sin(i / 6.0) + (i % 7) * 400_000).toLong() }
    )

    private val now = System.currentTimeMillis()

    private val warnings = listOf(
        LibraryWarning("roms/psx/Silent Hill (USA)/disc1.cue", "jogo_incompleto"),
        LibraryWarning("roms/segacd/Sonic CD.rar", "extensao_estranha"),
        LibraryWarning("roms/nes/Excitebike (USA).nes", "envio_falhou")
    )

    private val nesGames = listOf(
        "Mega Man 2 (USA).nes" to EntryState.ON_PC, "Castlevania (USA).nes" to EntryState.CLOUD_ONLY,
        "Contra (Brazil).nes" to EntryState.CLOUD_ONLY, "Duck Tales (USA).nes" to EntryState.CLOUD_ONLY,
        "Excitebike (USA).nes" to EntryState.FAILED, "Kirby's Adventure (USA).nes" to EntryState.ON_PC,
        "Metroid (USA).nes" to EntryState.CLOUD_ONLY, "Ninja Gaiden (USA).nes" to EntryState.SENDING,
        "Punch-Out!! (USA).nes" to EntryState.CLOUD_ONLY, "Super Mario Bros. 3 (Brazil).nes" to EntryState.ON_PC
    ).mapIndexed { i, (name, st) ->
        LibraryEntry(
            system = "nes", path = name, size = 131_072L + i * 65_536, inCloud = st != EntryState.FAILED && st != EntryState.SENDING,
            portuguese = "Brazil" in name, id = "n$i", onPc = st == EntryState.ON_PC, addedAt = now - i * 40_000_000L,
            backupState = when (st) {
                EntryState.FAILED -> BackupState.FAILED
                EntryState.SENDING -> BackupState.UPLOADING
                else -> BackupState.BACKED_UP
            },
            inList = st == EntryState.ON_PC || st == EntryState.CLOUD_ONLY
        )
    }

    @Test
    fun systemGames() = snap("jogos-sistema-claro", dark = false, ShellPlace.SYSTEM, moving, selection = selected) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                SystemGamesBody(library.systems.first(), nesGames, setOf("n0"), { _, _ -> }, { _, _ -> })
            }
            FileDetailPanel(
                file = game.copy(name = "Mega Man 2 (USA).nes", localPath = "C:/x", folderId = "f-nes"),
                entry = nesGames.first(),
                breadcrumbs = listOf("Biblioteca", "roms", "nes").map { FolderCrumb(it, UiText.Plain(it)) },
                commands = selected,
                onReveal = null
            )
        }
    }

    @Test
    fun missingGames() = snap("set-completo-claro", dark = false, ShellPlace.SYSTEM, ShellTransfers()) {
        val set = com.drdisagree.teledrive.core.library.GameSets.of("nes")!!
        SystemGamesBody(
            library.systems.first(), nesGames, emptySet(), { _, _ -> }, { _, _ -> },
            setStatus = com.drdisagree.teledrive.presentation.library.SetStatus(set, set.games.filterIndexed { i, _ -> i % 3 == 0 }.toSet()),
            initialMissing = true
        )
    }

    @Test
    fun freeDialog() = snap("liberar-espaco-claro", dark = false, ShellPlace.SYSTEM, ShellTransfers()) {
        SystemGamesBody(library.systems.first(), nesGames, setOf("n0"), { _, _ -> }, { _, _ -> })
        FreeSpaceDialog(listOf(nesGames.first()), onConfirm = {}, onDismiss = {})
    }

    @Test
    fun emptySystem() = snap("sistema-vazio-claro", dark = false, ShellPlace.SYSTEM, ShellTransfers()) {
        SystemGamesBody(LibrarySystem("f-dc", "dreamcast", "Dreamcast", 0, 0, 0), emptyList(), emptySet(), { _, _ -> }, { _, _ -> })
    }

    @Test
    fun attention() = snap("atencao-claro", dark = false, ShellPlace.VIEW, ShellTransfers(), view = LibraryView.ATTENTION) {
        LibraryListContent(
            LibraryListState(view = LibraryView.ATTENTION, warnings = warnings, folders = mapOf("nes" to "f-nes", "psx" to "f-psx"), loaded = true),
            onOpenFolder = {}
        )
    }

    private val panelState = PanelState(
        rows = listOf(
            PanelRow(TransferTask("t1", TransferType.UPLOAD, "a", "Shadow of the Colossus (USA).iso", 3_100_000_000, 1_900_000_000, TransferState.RUNNING, 0, null, 8_600_000, null, 0, 0, null), "ps2"),
            PanelRow(TransferTask("t2", TransferType.UPLOAD, "b", "Okami (PT-BR).iso", 4_200_000_000, 800_000_000, TransferState.RUNNING, 0, null, 6_200_000, null, 0, 0, null), "ps2"),
            PanelRow(TransferTask("t3", TransferType.UPLOAD, "c", "Final Fantasy X (USA).iso", 4_000_000_000, 0, TransferState.QUEUED, 0, null, 0, null, 0, 0, null), "ps2", 1),
            PanelRow(TransferTask("t4", TransferType.UPLOAD, "d", "Kingdom Hearts (USA).iso", 3_600_000_000, 0, TransferState.QUEUED, 0, null, 0, null, 0, 0, null), "ps2", 2),
            PanelRow(TransferTask("t5", TransferType.UPLOAD, "e", "Excitebike (USA).nes", 40_000, 12_000, TransferState.FAILED, 0, "x", 0, null, 0, 0, null), "nes"),
            PanelRow(TransferTask("t6", TransferType.UPLOAD, "f", "Patapon (PT-BR).iso", 68_000_000, 68_000_000, TransferState.COMPLETED, 0, null, 0, null, 0, now - 3_600_000, now - 3_600_000), "psp")
        ),
        moreQueued = 212
    )

    @Test
    fun collectionReady() = snap("inicio-colecao-claro", dark = false, ShellPlace.LIBRARY, ShellTransfers()) {
        LibraryOverview(
            library = library, connection = null, offline = false,
            catalogStatus = LibraryCatalogStatus(enabled = true), recentFiles = emptyList(), onOpenFolder = {},
            collection = CollectionState.Ready(
                "D:/colecao",
                listOf(CollectionSystem("ps2", "Sony PlayStation 2", "x", 812, 1_400_000_000_000), CollectionSystem("nes", "NES", "y", 900, 90_000_000)),
                now
            )
        )
    }

    @Test
    fun offline() = snap("sem-conexao-claro", dark = false, ShellPlace.LIBRARY, ShellTransfers(), offlineSince = now - 600_000) { overview() }

    private val selected = SelectionCommands(count = 1, canKeep = true, keep = {}, free = {})

    private val game = DriveFile(
        id = "g1", folderId = "f-nes", name = "Chrono Trigger (Brazil) [T-PT-BR].sfc",
        sizeBytes = 4_194_304, mimeType = "application/octet-stream", category = FileCategory.entries.last(),
        localPath = null, contentHash = null, chatId = 1, messageId = 2, remoteFileId = null,
        remoteUniqueId = null, backupState = BackupState.BACKED_UP, isHidden = false, isArchived = false,
        isFavorite = false, isEncrypted = false, width = null, height = null, durationMs = null,
        trashedAt = null, createdAt = 0, modifiedAt = 0, addedAt = 1_766_330_000_000
    )

    @Test
    fun fichaLight() = snap("arquivos-ficha-claro", dark = false, ShellPlace.SYSTEM, moving, selection = selected) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().padding(24.dp)) { Text("Lista de jogos do sistema") }
            FileDetailPanel(
                file = game,
                breadcrumbs = listOf("Biblioteca", "roms", "snes").map { FolderCrumb(it, UiText.Plain(it)) },
                commands = selected,
                onReveal = null
            )
        }
    }

    @Test
    fun outsideLight() = snap(
        "fora-da-nuvem-claro", dark = false, ShellPlace.VIEW, moving, view = LibraryView.OUTSIDE_CLOUD
    ) {
        LibraryListContent(
            LibraryListState(
                view = LibraryView.OUTSIDE_CLOUD,
                entries = List(13) { i ->
                    if (i == 12) LibraryEntry("psx", "Gran Turismo 2 (Brazil)/disc1.bin", 690_000_000, false, true)
                    else LibraryEntry("n64", "Jogo de exemplo ${i + 1} (USA).z64", 16_000_000L + i * 4_000_000, false, false)
                },
                loaded = true
            ),
            onOpenFolder = {}
        )
    }

    @Test
    fun transfersPanel() = snap(
        "envios-painel-claro", dark = false, ShellPlace.LIBRARY, moving,
        panel = {
            androidx.compose.foundation.layout.Column {
                TransfersPanelHeader(moving, List(400) { i -> (9_000_000 + 6_000_000 * kotlin.math.sin(i / 40.0)).toLong() }, {}, {}, {})
                TransfersPanelTable(panelState, {}, {}, {}, {})
            }
        }
    ) { overview() }

    @Test
    fun frameDark() = snap("shell-escuro", dark = true, ShellPlace.LIBRARY, ShellTransfers())

    private fun snap(
        name: String,
        dark: Boolean,
        place: ShellPlace,
        transfers: ShellTransfers,
        selection: SelectionCommands? = null,
        view: LibraryView? = null,
        panel: (@Composable () -> Unit)? = null,
        offlineSince: Long? = null,
        screen: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize().padding(24.dp)) { Text("Tela atual") }
        }
    ) {
        val png = render {
            TeleDriveTheme(darkTheme = dark, dynamicColor = false) {
                FicharioShell(
                    library = library,
                    transfers = transfers,
                    place = place,
                    selectedFolderId = "f-nes",
                    driveLabel = "T:",
                    onLibrary = {}, onSystem = {}, onFiles = {}, onGallery = {}, onTrash = {},
                    onSettings = {}, onTransfers = {}, onSendGames = {}, onOpenDrive = {},
                    onSearch = {},
                    selection = selection,
                    views = ShellViews(attention = 3, outsideCloud = 13, portuguese = 62, cloudOnly = 1_054, onPc = 46),
                    selectedView = view,
                    transfersPanel = panel,
                    offlineSince = offlineSince
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalShellActions provides ShellActions({}, {}, {}, {}),
                        com.drdisagree.teledrive.presentation.platform.LocalLibraryDrive provides object :
                            com.drdisagree.teledrive.presentation.platform.LibraryDrive {
                            override val label = "T:"
                            override fun open() = true
                        }
                    ) { screen() }
                }
            }
        }
        val dir = File(System.getProperty("snapshots.dir") ?: "build/snapshots").apply { mkdirs() }
        File(dir, "$name.png").writeBytes(png)
        assertTrue(png.size > 1_000)
    }

    private fun render(content: @Composable () -> Unit): ByteArray =
        ImageComposeScene(1200, 800, Density(1f), content = content).use { scene ->
            scene.render(0)
            // let dialogs and other enter animations finish before the picture
            scene.render(2_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
}
