package com.drdisagree.teledrive.presentation.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.core.library.GameSet
import com.drdisagree.teledrive.core.library.SetGame
import com.drdisagree.teledrive.core.library.SetRegion
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.set_all
import com.drdisagree.teledrive.resources.set_complete
import com.drdisagree.teledrive.resources.set_copy
import com.drdisagree.teledrive.resources.set_europe
import com.drdisagree.teledrive.resources.set_japan
import com.drdisagree.teledrive.resources.set_note
import com.drdisagree.teledrive.resources.set_progress
import com.drdisagree.teledrive.resources.set_usa
import org.jetbrains.compose.resources.stringResource

/** A system's full set against the library, for one region at a time. */
data class SetStatus(val set: GameSet, val owned: Set<SetGame>) {
    fun total(region: SetRegion): Int = set.of(region).size
    fun have(region: SetRegion): Int = set.of(region).count { it in owned }
    fun missing(region: SetRegion): List<SetGame> = set.of(region).filter { it !in owned }
}

/** What is missing from the set. It only informs: nothing here downloads anything. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetPanel(status: SetStatus, region: SetRegion, onRegion: (SetRegion) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val missing = status.missing(region)
    val total = status.total(region)
    val have = total - missing.size
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
            Text(
                stringResource(Res.string.set_progress, Formatters.count(have), Formatters.count(total)),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface
            )
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else have.toFloat() / total },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SetRegion.entries.filter { it == SetRegion.ALL || status.total(it) > 0 }.forEach { r ->
                    Chip("${regionLabel(r)} ${Formatters.count(status.total(r))}", r == region) { onRegion(r) }
                }
                if (missing.isNotEmpty()) {
                    Chip(stringResource(Res.string.set_copy), false) {
                        clipboard.setText(AnnotatedString(missing.joinToString("\n") { it.title }))
                    }
                }
            }
            Text(
                stringResource(Res.string.set_note, status.set.version),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        HorizontalDivider(color = colors.outlineVariant)
        if (missing.isEmpty()) {
            Text(
                stringResource(Res.string.set_complete),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.padding(20.dp)
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(missing) { game ->
                    Text(
                        game.title,
                        color = colors.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                    HorizontalDivider(color = colors.surfaceContainerHigh)
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        label,
        color = if (on) colors.inverseOnSurface else colors.onSurface,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        modifier = Modifier
            .background(if (on) colors.inverseSurface else colors.surface)
            .border(1.dp, if (on) colors.inverseSurface else colors.outlineVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

@Composable
private fun regionLabel(region: SetRegion): String = stringResource(
    when (region) {
        SetRegion.ALL -> Res.string.set_all
        SetRegion.USA -> Res.string.set_usa
        SetRegion.EUROPE -> Res.string.set_europe
        SetRegion.JAPAN -> Res.string.set_japan
    }
)
