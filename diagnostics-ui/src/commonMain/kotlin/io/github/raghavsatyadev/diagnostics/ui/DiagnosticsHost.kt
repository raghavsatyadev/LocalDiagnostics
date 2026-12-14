package io.github.raghavsatyadev.diagnostics.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.raghavsatyadev.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.diagnostics.GitHubIssuePayload

/**
 * Drop-in host composable that displays the opt-in consent prompt, pending crash dialog, and
 * manual bug/feedback dialog whenever active in [DiagnosticsManager].
 */
@Composable
fun DiagnosticsHost(
  onSafeReset: (() -> Unit)? = null,
  onSubmitGitHubOverride: ((GitHubIssuePayload) -> Unit)? = null,
) {
  val state by DiagnosticsManager.state.collectAsState()
  val appName = DiagnosticsManager.currentConfig()?.appName ?: "This app"

  if (state.showConsentPrompt) {
    DiagnosticsConsentDialog(
      appName = appName,
      onEnable = { DiagnosticsManager.setOptIn(true) },
      onDecline = { DiagnosticsManager.dismissConsentPrompt() },
    )
    return
  }

  val crash = state.pendingCrash
  if (crash != null) {
    CrashReportDialog(
      appName = appName,
      crashReport = crash,
      onReportOnGitHub = { DiagnosticsManager.promotePendingCrashToBugReport() },
      onCopyTrace = {
        DiagnosticsManager.buildIssuePayload(
          kind = io.github.raghavsatyadev.diagnostics.ReportKind.CRASH,
          title = "[Crash] ${crash.summary.take(80)}",
          userDescription = "",
          crashReport = crash,
          includeDeviceInfo = true,
          includeCrashTrace = true,
          includeLogs = state.isEnabled,
        )?.let { DiagnosticsManager.copyReportToClipboard(it) }
      },
      onDismissAndDelete = { DiagnosticsManager.dismissAndDeletePendingCrash() },
      onSafeReset = onSafeReset,
    )
    return
  }

  val draft = state.activeBugReport
  if (draft != null) {
    BugReportDialog(
      draft = draft,
      logsOptedIn = state.isEnabled,
      onSubmitGitHub = { payload ->
        if (onSubmitGitHubOverride != null) {
          onSubmitGitHubOverride(payload)
        } else {
          DiagnosticsManager.submitToGitHub(payload)
        }
      },
      onCopyReport = { DiagnosticsManager.copyReportToClipboard(it) },
      onDismiss = { DiagnosticsManager.closeBugReport() },
    )
  }
}
