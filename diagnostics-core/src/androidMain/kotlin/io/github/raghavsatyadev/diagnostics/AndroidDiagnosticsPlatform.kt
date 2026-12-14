package io.github.raghavsatyadev.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AndroidDiagnosticsPlatform(
  context: Context,
  private val customUrlOpener: ((String) -> Boolean)? = null,
) : DiagnosticsPlatform {
  private val appContext = context.applicationContext
  private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val dir = File(appContext.filesDir, "diagnostics")
  private val logFile = File(dir, "app.log")
  private val crashFile = File(dir, "pending_crash.txt")

  private var previousHandler: Thread.UncaughtExceptionHandler? = null
  private var installedHandler: Thread.UncaughtExceptionHandler? = null

  override val platformLabel: String
    get() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL})"

  override fun nowMs(): Long = System.currentTimeMillis()

  override fun formatTimestamp(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(epochMs))

  override fun readHasAskedConsent(): Boolean = prefs.getBoolean(KEY_HAS_ASKED, false)

  override fun readIsEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

  override fun writeConsent(hasAsked: Boolean, enabled: Boolean) {
    val editor = prefs.edit().putBoolean(KEY_HAS_ASKED, hasAsked).putBoolean(KEY_ENABLED, enabled)
    if (enabled && prefs.getLong(KEY_LAST_EXIT_INFO_TS, 0L) == 0L) {
      editor.putLong(KEY_LAST_EXIT_INFO_TS, nowMs())
    }
    editor.apply()
  }

  override fun installCrashHandler(onCrash: (summary: String, stackTrace: String) -> Unit) {
    if (installedHandler != null) return
    val prev = Thread.getDefaultUncaughtExceptionHandler()
    previousHandler = prev
    val handler =
      Thread.UncaughtExceptionHandler { thread, throwable ->
        try {
          val sw = StringWriter()
          throwable.printStackTrace(PrintWriter(sw))
          val summary = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
          onCrash(summary, sw.toString())
        } catch (_: Throwable) {
        }
        prev?.uncaughtException(thread, throwable)
      }
    installedHandler = handler
    Thread.setDefaultUncaughtExceptionHandler(handler)
  }

  override fun uninstallCrashHandler() {
    if (installedHandler != null && Thread.getDefaultUncaughtExceptionHandler() === installedHandler) {
      Thread.setDefaultUncaughtExceptionHandler(previousHandler)
    }
    installedHandler = null
    previousHandler = null
  }

  override fun appendLogLine(line: String, maxBytes: Long) {
    try {
      if (!dir.exists()) dir.mkdirs()
      if (logFile.exists() && logFile.length() > maxBytes) {
        val tail = logFile.readLines().takeLast(120)
        logFile.writeText(tail.joinToString("\n") + "\n")
      }
      logFile.appendText(line + "\n")
    } catch (_: Throwable) {
    }
  }

  override fun readRecentLogLines(maxLines: Int): List<String> =
    try {
      if (logFile.exists()) logFile.readLines().takeLast(maxLines) else emptyList()
    } catch (_: Throwable) {
      emptyList()
    }

  override fun localLogBytes(): Long =
    try {
      var total = 0L
      if (logFile.exists()) total += logFile.length()
      if (crashFile.exists()) total += crashFile.length()
      total
    } catch (_: Throwable) {
      0L
    }

  override fun saveCrashReport(report: CrashReport) {
    try {
      if (!dir.exists()) dir.mkdirs()
      val prevTs = prefs.getLong(KEY_LAST_CRASH_TS, 0L)
      val isLoop = report.isCrashLoop || (prevTs > 0L && (report.timestampMs - prevTs) < 30_000L)
      prefs.edit().putLong(KEY_LAST_CRASH_TS, report.timestampMs).commit()
      val serialized = buildString {
        appendLine("TS=${report.timestampMs}")
        appendLine("TIME=${report.formattedTime}")
        appendLine("NATIVE=${report.isNativeOrAnr}")
        appendLine("LOOP=$isLoop")
        appendLine("SUMMARY=${report.summary.replace("\n", " ")}")
        appendLine("---TRACE---")
        append(report.stackTrace)
      }
      crashFile.writeText(serialized)
    } catch (_: Throwable) {
    }
  }

  override fun readPendingCrash(): CrashReport? {
    if (!crashFile.exists()) return null
    return try {
      val text = crashFile.readText()
      val sep = text.indexOf("\n---TRACE---\n")
      if (sep < 0) return null
      val header = text.substring(0, sep).lines().associate { line ->
        val idx = line.indexOf('=')
        if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else "" to ""
      }
      val trace = text.substring(sep + "\n---TRACE---\n".length)
      CrashReport(
        timestampMs = header["TS"]?.toLongOrNull() ?: 0L,
        formattedTime = header["TIME"].orEmpty(),
        summary = header["SUMMARY"].orEmpty().ifBlank { "Unhandled exception" },
        stackTrace = trace,
        isNativeOrAnr = header["NATIVE"] == "true",
        isCrashLoop = header["LOOP"] == "true",
      )
    } catch (_: Throwable) {
      null
    }
  }

  override fun clearPendingCrash() {
    try {
      if (crashFile.exists()) crashFile.delete()
    } catch (_: Throwable) {
    }
  }

  override fun checkExternalCrash(enabled: Boolean): CrashReport? {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    return try {
      val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
      val lastSeen = prefs.getLong(KEY_LAST_EXIT_INFO_TS, 0L)
      val reasons = am.getHistoricalProcessExitReasons(appContext.packageName, 0, 5)
      val match =
        reasons.firstOrNull { info ->
          info.timestamp > lastSeen &&
            (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
              info.reason == ApplicationExitInfo.REASON_ANR)
        } ?: return null

      prefs.edit().putLong(KEY_LAST_EXIT_INFO_TS, match.timestamp).apply()
      val kindLabel =
        if (match.reason == ApplicationExitInfo.REASON_ANR) "ANR (Application Not Responding)"
        else "Native crash (signal ${match.status})"
      val trace =
        try {
          match.traceInputStream?.bufferedReader()?.use { it.readText().take(6000) }.orEmpty()
        } catch (_: Throwable) {
          ""
        }
      val desc = match.description?.takeIf { it.isNotBlank() } ?: kindLabel
      val report =
        CrashReport(
          timestampMs = match.timestamp,
          formattedTime = formatTimestamp(match.timestamp),
          summary = desc,
          stackTrace = trace.ifBlank { "$kindLabel\nDescription: $desc" },
          isNativeOrAnr = true,
          isCrashLoop = false,
        )
      saveCrashReport(report)
      report
    } catch (_: Throwable) {
      null
    }
  }

  override fun clearAllLocalFiles() {
    try {
      if (dir.exists()) {
        dir.listFiles()?.forEach { it.delete() }
      }
    } catch (_: Throwable) {
    }
  }

  override fun pruneOldFiles(maxRetentionDays: Int) {
    try {
      if (!dir.exists()) return
      val cutoff = nowMs() - maxRetentionDays * 24L * 60L * 60L * 1000L
      dir.listFiles()?.forEach { file ->
        if (file.lastModified() in 1 until cutoff) {
          file.delete()
        }
      }
    } catch (_: Throwable) {
    }
  }

  override fun openUrl(url: String): Boolean {
    customUrlOpener?.let { return it(url) }
    return try {
      val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      appContext.startActivity(intent)
      true
    } catch (_: Throwable) {
      false
    }
  }

  override fun copyToClipboard(label: String, text: String): Boolean =
    try {
      val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      cm?.setPrimaryClip(ClipData.newPlainText(label, text))
      cm != null
    } catch (_: Throwable) {
      false
    }

  override fun exportReportFile(fileName: String, content: String): String? =
    try {
      if (!dir.exists()) dir.mkdirs()
      val out = File(dir, fileName)
      out.writeText(content)
      out.absolutePath
    } catch (_: Throwable) {
      null
    }

  companion object {
    private const val PREFS_NAME = "local_diagnostics_prefs"
    private const val KEY_HAS_ASKED = "has_asked_consent"
    private const val KEY_ENABLED = "diagnostics_enabled"
    private const val KEY_LAST_CRASH_TS = "last_crash_ts"
    private const val KEY_LAST_EXIT_INFO_TS = "last_exit_info_ts"
  }
}
