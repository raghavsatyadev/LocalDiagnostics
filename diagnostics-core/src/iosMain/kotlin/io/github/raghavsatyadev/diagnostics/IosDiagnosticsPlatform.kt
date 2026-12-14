package io.github.raghavsatyadev.diagnostics

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIPasteboard

class IosDiagnosticsPlatform : DiagnosticsPlatform {
  private val defaults = NSUserDefaults.standardUserDefaults
  private val inMemoryLogs = mutableListOf<String>()

  override val platformLabel: String
    get() {
      val device = UIDevice.currentDevice
      return "${device.systemName} ${device.systemVersion} (${device.model})"
    }

  override fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

  override fun formatTimestamp(epochMs: Long): String {
    val formatter =
      NSDateFormatter().apply {
        dateFormat = "yyyy-MM-dd HH:mm:ss z"
        locale = NSLocale("en_US_POSIX")
      }
    return formatter.stringFromDate(NSDate(timeIntervalSinceReferenceDate = (epochMs / 1000.0) - 978307200.0))
  }

  override fun readHasAskedConsent(): Boolean = defaults.boolForKey(KEY_HAS_ASKED)

  override fun readIsEnabled(): Boolean = defaults.boolForKey(KEY_ENABLED)

  override fun writeConsent(hasAsked: Boolean, enabled: Boolean) {
    defaults.setBool(hasAsked, KEY_HAS_ASKED)
    defaults.setBool(enabled, KEY_ENABLED)
  }

  override fun installCrashHandler(onCrash: (summary: String, stackTrace: String) -> Unit) {
    // iOS uncaught Kotlin exceptions can be wired via setUnhandledExceptionHook if desired.
  }

  override fun uninstallCrashHandler() {}

  override fun appendLogLine(line: String, maxBytes: Long) {
    inMemoryLogs.add(line)
    if (inMemoryLogs.size > 200) inMemoryLogs.removeAt(0)
  }

  override fun readRecentLogLines(maxLines: Int): List<String> = inMemoryLogs.takeLast(maxLines)

  override fun localLogBytes(): Long = inMemoryLogs.sumOf { it.length.toLong() + 1L }

  override fun saveCrashReport(report: CrashReport) {
    defaults.setObject(report.summary, KEY_CRASH_SUMMARY)
    defaults.setObject(report.stackTrace, KEY_CRASH_TRACE)
    defaults.setObject(report.formattedTime, KEY_CRASH_TIME)
    defaults.setDouble(report.timestampMs.toDouble(), KEY_CRASH_TS)
  }

  override fun readPendingCrash(): CrashReport? {
    val summary = defaults.stringForKey(KEY_CRASH_SUMMARY) ?: return null
    val trace = defaults.stringForKey(KEY_CRASH_TRACE) ?: ""
    val time = defaults.stringForKey(KEY_CRASH_TIME) ?: ""
    val ts = defaults.doubleForKey(KEY_CRASH_TS).toLong()
    return CrashReport(timestampMs = ts, formattedTime = time, summary = summary, stackTrace = trace)
  }

  override fun clearPendingCrash() {
    defaults.removeObjectForKey(KEY_CRASH_SUMMARY)
    defaults.removeObjectForKey(KEY_CRASH_TRACE)
    defaults.removeObjectForKey(KEY_CRASH_TIME)
    defaults.removeObjectForKey(KEY_CRASH_TS)
  }

  override fun clearAllLocalFiles() {
    inMemoryLogs.clear()
    clearPendingCrash()
  }

  override fun pruneOldFiles(maxRetentionDays: Int) {}

  override fun openUrl(url: String): Boolean {
    val nsUrl = NSURL.URLWithString(url) ?: return false
    UIApplication.sharedApplication.openURL(nsUrl, emptyMap<Any?, Any>(), null)
    return true
  }

  override fun copyToClipboard(label: String, text: String): Boolean {
    UIPasteboard.generalPasteboard.string = text
    return true
  }

  companion object {
    private const val KEY_HAS_ASKED = "local_diagnostics_has_asked"
    private const val KEY_ENABLED = "local_diagnostics_enabled"
    private const val KEY_CRASH_SUMMARY = "local_diagnostics_crash_summary"
    private const val KEY_CRASH_TRACE = "local_diagnostics_crash_trace"
    private const val KEY_CRASH_TIME = "local_diagnostics_crash_time"
    private const val KEY_CRASH_TS = "local_diagnostics_crash_ts"
  }
}
