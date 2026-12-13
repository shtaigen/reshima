// Plugin versions live in gradle/libs.versions.toml.
// The Compose compiler plugin declared here also pins the built-in Kotlin (KGP) version (ADR-012).
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.google.services) apply false
}
