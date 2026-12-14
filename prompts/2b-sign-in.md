# Step 2b: Google sign-in, network layer, "My groups" and "Create group"

Work in plan mode. Do not change any file until the developer approves the plan.

## Read first
- `CLAUDE.md` (root) and `android/CLAUDE.md`: how we work, the "Never" lists.
- `docs/decisions.md`: ADR-012, its section "Step 2b: sign-in, network and "My groups"" (written for this step; it is the specification), ADR-005 (401, 503, Problem Details), ADR-006 (the line "Client (step 2b review)" and the 503 reason), ADR-007 (`POST /api/groups`, `GET /api/groups`, the `group` shape in "Group settings"), ADR-013, ADR-016, ADR-018, ADR-019.
- `docs/requirements.md`: FR-01, FR-02, FR-04, FR-05, BR-16, section 6 (UI flows), NFR-02, NFR-03, NFR-04, NFR-07, NFR-10.
- `prompts/2b-versions.txt`: the `maven-metadata.xml` excerpts the developer fetched on 2026-12-13.
- The existing code in `android/app/src/main/java/...` (navigation, `MyGroupsScreen`, `SettingsScreen`, their ViewModels and tests): extend it, do not rewrite it.

If an ADR does not decide a question you need answered, stop and ask. Do not invent a decision.

## Goal
Implement exactly the ADR-012 "Step 2b" section:
- Sign-in screen with a "Sign in with Google" button: Credential Manager → Google ID token → `GoogleAuthProvider.getCredential(idToken, null)` → `FirebaseAuth.signInWithCredential`. Server client id from the generated string resource `default_web_client_id`, never a literal.
- Start screen by the Firebase current user (signed out → sign-in; signed in → "My groups").
- "My groups" from `GET /api/groups`: name and role ("Admin" / "Member") per group, an empty state, loading, errors with "Retry". Tapping a group does nothing yet.
- "Create group" (FR-04): dialog with the name, client rules equal to BR-16 (trim, not blank, at most 50 code points), `POST /api/groups`, then the list is loaded again; a 400 shows "The name is not valid."
- "Sign out" in Settings (FR-02): `FirebaseAuth.signOut()` and `CredentialManager.clearCredentialState(...)`, then the sign-in screen; no confirmation dialog.
- `data/auth`, `data/network`, `data/groups` as the ADR describes; Retrofit + OkHttp + kotlinx.serialization; one `Json` with `ignoreUnknownKeys = true`; the group model is the full `{id, name, role, closeDayOfWeek, closeLocalTime, timeZone}`.
- `BuildConfig.API_BASE_URL`: debug `http://localhost:8080/`, release `https://reshima.invalid/`.
- Network security config only in `src/debug/` (cleartext only for `localhost` and `127.0.0.1`); nothing in `src/main/`.
- `AuthInterceptor` (token only to the host of `API_BASE_URL`), `Authenticator` (one forced refresh, then sign-out with the "sign-in expired" message), 503 and network errors never sign out, with their own texts and "Retry"; no automatic retries.
- No HTTP logging interceptor; no log line with a token, an email or a display name (NFR-02).
- Every new string in `values`, `values-iw`, `values-ru` (ADR-013); start/end only; `AutoMirrored` icons where they have a direction.
- New libraries and versions only in `libs.versions.toml`, each with a line in ADR-012 already written; if a version changes, say so in the plan (the developer updates the ADR first).
- Update `android/CLAUDE.md`: `data/` layout, the backend address per build type, `adb reverse tcp:8080 tcp:8080` for manual checks, the no-logging rule for tokens.
- Not in this step: join, members, invites, group settings (2c), the list screen (2d), Room, Compose UI tests.

## Verify before you plan
Versions and behaviour come from official documentation, `maven-metadata.xml`, POM files and library sources, never from memory or a cached release page. Name the source in the plan for each point:
1. Every step 2b version in ADR-012 is still the latest stable today (Google Maven `dl.google.com/android/maven2/.../maven-metadata.xml`, Maven Central `repo1.maven.org/maven2/.../maven-metadata.xml`). The `firebase-auth` version in the Firebase BoM 35.3.0 POM. The OkHttp version in the Retrofit 3.0.0 POM, and from the OkHttp changelog or upgrade notes that Retrofit 3.0.0 works with OkHttp 5.5.1. The converter factory API of `converter-kotlinx-serialization` 3.0.0. If anything differs, stop for a decision.
2. Which Credential Manager option fits a "Sign in with Google" button (`GetSignInWithGoogleOption` or `GetGoogleIdOption`): developer.android.com "Sign in with Google" and Firebase "Authenticate with Google on Android". The exception types for a cancelled picker and for no Google account on the phone; what `getCredential` needs as its context.
3. That the google-services plugin 4.6.0 generates `default_web_client_id` from the web OAuth client in `google-services.json` (plugin documentation, and the generated `values.xml` after a build).
4. `FirebaseUser.getIdToken(forceRefresh)`: what `false` returns and when it refreshes; which exceptions mean an invalid user (disabled or deleted) and which mean a network failure (Firebase reference documentation).
5. OkHttp 5 `Authenticator`: when it is called, what returning `null` means, how to tell a first 401 from a repeated one (`Response.priorResponse`), on which thread it runs (OkHttp documentation and the source of `RetryAndFollowUpInterceptor`). Our 401 carries `WWW-Authenticate: Bearer` (ADR-005).
6. Network security config: `domain-config` for `localhost` and `127.0.0.1` with `includeSubdomains="false"`, and how a `src/debug/AndroidManifest.xml` attribute merges (developer.android.com security-config and manifest merger pages).
7. `buildFeatures.buildConfig` default and `buildConfigField` per build type in AGP 9.5 (AGP DSL documentation).
8. Navigation 3: how sign-in and sign-out replace the back stack without breaking `popUnlessRoot` (the stack never empties).

## Build on this machine
- Windows, Git Bash, Android SDK at `C:\Android\Sdk`, Temurin 21.
- From `android/`: `./gradlew assembleDebug lintDebug testDebugUnitTest` (same as CI). Also `./gradlew assembleRelease` once (unsigned is fine) to show the release manifest and `BuildConfig`.
- Do not start an emulator (NFR-10). The backend and the phone are for the developer's manual check.

## Tests
- JVM tests against MockWebServer (`mockwebserver3`) for `AuthInterceptor` and the `Authenticator`: header only to the API host; 401 → forced refresh → success; 401 twice → exactly one sign-out and no loop; 503 → no sign-out; a forced refresh that fails for network reasons → no sign-out, a network error; an invalid-user refresh failure → sign-out.
- Repository JSON: the full group shape, an unknown field ignored.
- ViewModels with Turbine and `kotlinx-coroutines-test`: sign-in (success, cancelled, failure), "My groups" (loading → content / empty / 503 / network / other error, "Retry"), create group (name rules equal to BR-16, 201 → reload, 400), sign-out.
- Every test names its requirement or ADR id.
- Mutations (ADR-016), one at a time, each must be killed by a test that checks its effect: M1 the `Authenticator` without the once-only limit; M2 503 handled like 401; M3 the host check removed from `AuthInterceptor`. Restore by editing the file, then `./gradlew clean` before the next run and the final build.

## Git checks the plan must include
- `git check-ignore -v -n --no-index` for the new files under `android/app/src/debug/` (must NOT be ignored).
- `git status --short` after the build: no build output, no `local.properties`.

## Plan contents
1. The sources for each point under "Verify before you plan".
2. Every file to create or change, with a one-line purpose.
3. The `libs.versions.toml` changes and the `app/build.gradle.kts` changes as they will be written; the debug network security config and debug manifest.
4. The classes of `data/` with their public signatures, and the 401 / 503 / network-error flow step by step.
5. The UI states of each screen and every new string in English, Hebrew and Russian.
6. Lint: new warnings and how they are handled.
7. The manual check for the developer, as steps with "Expected": start the local backend, `adb reverse`, install the debug build on the Galaxy A35 (Android 14): sign in, the empty state, create a group, the list with the role, restart keeps the user signed in, backend stopped → connection error and "Retry" without a sign-out, sign out and in again, every new screen in Hebrew (RTL); then sign-in and "My groups" on the Android 13 Go edition phone.
8. Open questions, if any.

## Report
When the code is done and the build passes, write `prompts/2b-report.md`: what was created, the sources, the build and test summary (tasks, test counts, lint), the mutation results, `aapt2 dump xmltree` of the debug and release manifests (`networkSecurityConfig` only in debug), the `API_BASE_URL` of both `BuildConfig` classes, the git checks with their output, anything that differed from the plan, and the manual check steps. Do not commit or push.

Last line of this prompt: the step is 2b, Google sign-in and "My groups".
