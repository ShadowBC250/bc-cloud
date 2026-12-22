package com.drdisagree.teledrive.presentation.library

import com.drdisagree.teledrive.core.files.ImportSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sends into the game library keep only games: the rule the counts use. */
class LibraryUploadFilterTest {

    private fun names(path: List<String>, vararg sources: ImportSource): List<String> {
        val keep = LibraryUploadFilter.forFolder(path)!!
        return sources.filter(keep).map { it.reference.substringAfterLast('/') }
    }

    @Test
    fun aSystemFolderTakesOnlyItsGames() {
        val kept = names(
            listOf("Biblioteca", "roms", "nes"),
            ImportSource("C:/x/Excitebike (USA).nes", ""),
            ImportSource("C:/x/leia.txt", ""),
            ImportSource("C:/x/capa.png", ""),
            ImportSource("C:/x/Excitebike (USA).srm", ""),
            ImportSource("C:/x/gamelist.xml", ""),
            ImportSource("C:/x/.hidden.nes", "")
        )
        assertEquals(listOf("Excitebike (USA).nes"), kept)
    }

    @Test
    fun filesInsideAGameFolderOnlyLoseTheNonGames() {
        val kept = names(
            listOf("Biblioteca", "roms", "psx"),
            ImportSource("C:/x/Game/disc1.bin", "Game"),
            ImportSource("C:/x/Game/disc1.cue", "Game"),
            ImportSource("C:/x/Game/readme.txt", "Game")
        )
        assertEquals(listOf("disc1.bin", "disc1.cue"), kept)
    }

    @Test
    fun romsTakesWholeSystemFoldersNeverLooseFiles() {
        val kept = names(
            listOf("Biblioteca", "roms"),
            ImportSource("C:/x/solto.nes", ""),
            ImportSource("C:/x/nes/a.nes", "nes"),
            ImportSource("C:/x/nes/a.sav", "nes"),
            ImportSource("C:/x/nes/fotos/b.jpg", "nes/fotos")
        )
        assertEquals(listOf("a.nes"), kept)
    }

    @Test
    fun outsideTheLibraryNothingIsFiltered() {
        assertNull(LibraryUploadFilter.forFolder(listOf("Fotos")))
        assertNull(LibraryUploadFilter.forFolder(emptyList()))
        assertNull(LibraryUploadFilter.forFolder(listOf("Biblioteca")))
    }
}
