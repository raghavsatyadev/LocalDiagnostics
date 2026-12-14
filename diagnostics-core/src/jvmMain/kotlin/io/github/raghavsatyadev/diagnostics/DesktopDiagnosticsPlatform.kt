package io.github.raghavsatyadev.diagnostics

import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

class DesktopDiagnosticsPlatform(
  appId: String,
  private val customUrlOpener: ((String) -> Boolean)? = null,
) : DiagnosticsPlatform {
  private val dir: File = resolveAppDir(appId)
  private val prefsFile = File(dir, "consent.properties")
  private val logFile = File(dir, "app.log")
  private val crashFile = File(dir, "pending_crash.txt")

  private var previousHandler: Thread.UncaughtExceptionHandler? = null
  private var installedHandler: Thread.UncaughtExceptionHandler? = null

  override val platformLabel: String
    get() =
      "${System.getProperty("os.name", "Desktop")} ${System.getProperty("os.version", "")} " +
        "(JVM ${System.getProperty("java.version", "")}, ${System.getProperty("os.arch", "")})"

  override fun nowMs(): Long = System.currentTimeMillis()

  override fun formatTimestamp(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(epochMs))

  override fun readHasAskedConsent(): Boolean = loadProps().getProperty(KEY_HAS_ASKED) == "true"

  override fun readIsEnabled(): Boolean = loadProps().getProperty(KEY_ENABLED) == "true"

  override fun writeConsent(hasAsked: Boolean, enabled: Boolean) {
    val props = loadProps()
    props.setProperty(KEY_HAS_ASKED, hasAsked.toString())
    props.setProperty(KEY_ENABLED, enabled.toString())
    saveProps(props)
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
      val props = loadProps()
      val prevTs = props.getProperty(KEY_LAST_CRASH_TS)?.toLongOrNull() ?: 0L
      val isLoop = report.isCrashLoop || (prevTs > 0L && (report.timestampMs - prevTs) < 30_000L)
      props.setProperty(KEY_LAST_CRASH_TS, report.timestampMs.toString())
      saveProps(props)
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

  override fun clearAllLocalFiles() {
    try {
      if (logFile.exists()) logFile.delete()
      if (crashFile.exists()) crashFile.delete()
      dir.listFiles()?.filter { it.name.endsWith(".txt") && it.name != prefsFile.name }?.forEach { it.delete() }
    } catch (_: Throwable) {
    }
  }

  override fun pruneOldFiles(maxRetentionDays: Int) {
    try {
      if (!dir.exists()) return
      val cutoff = nowMs() - maxRetentionDays * 24L * 60L * 60L * 1000L
      dir.listFiles()?.forEach { file ->
        if (file.name != prefsFile.name && file.lastModified() in 1 until cutoff) {
          file.delete()
        }
      }
    } catch (_: Throwable) {
    }
  }

  override fun openUrl(url: String): Boolean {
    customUrlOpener?.let { return it(url) }
    return try {
      if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(URI(url))
        true
      } else {
        val os = System.getProperty("os.name", "").lowercase()
        val cmd =
          when {
            os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
            os.contains("mac") -> listOf("open", url)
            else -> listOf("xdg-open", url)
          }
        ProcessBuilder(cmd).start()
        true
      }
    } catch (_: Throwable) {
      false
    }
  }

  override fun copyToClipboard(label: String, text: String): Boolean =
    try {
      Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
      true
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

  private fun loadProps(): Properties {
    val props = Properties()
    if (prefsFile.exists()) {
      try {
        prefsFile.inputStream().use { props.load(it) }
      } catch (_: Throwable) {
      }
    }
    return props
  }

  private fun saveProps(props: Properties) {
    try {
      if (!dir.exists()) dir.mkdirs()
      prefsFile.outputStream().use { props.store(it, "LocalDiagnostics consent") }
    } catch (_: Throwable) {
    }
  }

  companion object {
    private const val KEY_HAS_ASKED = "has_asked_consent"
    private const val KEY_ENABLED = "diagnostics_enabled"
    private const val KEY_LAST_CRASH_TS = "last_crash_ts"

    private fun resolveAppDir(appId: String): File {
      val safeId = appId.lowercase().replace(Regex("[^a-z0-9._-]+"), "-")
      val os = System.getProperty("os.name", "").lowercase()
      val base =
        when {
          os.contains("win") ->
            System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
              ?: File(System.getProperty("user.home"), "AppData/Local")
          os.contains("mac") -> File(System.getProperty("user.home"), "Library/Application Support")
          else ->
            System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
              ?: File(System.getProperty("user.home"), ".local/share")
        }
      return File(File(base, safeId), "diagnostics")
    }
  }
}
