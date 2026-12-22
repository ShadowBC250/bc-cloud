package com.drdisagree.teledrive.presentation.platform

import androidx.compose.runtime.staticCompositionLocalOf

/** The mounted cloud drive (T: on Windows). Absent where there is no drive, which hides "Abrir T:". */
interface LibraryDrive {
    /** What the button names, such as "T:"; null while the drive is not mounted. */
    val label: String?

    fun open(): Boolean

    /** Shows one file in the file manager, by its path inside the drive ("Biblioteca/roms/nes/x.nes"). */
    fun reveal(relativePath: String): Boolean = false
}

val LocalLibraryDrive = staticCompositionLocalOf<LibraryDrive?> { null }
