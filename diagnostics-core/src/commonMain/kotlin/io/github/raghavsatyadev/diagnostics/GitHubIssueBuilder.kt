package io.github.raghavsatyadev.diagnostics

/**
 * Builds prefilled GitHub New Issue URLs with RFC 3986 encoding and a safe URL length budget.
 * When full logs exceed the URL budget, the URL body includes the summary + truncated trace and
 * instructs the user to paste the full redacted report (which the UI copies to clipboard).
 */
object GitHubIssueBuilder {
  private const val MAX_ENCODED_BODY_CHARS = 4800
  private const val HEX = "0123456789ABCDEF"

  fun build(
    config: DiagnosticsConfig,
    kind: ReportKind,
    title: String,
    userDescription: String,
    crashReport: CrashReport?,
    recentLogs: List<String>,
    includeDeviceInfo: Boolean,
    includeCrashTrace: Boolean,
    includeLogs: Boolean,
  ): GitHubIssuePayload {
    val cleanTitle =
      LogRedactor.redact(title.trim().ifEmpty { defaultTitle(kind, crashReport) }, config.extraRedactionPatterns)
        .take(120)

    val fullMarkdown =
      buildMarkdown(
        config = config,
        kind = kind,
        userDescription = userDescription,
        crashReport = crashReport,
        recentLogs = recentLogs,
        includeDeviceInfo = includeDeviceInfo,
        includeCrashTrace = includeCrashTrace,
        includeLogs = includeLogs,
        maxStackChars = Int.MAX_VALUE,
        maxLogLines = recentLogs.size,
      )

    var encodedBody = encode(fullMarkdown)
    var wasTruncated = false

    if (encodedBody.length > MAX_ENCODED_BODY_CHARS) {
      wasTruncated = true
      val compact =
        buildMarkdown(
          config = config,
          kind = kind,
          userDescription = userDescription,
          crashReport = crashReport,
          recentLogs = recentLogs,
          includeDeviceInfo = includeDeviceInfo,
          includeCrashTrace = includeCrashTrace,
          includeLogs = includeLogs,
          maxStackChars = 1200,
          maxLogLines = 15,
          truncationNotice =
            "Full redacted diagnostics were copied to your clipboard (too long for a URL). Paste below if needed.",
        )
      encodedBody = encode(compact)
      if (encodedBody.length > MAX_ENCODED_BODY_CHARS) {
        val minimal =
          buildMarkdown(
            config = config,
            kind = kind,
            userDescription = userDescription,
            crashReport = crashReport,
            recentLogs = emptyList(),
            includeDeviceInfo = includeDeviceInfo,
            includeCrashTrace = false,
            includeLogs = false,
            maxStackChars = 0,
            maxLogLines = 0,
            truncationNotice =
              "Full redacted diagnostics were copied to your clipboard (too long for a URL). Paste them here before submitting.",
          )
        encodedBody = encode(minimal)
      }
    }

    val repo = config.githubRepo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
    val url =
      "https://github.com/$repo/issues/new" +
        "?labels=${encode(kind.githubLabel)}" +
        "&title=${encode(cleanTitle)}" +
        "&body=$encodedBody"

    return GitHubIssuePayload(
      url = url,
      title = cleanTitle,
      fullMarkdown = fullMarkdown,
      wasTruncated = wasTruncated,
    )
  }

  private fun defaultTitle(kind: ReportKind, crashReport: CrashReport?): String =
    when {
      crashReport != null -> "[Crash] ${crashReport.summary.take(80)}"
      kind == ReportKind.FEEDBACK -> "[Feedback] "
      else -> "[Bug] "
    }

  private fun buildMarkdown(
    config: DiagnosticsConfig,
    kind: ReportKind,
    userDescription: String,
    crashReport: CrashReport?,
    recentLogs: List<String>,
    includeDeviceInfo: Boolean,
    includeCrashTrace: Boolean,
    includeLogs: Boolean,
    maxStackChars: Int,
    maxLogLines: Int,
    truncationNotice: String? = null,
  ): String = buildString {
    appendLine("## Summary")
    val desc = LogRedactor.redact(userDescription.trim(), config.extraRedactionPatterns)
    if (desc.isNotEmpty()) {
      appendLine(desc)
    } else {
      appendLine(
        when (kind) {
          ReportKind.CRASH -> "The app crashed unexpectedly."
          ReportKind.BUG -> "_Describe what happened and how to reproduce it._"
          ReportKind.FEEDBACK -> "_Share your feedback or suggestion._"
        }
      )
    }

    if (includeDeviceInfo) {
      appendLine()
      appendLine("## Environment")
      appendLine("- **App:** ${config.appName} ${config.appVersion}")
      if (config.platformLabel.isNotBlank()) {
        appendLine("- **Platform:** ${LogRedactor.redact(config.platformLabel, config.extraRedactionPatterns)}")
      }
    }

    if (includeCrashTrace && crashReport != null) {
      appendLine()
      appendLine("## Crash Details")
      appendLine("- **Time:** ${crashReport.formattedTime}")
      if (crashReport.isNativeOrAnr) appendLine("- **Type:** Native crash / ANR")
      if (crashReport.isCrashLoop) appendLine("- **Note:** Repeated crash detected within 30s")
      appendLine("- **Error:** `${LogRedactor.redact(crashReport.summary, config.extraRedactionPatterns)}`")
      if (maxStackChars > 0 && crashReport.stackTrace.isNotBlank()) {
        val redactedTrace = LogRedactor.redact(crashReport.stackTrace.trim(), config.extraRedactionPatterns)
        val trace =
          if (redactedTrace.length > maxStackChars) {
            redactedTrace.take(maxStackChars) + "\n... (truncated)"
          } else {
            redactedTrace
          }
        appendLine()
        appendLine("<details><summary>Stack trace</summary>")
        appendLine()
        appendLine("```text")
        appendLine(trace)
        appendLine("```")
        appendLine("</details>")
      }
    }

    if (includeLogs && recentLogs.isNotEmpty() && maxLogLines > 0) {
      val tail = recentLogs.takeLast(maxLogLines)
      val redactedLogs = tail.joinToString("\n") { LogRedactor.redact(it, config.extraRedactionPatterns) }
      appendLine()
      appendLine("<details><summary>Recent local logs (${tail.size} lines, redacted)</summary>")
      appendLine()
      appendLine("```text")
      appendLine(redactedLogs)
      appendLine("```")
      appendLine("</details>")
    }

    if (truncationNotice != null) {
      appendLine()
      appendLine("> $truncationNotice")
    }
  }.trimEnd()

  fun encode(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
      val c = b.toInt() and 0xFF
      val ch = c.toChar()
      if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-_.~") {
        append(ch)
      } else {
        append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
      }
    }
  }
}
