package com.drdisagree.teledrive.desktop.vdrive

import org.junit.Assert.assertEquals
import org.junit.Test

class DriveShortcutTest {
    @Test
    fun onlyThePathIsQuoted() {
        assertEquals(
            listOf("explorer.exe", "/select,", "\"T:\\Biblioteca\\roms\\nes\\Zelda, The (USA).nes\""),
            DriveShortcut.revealCommand("T:\\Biblioteca\\roms\\nes\\Zelda, The (USA).nes")
        )
    }
}
