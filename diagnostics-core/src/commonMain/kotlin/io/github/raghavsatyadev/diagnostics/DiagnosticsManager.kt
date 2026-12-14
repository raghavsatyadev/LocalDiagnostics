package io.github.raghavsatyadev.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Strictly opt-in, local-only diagnostics & crash manager.
 *
 * Nothing is logged to disk, no crash handler persists files, and no network call is ever made
 * until the user explicitly opts in and approves opening a GitHub issue.
 */
object DiagnosticsManager {
  private const val CRASH_LOOP_WINDOW_MS = 30_000L

  private val _state = MutableStateFlow(DiagnosticsState())
  val state: StateFlow<DiagnosticsState> = _state.asStateFlow()

  private var config: DiagnosticsConfig? = null
  private var platform: DiagnosticsPlatform? = null
  private val ringBuffer = ArrayDeque<LogEntry>()
  private var lastCrashTimestampMs: Long = 0L

  fun initialize(
    config: DiagnosticsConfig,
    platform: DiagnosticsPlatform,
    promptOnFirstRun: Boolean = true,
  ) {
    val resolvedConfig =
      if (config.platformLabel.isBlank()) config.copy(platformLabel = platform.platformLabel) else config
    this.config = resolvedConfig
    this.platform = platform

    val hasAsked = platform.readHasAskedConsent()
    val enabled = hasAsked && platform.readIsEnabled()

    if (enabled) {
      platform.pruneOldFiles(resolvedConfig.maxRetentionDays)
      installHandlerInternal(platform)
    } else {
      platform.uninstallCrashHandler()
    }

    val pendingCrash =
      if (enabled) {
        platform.readPendingCrash() ?: platform.checkExternalCrash(enabled = true)
      } else {
        null
      }

    _state.value =
      DiagnosticsState(
        initialized = true,
        hasAskedConsent = hasAsked,
        isEnabled = enabled,
        showConsentPrompt = promptOnFirstRun && !hasAsked,
        pendingCrash = pendingCrash,
        localLogBytes = if (enabled) platform.localLogBytes() else 0L,
        localLogEntryCount = ringBuffer.size,
      )
  }

  fun currentConfig(): DiagnosticsConfig? = config

  fun setOptIn(enabled: Boolean) {
    val p = platform ?: return
    val cfg = config ?: return
    p.writeConsent(hasAsked = true, enabled = enabled)
    if (enabled) {
      p.pruneOldFiles(cfg.maxRetentionDays)
      installHandlerInternal(p)
    } else {
      p.uninstallCrashHandler()
      ringBuffer.clear()
      p.clearAllLocalFiles()
    }
    _state.update {
      it.copy(
        hasAskedConsent = true,
        isEnabled = enabled,
        showConsentPrompt = false,
        pendingCrash = if (enabled) it.pendingCrash else null,
        localLogBytes = if (enabled) p.localLogBytes() else 0L,
        localLogEntryCount = ringBuffer.size,
      )
    }
  }

  fun dismissConsentPrompt() {
    setOptIn(false)
  }

  fun showConsentPrompt() {
    _state.update { it.copy(showConsentPrompt = true) }
  }

  fun log(level: LogLevel, tag: String, message: String, throwable: Throwable? = null) {
    val cfg = config ?: return
    val p = platform ?: return
    if (!_state.value.isEnabled) return

    val fullMessage =
      if (throwable != null) {
        "$message\n${throwable.stackTraceToString()}"
      } else {
        message
      }
    val redacted = LogRedactor.redact(fullMessage, cfg.extraRedactionPatterns)
    val entry = LogEntry(timestampMs = p.nowMs(), level = level, tag = tag, message = redacted)

    if (ringBuffer.size >= cfg.maxLogEntries) {
      ringBuffer.removeFirst()
    }
    ringBuffer.addLast(entry)
    p.appendLogLine(entry.formatLine(), cfg.maxLogFileBytes)

    _state.update {
      it.copy(
        localLogBytes = p.localLogBytes(),
        localLogEntryCount = ringBuffer.size,
      )
    }
  }

  fun recordNonFatal(tag: String, message: String, throwable: Throwable? = null) {
    log(LogLevel.ERROR, tag, message, throwable)
  }

  fun openBugReport(
    kind: ReportKind = ReportKind.BUG,
    initialTitle: String = "",
    initialDescription: String = "",
    crashReport: CrashReport? = null,
  ) {
    _state.update {
      it.copy(
        activeBugReport =
          BugReportDraft(
            kind = kind,
            initialTitle = initialTitle,
            initialDescription = initialDescription,
            crashReport = crashReport,
          )
      )
    }
  }

  fun closeBugReport() {
    _state.update { it.copy(activeBugReport = null) }
  }

  fun dismissAndDeletePendingCrash() {
    platform?.clearPendingCrash()
    _state.update { it.copy(pendingCrash = null) }
  }

  fun promotePendingCrashToBugReport() {
    val crash = _state.value.pendingCrash ?: return
    _state.update {
      it.copy(
        pendingCrash = null,
        activeBugReport =
          BugReportDraft(
            kind = ReportKind.CRASH,
            initialTitle = "[Crash] ${crash.summary.take(80)}",
            initialDescription = "",
            crashReport = crash,
          ),
      )
    }
  }

  fun recentRedactedLogs(maxLines: Int = 120): List<String> {
    val cfg = config ?: return emptyList()
    val p = platform ?: return emptyList()
    if (!_state.value.isEnabled) return emptyList()
    val fromDisk = p.readRecentLogLines(maxLines)
    val source = if (fromDisk.isNotEmpty()) fromDisk else ringBuffer.takeLast(maxLines).map { it.formatLine() }
    return source.map { LogRedactor.redact(it, cfg.extraRedactionPatterns) }
  }

  fun buildIssuePayload(
    kind: ReportKind,
    title: String,
    userDescription: String,
    crashReport: CrashReport?,
    includeDeviceInfo: Boolean,
    includeCrashTrace: Boolean,
    includeLogs: Boolean,
  ): GitHubIssuePayload? {
    val cfg = config ?: return null
    val logs = if (includeLogs && _state.value.isEnabled) recentRedactedLogs() else emptyList()
    return GitHubIssueBuilder.build(
      config = cfg,
      kind = kind,
      title = title,
      userDescription = userDescription,
      crashReport = crashReport,
      recentLogs = logs,
      includeDeviceInfo = includeDeviceInfo,
      includeCrashTrace = includeCrashTrace,
      includeLogs = includeLogs && _state.value.isEnabled,
    )
  }

  fun submitToGitHub(payload: GitHubIssuePayload): Boolean {
    val p = platform ?: return false
    if (payload.wasTruncated) {
      p.copyToClipboard("${config?.appName ?: "App"} Diagnostic Report", payload.fullMarkdown)
    }
    val opened = p.openUrl(payload.url)
    if (opened) {
      p.clearPendingCrash()
      _state.update {
        it.copy(
          activeBugReport = null,
          pendingCrash = null,
          lastStatusMessage =
            if (payload.wasTruncated) "Opened GitHub. Full redacted logs copied to clipboard."
            else "Opened GitHub issue in browser.",
        )
      }
    }
    return opened
  }

  fun copyReportToClipboard(payload: GitHubIssuePayload): Boolean {
    val p = platform ?: return false
    val ok = p.copyToClipboard("${config?.appName ?: "App"} Diagnostic Report", payload.fullMarkdown)
    if (ok) {
      _state.update { it.copy(lastStatusMessage = "Redacted report copied to clipboard.") }
    }
    return ok
  }

  fun exportReportLocally(payload: GitHubIssuePayload): String? {
    val p = platform ?: return null
    val appSlug = (config?.appName ?: "app").lowercase().replace(Regex("[^a-z0-9]+"), "-")
    val path = p.exportReportFile("$appSlug-diagnostics-${p.nowMs()}.txt", payload.fullMarkdown)
    if (path != null) {
      _state.update { it.copy(lastStatusMessage = "Saved locally: $path") }
    }
    return path
  }

  fun clearAllLocalData() {
    val p = platform ?: return
    ringBuffer.clear()
    p.clearAllLocalFiles()
    _state.update {
      it.copy(
        pendingCrash = null,
        localLogBytes = 0L,
        localLogEntryCount = 0,
        lastStatusMessage = "Local logs cleared.",
      )
    }
  }

  fun clearStatusMessage() {
    _state.update { it.copy(lastStatusMessage = null) }
  }

  private fun installHandlerInternal(p: DiagnosticsPlatform) {
    p.installCrashHandler { summary, stackTrace ->
      if (!_state.value.isEnabled) return@installCrashHandler
      val now = p.nowMs()
      val isLoop = lastCrashTimestampMs > 0L && (now - lastCrashTimestampMs) < CRASH_LOOP_WINDOW_MS
      lastCrashTimestampMs = now
      val cfg = config
      val redactedSummary = LogRedactor.redact(summary, cfg?.extraRedactionPatterns ?: emptyList())
      val redactedTrace = LogRedactor.redact(stackTrace, cfg?.extraRedactionPatterns ?: emptyList())
      p.saveCrashReport(
        CrashReport(
          timestampMs = now,
          formattedTime = p.formatTimestamp(now),
          summary = redactedSummary,
          stackTrace = redactedTrace,
          isNativeOrAnr = false,
          isCrashLoop = isLoop,
        )
      )
    }
  }
}
