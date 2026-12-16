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
- Packages by feature: `ui/theme`, `ui/navigation`, `feature/<screen>`, and `data/` (ADR-012 step 2b):
  - `data/auth`: `AuthRepository` (UI: session, sign in, sign out) and `TokenProvider` (network: ID token,
    end an expired session), both implemented by `FirebaseAuthRepository` over Firebase Auth and Credential Manager.
  - `data/network`: `AuthInterceptor`, `TokenAuthenticator`, `ApiResult` / `toApiError()`, `NetworkModule`
    (one `Json` with `ignoreUnknownKeys`, one `OkHttpClient`, one `Retrofit`).
  - `data/<feature>` (now `data/groups`, `data/me`): the Retrofit service, the `@Serializable` models, a repository
    returning `ApiResult`. `data/me` models `GET /api/me` as `{id}` only: never keep or log the email (NFR-02).
- Errors (ADR-012 step 2c-1): `ApiError` is sealed: `UNAUTHORIZED`, `BAD_REQUEST`, `FORBIDDEN` (403), `NOT_FOUND`
  (404), `Conflict(code)` (409), `UNAVAILABLE` (503), `NO_CONNECTION`, `OTHER`. `toApiError()` is the only place that
  maps HTTP errors and the only reader of an error body: the 409 `code` member of the Problem Details (ADR-005), null
  when missing or not a JSON string. Known codes are constants in `ConflictCodes`. A `when` over `ApiError` lists every
  case (no `else`), so a new case is a compile error at every screen.
- Navigation follows the session (`followSession`): screens never navigate on sign-in or sign-out themselves.
- A screen opened from a list is pushed with `push(key)` (no duplicate on a double tap). A result for the entry below
  goes through the Navigation 3 `ResultEventBus` (`sendResult` before the pop, `ResultEffect` in the entry below),
  never through a singleton of our own. A key with an argument reaches its ViewModel by Hilt assisted injection
  (`@HiltViewModel(assistedFactory = ...)`, `hiltViewModel<VM, Factory>(creationCallback = ...)`).
- People's names inside a sentence are wrapped with `isolated(name)` (FSI ... PDI, ADR-013); built from code points,
  because lint `BidiSpoofing` rejects bidi control characters in source text.
- MVVM: a ViewModel exposes a sealed UI state in a `StateFlow`; events go up as function calls. ViewModels are `@HiltViewModel`, obtained with `hiltViewModel()` inside a Navigation 3 entry.
- Navigation keys are `@Serializable` `NavKey`s. Back never empties the back stack (`popUnlessRoot`).
- Platform APIs (for example `AppCompatDelegate`) sit behind an interface, so ViewModels are tested on the JVM.

## Languages and layout (ADR-013)
- Every UI string is a resource in `values`, `values-iw` and `values-ru`. Only the language names in the picker are `translatable="false"`. Lint `MissingTranslation` is an error.
- Hebrew is `values-iw`, never `values-he` (lint `LocaleFolder`).
- Use start/end, never left/right. Icons with a direction use the `AutoMirrored` variants. Check every screen in Hebrew on a device.

## Lint
- Warnings are errors (`warningsAsErrors`). A severity change goes in `app/lint.xml` with a reason.

## Backend address (ADR-012 step 2b)
- `BuildConfig.API_BASE_URL`, never a URL in code. Debug: `http://localhost:8080/`; release: `https://reshima.invalid/` until step 3a.
- Cleartext HTTP only in the debug build, only to `localhost` and `127.0.0.1` (`src/debug/res/xml/network_security_config.xml`); nothing in `src/main`.
- Manual checks: start the backend on the computer, then `adb reverse tcp:8080 tcp:8080` with the phone on USB (again after reconnecting the phone).
- The Firebase ID token goes only to the scheme, host and port of `API_BASE_URL`.

## Build and test (Git Bash, from `android/`)
- `JAVA_HOME` points to JDK 21 (Temurin). `local.properties` holds `sdk.dir` (machine-local, never committed). The SDK needs platform `android-37.1`.
- `./gradlew assembleDebug lintDebug testDebugUnitTest`: the same command as CI.
- No emulator (NFR-10). Manual checks run on a real phone; install from Android Studio.

## Never
- Commit `local.properties`, keystores or `keystore.properties`.
- Write tokens or personal data to logs (NFR-02): no HTTP logging interceptor, no `Log` call with a token, an email or a display name.
