# Android module rules

The Android app of Reshima: Kotlin, Jetpack Compose, Material 3, one `:app` module, one Activity.

## Sources of truth
- Stack, versions, SDK levels, layout, backup and CI: ADR-012 (`docs/decisions.md`).
- Languages and RTL: ADR-013.
- Application id `io.github.shtaigen.shoppinglist` never changes (ADR-018). `google-services.json` lives only at `android/app/` (ADR-019).

## Build files
- Every version (libraries, plugins, SDK levels) is in `gradle/libs.versions.toml`, never in a build file. The app's own `versionCode` and `versionName` are the only exception.
- A new library or a version change needs its official source in the plan and a line in ADR-012.
- Hilt uses KSP; kapt does not work with AGP 9 built-in Kotlin.

## Code
- Packages by feature: `ui/theme`, `ui/navigation`, `feature/<screen>`; `data/` from step 2b.
- MVVM: a ViewModel exposes a sealed UI state in a `StateFlow`; events go up as function calls. ViewModels are `@HiltViewModel`, obtained with `hiltViewModel()` inside a Navigation 3 entry.
- Navigation keys are `@Serializable` `NavKey`s. Back never empties the back stack (`popUnlessRoot`).
- Platform APIs (for example `AppCompatDelegate`) sit behind an interface, so ViewModels are tested on the JVM.

## Languages and layout (ADR-013)
- Every UI string is a resource in `values`, `values-iw` and `values-ru`. Only the language names in the picker are `translatable="false"`. Lint `MissingTranslation` is an error.
- Hebrew is `values-iw`, never `values-he` (lint `LocaleFolder`).
- Use start/end, never left/right. Icons with a direction use the `AutoMirrored` variants. Check every screen in Hebrew on a device.

## Lint
- Warnings are errors (`warningsAsErrors`). A severity change goes in `app/lint.xml` with a reason.

## Build and test (Git Bash, from `android/`)
- `JAVA_HOME` points to JDK 21 (Temurin). `local.properties` holds `sdk.dir` (machine-local, never committed). The SDK needs platform `android-37.1`.
- `./gradlew assembleDebug lintDebug testDebugUnitTest`: the same command as CI.
- No emulator (NFR-10). Manual checks run on a real phone; install from Android Studio.

## Never
- Commit `local.properties`, keystores or `keystore.properties`.
- Write tokens or personal data to logs (NFR-02).
