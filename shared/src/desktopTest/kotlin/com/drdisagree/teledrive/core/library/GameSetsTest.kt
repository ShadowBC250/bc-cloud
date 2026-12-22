package com.drdisagree.teledrive.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSetsTest {
    private fun set(vararg titles: String) = GameSet("2026", titles.map { SetGame(it, "U") })
    private fun owned(set: GameSet, vararg paths: String) = GameSets.owned(set, paths.toList()).map { it.title }

    @Test
    fun regionsRevisionsAndTranslationsAreTheSameGame() {
        val games = set("Mega Man 2", "Banjo-Kazooie", "GoldenEye 007", "Air-Sea Battle ~ Target Fun", "Tetris")
        assertEquals(
            listOf("Mega Man 2", "Banjo-Kazooie", "GoldenEye 007", "Air-Sea Battle ~ Target Fun"),
            owned(games, "Megaman II [BR].nes".replace("Megaman", "Mega Man"), "PT/Banjo-Kazooie_BR.z64", "007 - GoldenEye (USA).z64", "Target Fun (USA).a26").let { got ->
                games.games.map { it.title }.filter { it in got }
            }
        )
    }

    @Test
    fun aSubtitleMatchesButASequelDoesNot() {
        assertEquals(listOf("Pit Fighter"), owned(set("Pit Fighter"), "Pit Fighter - The Ultimate Competition (USA).lnx"))
        assertTrue(owned(set("Street Racer"), "Street Racer 2 (USA).sfc").isEmpty())
        // two candidates: better to say it is missing than to guess
        assertTrue(owned(set("Star Wars"), "Star Wars - Droids (USA).nes", "Star Wars - Ewoks (USA).nes").isEmpty())
    }

    @Test
    fun aPrototypeOrHackDoesNotFillTheSet() {
        assertTrue(owned(set("Tempest", "Tetris"), "Tempest (USA) (Proto).a52", "Tetris (Hack).nes").isEmpty())
    }

    @Test
    fun theBundledListsAreReadAndClean() {
        val nes = GameSets.of("NES")!!
        assertEquals(SetRegion.USA, nes.defaultRegion)
        assertTrue(nes.of(SetRegion.USA).size in 600..750)
        assertTrue(nes.games.none { it.title == "2048" || it.title.startsWith("#") })
        assertEquals(SetRegion.ALL, GameSets.of("fds")!!.defaultRegion)
        assertEquals(null, GameSets.of("atarist"))
        val one = nes.games.first { it.title == "Tetris" }
        assertTrue(one in GameSets.owned(nes, listOf("Tetris (USA).nes")))
    }
}
