# Step 2b report: Google sign-in, network layer, "My groups", "Create group"

Date: 2026-12-14. Plan: `prompts/2b-plan.md` (approved after review round 1). Nothing is committed or pushed.
`docs/decisions.md` was not touched: the developer had already updated it.

## What was created

### Build
- `gradle/libs.versions.toml`: credentials and credentials-play-services-auth 1.6.0, googleid 1.2.1,
  firebase-bom 35.3.0 (firebase-auth), retrofit and converter-kotlinx-serialization 3.0.0, okhttp 5.5.1,
  kotlinx-serialization-json 1.13.0 (the existing `kotlinxSerialization` version), coroutines 1.11.0
  (play-services, test), turbine 1.2.1, mockwebserver3 5.5.1.
- `app/build.gradle.kts`: `buildConfig = true`, and `API_BASE_URL` per build type.

### Manifests
- `src/main/AndroidManifest.xml`: `INTERNET`.
- `src/debug/AndroidManifest.xml`: `networkSecurityConfig`.
- `src/debug/res/xml/network_security_config.xml`: cleartext only for `localhost` and `127.0.0.1`, with
  `includeSubdomains="false"`.

### `data/auth`
- `AuthRepository`: `session`, `signInWithGoogle(SignInHost)`, `signOut()`.
- `TokenProvider`: blocking `idToken(forceRefresh)`, `endExpiredSession()`.
- `FirebaseAuthRepository`, a `@Singleton` that implements both interfaces:
  - `GetSignInWithGoogleOption` without a nonce;
  - `MutableContextWrapper(activity)` is a local only;
  - `Tasks.await(getIdToken(...), 10 s)`;
  - `compareAndSet` makes the expired sign-out happen once;
  - nothing is logged.
- `AuthModule`: `FirebaseAuth`, `CredentialManager` (application context), `@ApplicationScope`.

### `data/network`
- `isApiOrigin` (scheme, host and port), `AuthInterceptor`, `TokenAuthenticator` (once-only limit through
  `priorResponse`).
- `TokenRefreshNetworkException` and `TokenRefreshFailedException`.
- `ApiResult`, `ApiError`, `toApiError()`, `apiCall`.
- `NetworkModule`: one `Json { ignoreUnknownKeys = true }`, one `OkHttpClient` with
  `retryOnConnectionFailure(false)` and no logging interceptor, one `Retrofit`. The client and Retrofit
  are built by `apiClient(...)` and `apiRetrofit(...)`, which the tests also use.

### `data/groups`
- `Group` with the full ADR-007 shape, `GroupRole`, `CreateGroupRequest`.
- `GroupsApi`.
- `GroupsRepository` / `NetworkGroupsRepository`, bound in `GroupsModule`.

### Features
- `feature/signin`: `SignInViewModel` and `SignInScreen` (`LocalActivity`, read at the click).
- `feature/groups`:
  - `GroupName`: BR-16 with Java `strip()` semantics, code points;
  - `MyGroupsViewModel`: list states and the create dialog state;
  - `MyGroupsScreen`: list, empty state, errors with "Retry", an extended FAB;
  - `CreateGroupDialog`: "n/50" counts code points of the stripped name.
- `feature/settings`: "Account" section with "Sign out" (no dialog).

### Navigation
- `ui/navigation`: `SignInKey`; `resetTo` and `followSession` in `BackStack.kt`.
- `SessionViewModel`, used by `AppNavigation`. The root follows the session.

### Strings and docs
- Strings: 20 new keys in `values`, `values-iw` and `values-ru`, as in plan section 5, with Hebrew
  `loading` = "טעינה".
- `android/CLAUDE.md`: the `data/` layout, the backend address per build type, `adb reverse`, the token
  origin rule, and no token logging.

### Tests
- `testing/MainDispatcherRule`.
- Fakes: `FakeTokenProvider`, `FakeAuthRepository`, `FakeGroupsRepository`.
- `ApiTestServer`: MockWebServer on loopback; `api.test` and `other.test` go through a test DNS.
- Test classes: `AuthInterceptorTest`, `TokenAuthenticatorTest`, `ApiResultTest`, `GroupsRepositoryTest`,
  `GroupNameTest`, `MyGroupsViewModelTest`, `MyGroupsNetworkTest`, `SignInViewModelTest`; changed
  `SettingsViewModelTest` and `BackStackTest`.

## Sources
As listed in the plan, section 1. All were fetched live on 2026-12-14; the step 2b versions are unchanged
and still the latest stable. Checked against library sources during coding:
- `mockwebserver3-5.5.1-sources.jar`: `MockResponse(code, headers, body)`,
  `start(InetAddress, Int)`, `RecordedRequest.headers/target/body: ByteString?`, abstract `Dispatcher`.
- `activity-compose-1.13.0-sources.jar`: `LocalActivity`.
- `converter-kotlinx-serialization-3.0.0-sources.jar`: `StringFormat.asConverterFactory(MediaType)`.

## Build and tests
- `./gradlew assembleDebug lintDebug testDebugUnitTest` (after `./gradlew clean`): **BUILD SUCCESSFUL**,
  64 actionable tasks.
- `./gradlew assembleRelease` (unsigned): **BUILD SUCCESSFUL**, 56 actionable tasks.
- Tests: **63, 0 failures, 0 skipped**. Step 2a had 14; step 2b adds 49.

| Class | Tests |
|---|---|
| AuthInterceptorTest | 6 |
| TokenAuthenticatorTest | 6 |
| ApiResultTest | 3 |
| GroupsRepositoryTest | 6 |
| GroupNameTest | 5 |
| MyGroupsViewModelTest | 8 |
| MyGroupsNetworkTest | 1 |
| SignInViewModelTest | 8 |
| SettingsViewModelTest | 6 (+1) |
| BackStackTest | 7 (+5) |
| AppLanguageTest | 7 (unchanged) |

- Lint: **0 errors, 0 warnings, 4 hints**, the same hints as step 2a (`OldTargetApi`, and
  `NewerVersionAvailable` for the two Kotlin 2.5.0 plugins, both informational in `lint.xml`). No new
  entry in `lint.xml`.
  - The first lint run found 1 error in the new code: `StateFlowValueCalledInComposition` at
    `AppNavigation.kt` (`session.value` read during composition). It was fixed in the code, not
    suppressed (see "Differences from the plan").

## Mutations (ADR-016)
Each mutation was applied by editing, restored by editing, and followed by `./gradlew clean` before the
next run and before the final build.

| Mutation | Change | Result |
|---|---|---|
| M1 | `TokenAuthenticator`: `if (false && hadUnauthorizedBefore(response))` | **Killed.** `TokenAuthenticatorTest` "a second 401 signs out exactly once and does not loop" fails with `ProtocolException: Too many follow-up requests: 21` (the server answers every request with 401). 1 of 63 failed. |
| M2 | `toApiError()`: `HTTP_UNAUTHORIZED, HTTP_UNAVAILABLE -> ApiError.UNAUTHORIZED` | **Killed** by 3 tests: `ApiResultTest` (expected `UNAVAILABLE`, was `UNAUTHORIZED`), `GroupsRepositoryTest` 503 (expected `Failure(UNAVAILABLE)`, was `Failure(UNAUTHORIZED)`), `MyGroupsNetworkTest` (expected `Error(kind=UNAVAILABLE)`, was `Loading`: no 503 text and no "Retry"). |
| M3 | `AuthInterceptor`: the `isApiOrigin` line removed | **Killed** by 2 tests: "another host" and "the API host on another port", both `expected null, but was: Bearer t1`. |

After the restores, a grep confirms the three original lines (`ApiResult.kt:34`, `AuthInterceptor.kt:32`,
`TokenAuthenticator.kt:28`). The final clean build passes.

## Manifests (`aapt2 dump xmltree --file AndroidManifest.xml`, build-tools 36.0.0)
Debug (`app-debug.apk`):
```
E: application (line=25)
  A: http://schemas.android.com/apk/res/android:allowBackup(0x01010280)=false
  A: http://schemas.android.com/apk/res/android:networkSecurityConfig(0x01010527)=@0x7f120004
```
Release (`app-release-unsigned.apk`):
```
E: application (line=23)
  A: http://schemas.android.com/apk/res/android:allowBackup(0x01010280)=false
```
(no `networkSecurityConfig` attribute)

Permissions in both APKs (`aapt2 dump permissions`, sources from `manifest-merger-release-report.txt`):

| Permission | Comes from |
|---|---|
| `INTERNET` | our main manifest |
| `ACCESS_NETWORK_STATE` | firebase-auth 25.0.0 |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | androidx.biometric 1.1.0, through firebase-auth |
| `com.google.android.providers.gsf.permission.READ_GSERVICES` | recaptcha 18.6.1, through firebase-auth |
| `…DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | androidx.core 1.19.0 (already present in step 2a) |

**Not decided by any ADR, so not changed:** whether to remove the library permissions with
`tools:node="remove"`. They matter for the Data safety form (ADR-017).

## `BuildConfig.API_BASE_URL`
```
debug:   public static final String API_BASE_URL = "http://localhost:8080/";
release: public static final String API_BASE_URL = "https://reshima.invalid/";
```

## Git checks
```
$ git check-ignore -v -n --no-index android/app/src/debug/AndroidManifest.xml android/app/src/debug/res/xml/network_security_config.xml
::	android/app/src/debug/AndroidManifest.xml
::	android/app/src/debug/res/xml/network_security_config.xml
$ git check-ignore -v -n --no-index android/local.properties android/app/build/x
.gitignore:12:local.properties	android/local.properties
.gitignore:33:build/	android/app/build/x
```
`git status --short` after `./gradlew clean`:
- 16 modified files, all listed in the plan.
- New: `android/app/src/debug/`, `data/`, `feature/signin/`, `feature/groups/CreateGroupDialog.kt`,
  `GroupName.kt`, `ui/navigation/SessionViewModel.kt`, and the new test folders.
- `prompts/2b-plan.md`, `2b-sign-in.md`, `2b-versions.txt`.
- No `build/` output and no `local.properties`.
- Git warns that LF will become CRLF in the working copy for the edited files (`core.autocrlf`). The diff
  contains only the intended lines.

## Differences from the plan
1. **`AppNavigation`.** Lint `StateFlowValueCalledInComposition` rejected `session.value` inside
   composition. The session is now read with `collectAsStateWithLifecycle()`:
   - the initial key comes from that state;
   - `LaunchedEffect(signedIn) { backStack.followSession(signedIn) }` replaces collecting the flow inside
     the effect.
   The behaviour is unchanged.
2. **`MyGroupsNetworkTest`.** On its first M2 run the test failed only by the 1-minute `runTest` timeout
   (`first { it != Loading }` never returned). It was rewritten: it waits until the real repository call
   has returned (a delegating repository that completes a `CompletableDeferred`), then asserts the state.
   M2 was run again: the test now fails by assertion (`expected Error(UNAVAILABLE) but was Loading`).
3. **`CreateGroupUiState.Editing`.** `check`, `length` and `canCreate` are computed from `name`, not stored
   fields, so they cannot disagree with the name.
4. **Added beyond the plan's test list:**
   - `TokenAuthenticatorTest` "a refresh that fails for another reason is a general error, not a
     sign-out";
   - `SignInViewModelTest` "after a sign-out by the user there is no message" and "a second tap does not
     start a second sign-in";
   - `MyGroupsViewModelTest` "a final 401 shows no error";
   - `isApiOrigin` also checks a subdomain (`sub.api.test`).
5. **Test 401 responses** carry `WWW-Authenticate: Bearer`, like the backend (ADR-005).
6. **`TokenResult.Token.toString()`** prints `Token(***)`, so a token never appears in a test failure or a
   crash message (NFR-02).
7. **Hebrew role names** are as planned ("מנהל" / "חבר"); the developer may want other wording.

## Manual check (developer, real devices, NFR-10)
1. Start the backend: Docker running, then `cd backend && ./mvnw spring-boot:run`. Connect the Galaxy A35
   (Android 14) over USB, run `adb reverse tcp:8080 tcp:8080`, and install the debug build from Android
   Studio.
2. Start the app. **Expected:** the sign-in screen ("Reshima", subtitle, "Sign in with Google").
3. Tap "Sign in with Google" and cancel the picker. **Expected:** no message.
4. Tap again and pick an account. **Expected:** "My groups" with "No groups yet" and the "Create group"
   button.
5. "Create group": type 51 characters. **Expected:** "51/50", "The name is too long.", "Create" disabled.
   Then type "  Home  ". **Expected:** "4/50", "Create" enabled. Tap it. **Expected:** the dialog closes;
   the list shows "Home" with "Admin".
6. Force-stop the app and open it again. **Expected:** "My groups" directly, still signed in.
7. Stop the backend and tap "Create group" → "Create" (or reopen the app). **Expected:** "No connection to
   the server." with "Retry", still signed in. Start the backend and tap "Retry". **Expected:** the list.
8. Settings → "Sign out". **Expected:** the sign-in screen, no message, no dialog. Sign in again.
   **Expected:** "Home" is still listed.
9. Settings → Hebrew. **Expected:** the sign-in screen, the list, the dialog and Settings are in Hebrew and
   mirrored: the role on the left of each row, the FAB at the bottom left, the back arrow on the right
   pointing right.
10. Android 13 Go phone (USB debugging on, `adb reverse tcp:8080 tcp:8080`, install the debug build): sign
    in. **Expected:** "My groups": "Home" if the same Google account is used, otherwise "No groups yet".
    Creating a group works as in step 5.

A real 401 and 503 are covered by the JVM tests (ADR-012); forcing them on a phone is not required.
