package io.github.raghavsatyadev.diagnostics.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun DiagnosticsConsentDialog(
  appName: String,
  onEnable: () -> Unit,
  onDecline: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDecline,
    title = { Text("Enable local crash & bug logs?") },
    text = {
      Column {
        Text(
          text =
            "If you opt in, $appName can save crash traces and recent redacted diagnostic logs " +
              "strictly on this device so you can include them when reporting a bug.",
          style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(10.dp))
        Text(
          text =
            "Nothing is ever uploaded automatically. You always review the redacted report and " +
              "explicitly choose whether to open a GitHub issue. You can change or clear this " +
              "anytime in Settings.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      Button(onClick = onEnable) {
        Text("Enable local logs")
      }
    },
    dismissButton = {
      TextButton(onClick = onDecline) {
        Text("Not now")
      }
    },
  )
}
