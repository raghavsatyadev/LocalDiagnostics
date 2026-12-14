package io.github.raghavsatyadev.diagnostics

/**
 * Scrubs common PII, local user paths, LAN IPs, emails, and auth tokens from logs and stack traces
 * before anything is previewed, copied, exported, or prefilled into a GitHub issue URL.
 */
object LogRedactor {
  private val windowsUserPath = Regex("""[A-Za-z]:\\Users\\[^\\\s"'<>|]+""")
  private val unixHomePath = Regex("""/(?:Users|home)/[^/\s"'<>|]+""")
  private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
  private val ipv4Regex = Regex("""\b(?:(?:10|127)\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b""")
  private val bearerRegex = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9\-._~+/]+=*""")
  private val secretParamRegex =
    Regex("""(?i)\b(token|api[_-]?key|secret|password|passwd|auth|cookie|session[_-]?id)\s*[:=]\s*[^\s&;,\"']+""")
  private val ghTokenRegex = Regex("""\b(?:ghp|gho|ghu|ghs|ghr|github_pat)_[A-Za-z0-9_]{16,}\b""")

  fun redact(input: String, extraPatterns: List<Regex> = emptyList()): String {
    if (input.isEmpty()) return input
    var out = input
    out = windowsUserPath.replace(out, """~""")
    out = unixHomePath.replace(out, """~""")
    out = bearerRegex.replace(out) { "${it.groupValues[1]} <REDACTED>" }
    out = ghTokenRegex.replace(out, "<REDACTED_TOKEN>")
    out = secretParamRegex.replace(out) { "${it.groupValues[1]}=<REDACTED>" }
    out = emailRegex.replace(out, "<REDACTED_EMAIL>")
    out = ipv4Regex.replace(out, "<REDACTED_IP>")
    for (pattern in extraPatterns) {
      out = pattern.replace(out, "<REDACTED>")
    }
    return out
  }
}
