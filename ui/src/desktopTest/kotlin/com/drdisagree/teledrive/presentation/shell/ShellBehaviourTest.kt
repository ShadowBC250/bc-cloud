package com.drdisagree.teledrive.presentation.shell

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.library.LibraryEntry
import com.drdisagree.teledrive.presentation.library.SystemGamesBody
import com.drdisagree.teledrive.presentation.navigateFromShell
import com.drdisagree.teledrive.presentation.navigateShellHome
import com.drdisagree.teledrive.presentation.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShellBehaviourTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var nav: NavHostController

    private fun startNav() {
        rule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Route.Home) {
                composable<Route.Home> {}
                composable<Route.Files> {}
                composable<Route.Trash> {}
            }
        }
        rule.waitForIdle()
    }

    private fun go(block: () -> Unit) {
        rule.runOnIdle(block)
        rule.waitForIdle()
    }

    @Test
    fun treeLeavesAnOpenSystem() {
        startNav()
        go { navigateFromShell(nav, Route.Files("nes-folder")) }
        assertEquals("nes-folder", nav.currentBackStackEntry!!.toRoute<Route.Files>().folderId)

        // "Arquivos" opens Arquivos itself, not the system that was open
        go { navigateFromShell(nav, Route.Files()) }
        assertNull(nav.currentBackStackEntry!!.toRoute<Route.Files>().folderId)

        go { navigateFromShell(nav, Route.Files("nes-folder")) }
        // "Toda a biblioteca" lands on Início, with nothing left above it
        go { navigateShellHome(nav) }
        assertTrue(nav.currentDestination!!.hasRoute(Route.Home::class))
        assertNull(nav.previousBackStackEntry)

        // and coming back to Arquivos does not bring the system back
        go { navigateFromShell(nav, Route.Trash) }
        go { navigateFromShell(nav, Route.Files()) }
        assertNull(nav.currentBackStackEntry!!.toRoute<Route.Files>().folderId)
    }

    @Test
    fun changingTheFilterDropsTheSelection() {
        var changes = 0
        val system = LibrarySystem("f", "nes", "NES", 2, 2, 20)
        val entries = listOf(
            LibraryEntry("nes", "a.nes", 10, inCloud = true, portuguese = false, id = "a", onPc = true),
            LibraryEntry("nes", "b.nes", 10, inCloud = true, portuguese = true, id = "b")
        )
        rule.setContent {
            MaterialTheme {
                SystemGamesBody(system, entries, setOf("a", "b"), { _, _ -> }, { _, _ -> }, onFilterChange = { changes++ })
            }
        }
        val tabs = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        tabs[0].performClick() // the filter already on: nothing changes
        assertEquals(0, changes)
        tabs[1].performClick()
        assertEquals(1, changes)
    }
}
