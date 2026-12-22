package com.drdisagree.teledrive.presentation.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the top strip can do with the files selected in the screen below it. */
data class SelectionCommands(
    val count: Int,
    val canKeep: Boolean,
    val keep: () -> Unit,
    val free: () -> Unit
)

/**
 * Lets the window's top strip act on the selection of the Arquivos screen: the screen publishes its
 * commands while something is selected and withdraws them when it leaves.
 */
class SelectionBridge {
    private val _commands = MutableStateFlow<SelectionCommands?>(null)
    val commands: StateFlow<SelectionCommands?> = _commands.asStateFlow()

    fun publish(owner: Any, commands: SelectionCommands?) {
        this.owner = owner
        _commands.value = commands
    }

    fun withdraw(owner: Any) {
        if (this.owner === owner) _commands.value = null
    }

    @Volatile private var owner: Any? = null
}
