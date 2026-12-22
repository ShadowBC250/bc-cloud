package com.drdisagree.teledrive.presentation.home

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.library.CollectionState
import com.drdisagree.teledrive.presentation.library.CollectionSystem
import com.drdisagree.teledrive.presentation.shell.CommandButton
import com.drdisagree.teledrive.presentation.shell.LocalShellActions
import com.drdisagree.teledrive.presentation.theme.AppButtonShape
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.collection_change
import com.drdisagree.teledrive.resources.collection_choose
import com.drdisagree.teledrive.resources.collection_counting
import com.drdisagree.teledrive.resources.collection_none_missing
import com.drdisagree.teledrive.resources.collection_not_set
import com.drdisagree.teledrive.resources.collection_recount
import com.drdisagree.teledrive.resources.collection_send
import com.drdisagree.teledrive.resources.collection_send_hint
import com.drdisagree.teledrive.resources.collection_unreadable
import com.drdisagree.teledrive.resources.collection_no_systems
import com.drdisagree.teledrive.resources.collection_missing
import com.drdisagree.teledrive.resources.collection_missing_size
import com.drdisagree.teledrive.resources.library_catalog_close
import com.drdisagree.teledrive.resources.overview_choose_to_send
import com.drdisagree.teledrive.resources.collection_other_folder
import com.drdisagree.teledrive.resources.overview_more_title
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Collection systems that have no folder in the cloud yet. */
fun missingSystems(collection: CollectionState, library: LibrarySummary): List<CollectionSystem> {
    val ready = collection as? CollectionState.Ready ?: return emptyList()
    val inCloud = library.systems.map { it.id.lowercase() }.toSet()
    return ready.systems.filter { it.code !in inCloud }.sortedByDescending { it.bytes }
}

/**
 * The proposal's "Mais N sistemas ainda fora da nuvem". Counts come from the collection folder the
 * user chose; without one, it says so. "Escolher o que enviar" opens a choice; a folder is sent only
 * after its own "Enviar" is pressed.
 */
@Composable
internal fun MoreSystemsRow(
    collection: CollectionState,
    library: LibrarySummary,
    onChooseCollection: () -> Unit,
    onRecount: () -> Unit
) {
    val actions = LocalShellActions.current
    val missing = missingSystems(collection, library)
    var choosing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            val (title, hint) = when (collection) {
                CollectionState.NotSet -> stringResource(Res.string.overview_more_title) to stringResource(Res.string.collection_not_set)
                is CollectionState.Counting -> stringResource(Res.string.overview_more_title) to
                    stringResource(Res.string.collection_counting, Formatters.count(collection.systemsSoFar))
                is CollectionState.Unreadable -> stringResource(Res.string.overview_more_title) to
                    stringResource(Res.string.collection_unreadable, collection.folder)
                is CollectionState.NoSystems -> stringResource(Res.string.overview_more_title) to
                    stringResource(Res.string.collection_no_systems, collection.folder)
                is CollectionState.Ready -> if (missing.isEmpty()) {
                    stringResource(Res.string.overview_more_title) to stringResource(Res.string.collection_none_missing)
                } else {
                    pluralStringResource(Res.plurals.collection_missing, missing.size, Formatters.count(missing.size)) to
                        stringResource(
                            Res.string.collection_missing_size,
                            Formatters.count(missing.sumOf { it.games }),
                            Formatters.bytes(missing.sumOf { it.bytes })
                        )
                }
            }
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        when (collection) {
            CollectionState.NotSet ->
                CommandButton(stringResource(Res.string.collection_choose), null, onChooseCollection)
            is CollectionState.Ready -> {
                CommandButton(stringResource(Res.string.collection_recount), null, onRecount)
                CommandButton(stringResource(Res.string.collection_change), null, onChooseCollection)
            }
            else -> CommandButton(stringResource(Res.string.collection_change), null, onChooseCollection)
        }
        if (actions != null) {
            CommandButton(
                stringResource(Res.string.overview_choose_to_send), null,
                onClick = { if (missing.isEmpty()) actions.chooseSystemToSend() else choosing = true },
                dark = true
            )
        }
    }
    if (choosing && actions != null) {
        ChooseToSendDialog(missing, onSend = { choosing = false; actions.sendFolder(it.path) }, onOther = {
            choosing = false
            actions.chooseSystemToSend()
        }) { choosing = false }
    }
}

@Composable
internal fun ChooseToSendDialog(
    missing: List<CollectionSystem>,
    onSend: (CollectionSystem) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = AppButtonShape,
        title = { Text(stringResource(Res.string.overview_choose_to_send)) },
        text = {
            Column {
                Text(stringResource(Res.string.collection_send_hint), style = MaterialTheme.typography.bodyMedium)
                LazyColumn(
                    Modifier.padding(top = 10.dp).heightIn(max = 360.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    items(missing, key = { it.code }) { system ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                system.name, Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                Formatters.count(system.games), Modifier.width(64.dp),
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp, textAlign = TextAlign.End
                            )
                            Text(
                                Formatters.bytes(system.bytes), Modifier.width(84.dp).padding(end = 10.dp),
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp, textAlign = TextAlign.End
                            )
                            CommandButton(stringResource(Res.string.collection_send), null, { onSend(system) })
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { CommandButton(stringResource(Res.string.library_catalog_close), null, onDismiss) },
        dismissButton = { CommandButton(stringResource(Res.string.collection_other_folder), null, onOther) }
    )
}
