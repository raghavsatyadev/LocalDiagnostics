package io.github.raghavsatyadev.diagnostics

data class DiagnosticsConfig(
  val appName: String,
  val appVersion: String,
  val githubRepo: String,
  val platformLabel: String = "",
  val maxLogEntries: Int = 200,
  val maxLogFileBytes: Long = 512 * 1024L,
  val maxRetentionDays: Int = 7,
  val extraRedactionPatterns: List<Regex> = emptyList(),
)

enum class LogLevel(val short: String) {
  DEBUG("D"),
  INFO("I"),
  WARN("W"),
  ERROR("E"),
}

data class LogEntry(
  val timestampMs: Long,
  val level: LogLevel,
  val tag: String,
  val message: String,
) {
  fun formatLine(): String = "[$timestampMs] ${level.short}/$tag: $message"
}

enum class ReportKind(val label: String, val githubLabel: String) {
  CRASH("Crash", "bug,crash"),
  BUG("Bug", "bug"),
  FEEDBACK("Feedback", "enhancement"),
}

data class CrashReport(
  val timestampMs: Long,
  val formattedTime: String,
  val summary: String,
  val stackTrace: String,
  val isNativeOrAnr: Boolean = false,
  val isCrashLoop: Boolean = false,
)

data class GitHubIssuePayload(
  val url: String,
  val title: String,
  val fullMarkdown: String,
  val wasTruncated: Boolean,
)

data class BugReportDraft(
  val kind: ReportKind = ReportKind.BUG,
  val initialTitle: String = "",
  val initialDescription: String = "",
  val crashReport: CrashReport? = null,
)

data class DiagnosticsState(
  val initialized: Boolean = false,
  val hasAskedConsent: Boolean = false,
  val isEnabled: Boolean = false,
  val showConsentPrompt: Boolean = false,
  val pendingCrash: CrashReport? = null,
  val activeBugReport: BugReportDraft? = null,
  val localLogBytes: Long = 0L,
  val localLogEntryCount: Int = 0,
  val lastStatusMessage: String? = null,
)

interface DiagnosticsPlatform {
  val platformLabel: String
  fun nowMs(): Long
  fun formatTimestamp(epochMs: Long): String
  fun readHasAskedConsent(): Boolean
  fun readIsEnabled(): Boolean
  fun writeConsent(hasAsked: Boolean, enabled: Boolean)
  fun installCrashHandler(onCrash: (summary: String, stackTrace: String) -> Unit)
  fun uninstallCrashHandler()
  fun appendLogLine(line: String, maxBytes: Long)
  fun readRecentLogLines(maxLines: Int): List<String>
  fun localLogBytes(): Long
  fun saveCrashReport(report: CrashReport)
  fun readPendingCrash(): CrashReport?
  fun clearPendingCrash()
  fun checkExternalCrash(enabled: Boolean): CrashReport? = null
  fun clearAllLocalFiles()
  fun pruneOldFiles(maxRetentionDays: Int)
  fun openUrl(url: String): Boolean
  fun copyToClipboard(label: String, text: String): Boolean
  fun exportReportFile(fileName: String, content: String): String? = null
}
