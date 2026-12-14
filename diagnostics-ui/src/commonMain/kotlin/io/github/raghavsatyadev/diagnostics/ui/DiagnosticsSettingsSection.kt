package io.github.raghavsatyadev.diagnostics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.diagnostics.ReportKind

@Composable
fun DiagnosticsSettingsSection(modifier: Modifier = Modifier) {
  val state by DiagnosticsManager.state.collectAsState()

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = "Diagnostics & Feedback",
        style = MaterialTheme.typography.titleMedium,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = "Local crash & diagnostic logs",
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text =
              if (state.isEnabled) {
                "Stored only on this device (${formatBytes(state.localLogBytes)}). Never uploaded without your approval."
              } else {
                "Off. Enable to save crash traces & redacted logs locally for bug reports."
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.isEnabled,
          onCheckedChange = { DiagnosticsManager.setOptIn(it) },
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { DiagnosticsManager.openBugReport(ReportKind.BUG) },
          modifier = Modifier.weight(1f),
        ) {
          Text("Report Bug / Feedback")
        }
        if (state.isEnabled && state.localLogBytes > 0L) {
          OutlinedButton(onClick = { DiagnosticsManager.clearAllLocalData() }) {
            Text("Clear Logs")
          }
        }
      }
    }
  }
}

private fun formatBytes(bytes: Long): String =
  when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> "${bytes / (1024L * 1024L)} MB"
  }
