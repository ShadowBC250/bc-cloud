package com.drdisagree.teledrive.presentation.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.home.SpeedChart
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.panel_collapse
import com.drdisagree.teledrive.resources.panel_pause_all
import com.drdisagree.teledrive.resources.panel_resume_all
import com.drdisagree.teledrive.resources.panel_title
import com.drdisagree.teledrive.resources.shell_eta
import com.drdisagree.teledrive.resources.shell_progress
import com.drdisagree.teledrive.resources.transfers_no_transfers
import org.jetbrains.compose.resources.stringResource

/**
 * Top of the transfers panel: the totals, "Pausar tudo" / "Continuar tudo", "Recolher", and the speed
 * of the last hour. The list itself is the usual transfers screen below it, with "Enviar de novo" on
 * each transfer that stopped.
 */
@Composable
fun TransfersPanelHeader(
    transfers: ShellTransfers,
    speed: List<Long>,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onCollapse: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.panel_title), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (transfers.count == 0) {
                    stringResource(Res.string.transfers_no_transfers)
                } else {
                    stringResource(
                        Res.string.shell_progress,
                        Formatters.bytes(transfers.doneBytes),
                        Formatters.bytes(transfers.totalBytes),
                        Formatters.speed(transfers.bytesPerSecond)
                    )
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 4.dp)
            )
            transfers.etaSeconds?.let {
                Text(
                    stringResource(Res.string.shell_eta, Formatters.eta(it)),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CommandButton(stringResource(Res.string.panel_pause_all), Icons.Outlined.Pause, onPauseAll, dark = true)
                CommandButton(stringResource(Res.string.panel_resume_all), Icons.Outlined.PlayArrow, onResumeAll)
                CommandButton(stringResource(Res.string.panel_collapse), Icons.Outlined.KeyboardArrowDown, onCollapse)
            }
        }
        SpeedChart(speed, Modifier.width(320.dp))
    }
}
