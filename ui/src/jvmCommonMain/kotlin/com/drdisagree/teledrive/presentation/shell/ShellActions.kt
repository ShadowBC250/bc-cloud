package com.drdisagree.teledrive.presentation.shell

import androidx.compose.runtime.staticCompositionLocalOf

/** What screens inside the wide window can ask the window to do. Null outside it. */
class ShellActions(
    /** Opens the file picker in the system folder (or Biblioteca/roms); never sends by itself. */
    val sendGames: (systemFolderId: String?) -> Unit,
    /** Opens the folder picker in Biblioteca/roms, to send a whole new system folder. */
    val chooseSystemToSend: () -> Unit,
    val openView: (LibraryView) -> Unit,
    val openSystem: (folderId: String) -> Unit,
    /** Sends one folder of this PC into Biblioteca/roms; only called from a button the user pressed. */
    val sendFolder: (path: String) -> Unit = {}
)

val LocalShellActions = staticCompositionLocalOf<ShellActions?> { null }
