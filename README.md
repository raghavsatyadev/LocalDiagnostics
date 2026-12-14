# LocalDiagnostics

Strictly opt-in, local-only crash capture, redacted diagnostic logging, and prefilled GitHub Issue reporting for Kotlin Multiplatform and Compose Multiplatform apps (Android, Desktop JVM, iOS).

## Guarantees
- **Opt-in before capture:** Nothing is logged to disk and no crash handler persists files until the user explicitly opts in.
- **Local-only:** Zero telemetry, zero background network calls.
- **Redacted & previewed:** Scrubs user home paths, emails, private LAN IPs, and auth tokens before previewing, copying, or opening a prefilled GitHub issue URL.
- **Long-log fallback:** Automatically copies the full redacted report to clipboard if it exceeds GitHub's URL length budget.

## Usage

Add `mavenLocal()` / `maven("https://jitpack.io")` and depend on:

```kotlin
implementation("com.github.raghavsatyadev.LocalDiagnostics:diagnostics-core:0.1.0")
implementation("com.github.raghavsatyadev.LocalDiagnostics:diagnostics-ui:0.1.0")
```

Initialize on startup, wrap your root UI with `DiagnosticsHost()`, and place `DiagnosticsSettingsSection()` in Settings.
