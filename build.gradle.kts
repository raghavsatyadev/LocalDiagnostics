plugins {
  alias(libs.plugins.kotlin.multiplatform) apply false
  alias(libs.plugins.kotlin.multiplatform.library) apply false
  alias(libs.plugins.compose.multiplatform) apply false
  alias(libs.plugins.compose.compiler) apply false
}

allprojects {
  group = "com.github.raghavsatyadev.LocalDiagnostics"
  version = "0.1.0"
}
