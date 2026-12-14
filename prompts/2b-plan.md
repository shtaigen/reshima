# Step 2b plan: Google sign-in, network layer, "My groups", "Create group"

## Context
Step 2a delivered the skeleton (Hilt, Navigation 3, three languages, placeholder "My groups" and Settings).
Step 2b makes the app usable against the local backend. It covers sign-in with Google through Firebase
(FR-01), "My groups" from `GET /api/groups` (FR-05), "Create group" (FR-04, BR-16) and sign-out (FR-02).
It follows the ADR-012 section "Step 2b", which now also holds the answers to the three plan
questions: M2 in `toApiError()`, `retryOnConnectionFailure(false)`, no nonce. Not in this step: join,
members, invites, group settings (2c), the list screen (2d), Room, Compose UI tests.

## 1. Sources for "Verify before you plan" (fetched live 2026-12-14; copies in the session scratchpad)
1. **Versions**. Every `maven-metadata.xml` was fetched again today and matches `prompts/2b-versions.txt`
   and ADR-012. The latest stable versions are: credentials and credentials-play-services-auth 1.6.0
   (1.7.0 is alpha), googleid 1.2.1, firebase-bom 35.3.0, retrofit 3.0.0, converter-kotlinx-serialization
   3.0.0, okhttp 5.5.1, mockwebserver3 5.5.1, kotlinx-serialization-json 1.13.0, kotlinx-coroutines-test
   1.11.0, kotlinx-coroutines-play-services 1.11.0, turbine 1.2.1.
   - `firebase-bom-35.3.0.pom` pins `firebase-auth` 25.0.0.
   - **Finding:** `retrofit-3.0.0.pom` depends on `okhttp` **4.12.0**, not 5.x. The Retrofit CHANGELOG
     for 3.0.0 says "Upgrade to OkHttp 4.12 (from 3.14)". We declare okhttp 5.5.1 ourselves, so Gradle
     resolves 5.5.1. Compatibility rests on two lines in the OkHttp CHANGELOG:
     - 5.0.0-alpha.17: "We don't break binary compatibility with non-alpha APIs".
     - 5.1.0: fixes a `trailers()` crash that "broke Retrofit users", which shows Retrofit on OkHttp 5
       is a supported combination.

     No version changes. The ADR line is reworded at the docs commit (section 8).
   - Converter API, from the `converter-kotlinx-serialization-3.0.0-sources.jar` file `Factory.kt:50`:
     `fun StringFormat.asConverterFactory(contentType: MediaType): Converter.Factory`, in the package
     `retrofit2.converter.kotlinx.serialization`.
   - Other POM facts:
     - `firebase-auth-25.0.0.pom` brings `play-services-tasks` (`Tasks.await`).
     - `mockwebserver3-5.5.1.pom` depends on `okhttp-jvm` 5.5.1 and has no JUnit dependency.
2. **Credential Manager**.
   - The developer.android.com page "Implement Sign in with Google" (updated 2026-12-04) has a section
     "Create the button flow" that uses **`GetSignInWithGoogleOption`**. `GetGoogleIdOption` is for the
     bottom sheet.
   - The troubleshooting guide names a known Android 14+ multi-account bug that affects only
     `GetGoogleIdOption`.
   - The Firebase page "Authenticate with Google on Android" shows `getString(R.string.default_web_client_id)`,
     `GoogleAuthProvider.getCredential(idToken, null)` → `signInWithCredential`, and for sign-out
     `signOut()` plus `clearCredentialState`.
   - Exceptions, from the troubleshooting guide:
     - **`GetCredentialCancellationException`**: the user cancelled. Do not retry.
     - **`NoCredentialException`**: no signed-in accounts on the device.
   - Context. The "Implement Sign in with Google" page (section "Request sign-in") says, verbatim:
     "Note: To avoid a potential memory leak, pass in a MutableContextWrapper of your foreground Activity
     to the getCredential() call. Credential Manager handles updating the context during Activity
     reconstruction." Its code sample adds: "Use an activity-based context to avoid undefined system UI
     launching behavior."
     - So `getCredential()` gets `MutableContextWrapper(activity)`, with the Activity from `LocalActivity`.
     - The wrapper is a local of `signInWithGoogle`; no field, ViewModel or singleton keeps it or the
       Activity after the call returns.
     - `CredentialManager` is created with the application context ("Use your app or activity context").
   - Response: a `CustomCredential` of type `GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL`,
     read with `GoogleIdTokenCredential.createFrom(data)`.
3. **`default_web_client_id`**. The google-services plugin page lists it as the "OAuth 2.0 web client ID…
   added when an OAuth 2.0 web client is configured". Checked locally: the generated
   `build/generated/res/processDebugGoogleServices/values/values.xml` holds
   `303077156630-hqrs…apps.googleusercontent.com`, which is the `client_type: 3` (web) client in
   `app/google-services.json`.
4. **`getIdToken`**.
   - The Firebase Android reference `FirebaseUser.getIdToken(boolean)`: `FirebaseAuthInvalidUserException`
     "if forceRefresh == true, thrown if the current user's account has been disabled, deleted, or its
     credentials are no longer valid".
   - `FirebaseNetworkException`: "a request to a Firebase service has failed due to a network error".
   - **Gap:** the Android reference does not say what `false` returns. The Firebase JS reference
     `User.getIdToken` says "Returns the current token if it has not expired or if it will not expire in
     the next five minutes. Otherwise, this will refresh the token". The page "Manage user sessions" says
     ID tokens last one hour. Our flow does not depend on the exact window, because any 401 gets one
     forced refresh.
5. **OkHttp 5.5.1**. Sources: `Authenticator.kt` and `RetryAndFollowUpInterceptor.kt` at tag `parent-5.5.1`.
   - The Authenticator is called from `followUpRequest()` **only for 401** (407 goes to the proxy
     authenticator).
   - Returning `null` means "the unauthenticated response will be returned to the caller".
   - The follow-up response carries `priorResponse` (the previous 401, body stripped). So a 401 whose
     prior chain contains a 401 is the second one.
   - The loop is capped at `MAX_FOLLOW_UPS = 20`, then `ProtocolException`.
   - It runs inside the interceptor chain on the thread that executes the call. For a Retrofit `suspend`
     function that is an OkHttp dispatcher thread, never main, so a blocking `Tasks.await` is allowed.
   - A 503 is retried by OkHttp only with `Retry-After: 0`. Our backend sends no `Retry-After` (grep in
     `backend/src/main`).
   - `recover()` resends a non-one-shot body after a connection failure while `retryOnConnectionFailure`
     is on. Hence `false` (ADR-012).
6. **Network security config**. developer.android.com security-config:
   - Cleartext is disabled by default from API 28.
   - `<domain-config cleartextTrafficPermitted="true">` opts in per domain.
   - `includeSubdomains` "if true… all subdomains… Otherwise, the rule only applies to exact matches".
   - Android 17 adds an implicit localhost config; this does not apply to target 36.

   Manifest merger page:
   - Priority: the build type manifest (`src/debug/`) is above main.
   - Table 1: when only the higher-priority manifest has the attribute, the merged value is that value,
     so `android:networkSecurityConfig` merges into main's `<application>` without a conflict.
7. **AGP 9.5 DSL**.
   - `BuildFeatures.buildConfig`: "Default value is false" (and the AGP 8.0 notes: "AGP 8.0 doesn't
     generate BuildConfig by default").
   - `VariantDimension.buildConfigField(type, name, value)`: "generated as `<type> <name> = <value>;`…
     If the type is a String, then the value should include quotes".
8. **Navigation 3**.
   - ADR-012 (step 2a, from the navigation3 1.2.2 sources): `NavDisplay` rejects an empty back stack.
   - So sign-in and sign-out replace the stack with `resetTo(key)`: add the new root first, then remove
     every other key. The list is never empty, even between two mutations. `popUnlessRoot` is unchanged.
   - `LocalActivity` exists in activity-compose 1.13.0 (`LocalActivity.kt:34`, in the sources jar).

## 2. Files

### New (main, package `io.github.shtaigen.shoppinglist`)
| File | Purpose |
|---|---|
| `data/auth/AuthRepository.kt` | UI-facing interface: `session`, `signInWithGoogle`, `signOut`; `SessionState`, `SignInResult`, `SignInHost` |
| `data/auth/TokenProvider.kt` | Network-facing interface: blocking `idToken(forceRefresh)`, `endExpiredSession()`; `TokenResult` |
| `data/auth/FirebaseAuthRepository.kt` | `@Singleton` implementing both interfaces over FirebaseAuth and CredentialManager |
| `data/auth/AuthModule.kt` | Hilt: binds both interfaces to the one singleton; provides `FirebaseAuth`, `CredentialManager`, an `@ApplicationScope` `CoroutineScope` |
| `data/network/AuthInterceptor.kt` | Adds `Bearer` only for the API origin (scheme, host, port); holds `isApiOrigin` |
| `data/network/TokenAuthenticator.kt` | One forced refresh, then sign-out |
| `data/network/TokenExceptions.kt` | `TokenRefreshNetworkException`, `TokenRefreshFailedException` (both `IOException`) |
| `data/network/ApiResult.kt` | `ApiResult`, `ApiError`, `toApiError()`, `apiCall {}` |
| `data/network/NetworkModule.kt` | Hilt: `Json`, API base `HttpUrl`, `OkHttpClient`, `Retrofit`, `GroupsApi` |
| `data/groups/Group.kt` | `@Serializable Group`, `GroupRole`, `CreateGroupRequest` |
| `data/groups/GroupsApi.kt` | Retrofit service |
| `data/groups/GroupsRepository.kt` | Interface + `NetworkGroupsRepository`; Hilt `@Binds` in `GroupsModule.kt` |
| `feature/signin/SignInViewModel.kt`, `SignInScreen.kt` | Sign-in screen |
| `feature/groups/GroupName.kt` | BR-16 client rules (Java `strip()` semantics, code points) |
| `feature/groups/CreateGroupDialog.kt` | Dialog composable |
| `ui/navigation/SessionViewModel.kt` | Activity-scoped; exposes `session` for navigation |
| `src/debug/AndroidManifest.xml` | `networkSecurityConfig` attribute only |
| `src/debug/res/xml/network_security_config.xml` | Cleartext only for `localhost` and `127.0.0.1` |

### Changed
| File | Change |
|---|---|
| `gradle/libs.versions.toml`, `app/build.gradle.kts` | Libraries, `buildConfig`, `API_BASE_URL` (section 3) |
| `src/main/AndroidManifest.xml` | `<uses-permission android:name="android.permission.INTERNET" />` (firebase-auth merges it too; declared explicitly because the app's own code uses the network) |
| `ui/navigation/NavKeys.kt` | `SignInKey` |
| `ui/navigation/BackStack.kt` | `resetTo(key)` and `followSession(signedIn)` |
| `ui/navigation/AppNavigation.kt` | Start key from the session; sign-in entry; follows the session |
| `feature/groups/MyGroupsViewModel.kt`, `MyGroupsScreen.kt` | Real states, the create dialog, a FAB |
| `feature/settings/SettingsViewModel.kt`, `SettingsScreen.kt` | "Sign out" |
| `res/values{,-iw,-ru}/strings.xml` | New strings (section 5) |
| `android/CLAUDE.md` | The `data/` layout, backend address per build type, `adb reverse`, no token logging |

### Tests (`src/test/...`)
- New: `data/network/AuthInterceptorTest`, `TokenAuthenticatorTest`, `ApiResultTest`,
  `data/groups/GroupsRepositoryTest`, `feature/signin/SignInViewModelTest`, `feature/groups/GroupNameTest`,
  `MyGroupsViewModelTest`.
- Fakes: `FakeAuthRepository`, `FakeTokenProvider`, `FakeGroupsRepository`, `MainDispatcherRule`.
- Changed: `SettingsViewModelTest` (it gets a fake auth; adds sign-out), `BackStackTest` (`resetTo`,
  `followSession`).

## 3. Build files

`libs.versions.toml` additions:
```toml
[versions]
# Step 2b (ADR-012); sources in the step 2b plan
credentials = "1.6.0"
googleid = "1.2.1"
firebaseBom = "35.3.0"
retrofit = "3.0.0"
okhttp = "5.5.1"
coroutines = "1.11.0"
turbine = "1.2.1"

[libraries]
androidx-credentials = { group = "androidx.credentials", name = "credentials", version.ref = "credentials" }
androidx-credentials-play-services-auth = { group = "androidx.credentials", name = "credentials-play-services-auth", version.ref = "credentials" }
googleid = { group = "com.google.android.libraries.identity.googleid", name = "googleid", version.ref = "googleid" }
firebase-bom = { group = "com.google.firebase", name = "firebase-bom", version.ref = "firebaseBom" }
firebase-auth = { group = "com.google.firebase", name = "firebase-auth" }
retrofit = { group = "com.squareup.retrofit2", name = "retrofit", version.ref = "retrofit" }
retrofit-converter-kotlinx-serialization = { group = "com.squareup.retrofit2", name = "converter-kotlinx-serialization", version.ref = "retrofit" }
okhttp = { group = "com.squareup.okhttp3", name = "okhttp", version.ref = "okhttp" }
okhttp-mockwebserver3 = { group = "com.squareup.okhttp3", name = "mockwebserver3", version.ref = "okhttp" }
kotlinx-serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "kotlinxSerialization" }
kotlinx-coroutines-play-services = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-play-services", version.ref = "coroutines" }
kotlinx-coroutines-test = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-test", version.ref = "coroutines" }
turbine = { group = "app.cash.turbine", name = "turbine", version.ref = "turbine" }
```

`app/build.gradle.kts`:
```kotlin
buildFeatures { compose = true; buildConfig = true }   // ADR-012: API_BASE_URL per build type
buildTypes {
    debug {
        // Reached over USB with `adb reverse tcp:8080 tcp:8080` (android/CLAUDE.md); cleartext only in src/debug.
        buildConfigField("String", "API_BASE_URL", "\"http://localhost:8080/\"")
    }
    release {
        // `.invalid` never resolves (RFC 2606); the real host comes at step 3a.
        buildConfigField("String", "API_BASE_URL", "\"https://reshima.invalid/\"")
    }
}
dependencies {
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.play.services)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver3)
}
```
- `kotlinx-serialization-core` stays.
- `material-icons-core` already has `Add` and `AutoMirrored.Filled.ArrowBack`.

`src/debug/res/xml/network_security_config.xml`:
```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Debug only (ADR-012): plain HTTP to the backend on the computer through adb reverse. Release has no config. -->
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">localhost</domain>
        <domain includeSubdomains="false">127.0.0.1</domain>
    </domain-config>
</network-security-config>
```
`src/debug/AndroidManifest.xml`:
```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:networkSecurityConfig="@xml/network_security_config" />
</manifest>
```

## 4. `data/` signatures and flows
```kotlin
// data/auth
sealed interface SessionState { data object SignedIn; data class SignedOut(val expired: Boolean) }
fun interface SignInHost { fun activity(): Activity }          // keeps Android types out of ViewModels
sealed interface SignInResult { Success; Cancelled; NoGoogleAccount; NoConnection; Failed }
interface AuthRepository {
    val session: StateFlow<SessionState>
    suspend fun signInWithGoogle(host: SignInHost): SignInResult
    suspend fun signOut()                                        // FR-02
}
sealed interface TokenResult { data class Token(val value: String); NoUser; InvalidUser; NetworkFailure; OtherFailure }
interface TokenProvider {
    /** Blocking; OkHttp threads only. */
    fun idToken(forceRefresh: Boolean): TokenResult
    /** ADR-012: second 401 or invalid user. Idempotent; never blocks. */
    fun endExpiredSession()
}
class FirebaseAuthRepository @Inject constructor(
    @ApplicationContext ctx, auth: FirebaseAuth, credentialManager: CredentialManager, @ApplicationScope scope,
) : AuthRepository, TokenProvider
```

`FirebaseAuthRepository`:
- **State.** `session` starts from `auth.currentUser`. An `AuthStateListener` sets `SignedIn` when there
  is a user, and sets `SignedOut(false)` only while the state is `SignedIn`, so it never overwrites
  `expired`.
- **Sign-in.**
  1. Build `GetSignInWithGoogleOption.Builder(ctx.getString(R.string.default_web_client_id)).build()`
     (no nonce).
  2. Call `getCredential(MutableContextWrapper(host.activity()), request)`. The wrapper is a local value,
     dropped when the call returns.
  3. Read the `CustomCredential` with `GoogleIdTokenCredential.createFrom(...)` and take `idToken`.
  4. `auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()`.
- **Sign-in errors** map to results:
  - `GetCredentialCancellationException` → `Cancelled`
  - `NoCredentialException` → `NoGoogleAccount`
  - `FirebaseNetworkException` → `NoConnection`
  - other `GetCredentialException`, `GoogleIdTokenParsingException`, `FirebaseException`, or an
    unexpected credential type → `Failed`
- **Sign-out.** `signOut()`: `auth.signOut()`, then `clearCredentialState(ClearCredentialStateRequest())`;
  a `ClearCredentialException` is ignored.
- **`endExpiredSession()`.** `session.compareAndSet(SignedIn, SignedOut(true))`; only the winner launches
  `signOut()` on the app scope (Main). So concurrent 401s sign out once, and a user who already signed
  out gets no "expired" text.
- **`idToken(force)`.**
  - No user → `NoUser`.
  - Otherwise `Tasks.await(user.getIdToken(force), 10, SECONDS)`.
  - `ExecutionException` whose cause is `FirebaseAuthInvalidUserException` → `InvalidUser`.
  - Cause `FirebaseNetworkException`, or a `TimeoutException` → `NetworkFailure`.
  - `InterruptedException` → set the interrupt flag again, then `NetworkFailure`.
  - Anything else → `OtherFailure`.
- **Logging.** No logging at all: no token, email or name (NFR-02).

```kotlin
// data/network
class AuthInterceptor(apiBaseUrl: HttpUrl, tokens: TokenProvider) : Interceptor
class TokenAuthenticator(apiBaseUrl: HttpUrl, tokens: TokenProvider) : Authenticator
sealed interface ApiResult<out T> { data class Success<T>(val value: T); data class Failure(val error: ApiError) }
enum class ApiError { UNAUTHORIZED, BAD_REQUEST, UNAVAILABLE, NO_CONNECTION, OTHER }
fun Throwable.toApiError(): ApiError   // HttpException 401→UNAUTHORIZED, 400→BAD_REQUEST, 503→UNAVAILABLE, other→OTHER;
                                       // TokenRefreshFailedException→OTHER; other IOException→NO_CONNECTION;
                                       // SerializationException→OTHER
suspend fun <T> apiCall(block: suspend () -> T): ApiResult<T>   // rethrows CancellationException
// NetworkModule: Json { ignoreUnknownKeys = true }; OkHttpClient.Builder()
//   .addInterceptor(authInterceptor).authenticator(tokenAuthenticator).retryOnConnectionFailure(false).build()
//   (no logging interceptor); Retrofit with BuildConfig.API_BASE_URL.toHttpUrl() and
//   json.asConverterFactory("application/json".toMediaType()).

// data/groups
@Serializable data class Group(val id: Long, val name: String, val role: GroupRole,
    val closeDayOfWeek: String, val closeLocalTime: String, val timeZone: String)
@Serializable enum class GroupRole { ADMIN, MEMBER }
@Serializable data class CreateGroupRequest(val name: String)
interface GroupsApi { @GET("api/groups") suspend fun myGroups(): List<Group>
                      @POST("api/groups") suspend fun create(@Body body: CreateGroupRequest): Group }
interface GroupsRepository { suspend fun myGroups(): ApiResult<List<Group>>; suspend fun create(name: String): ApiResult<Group> }
```
The day, time and zone are kept as strings until step 2c uses them.

**Flow of a request** (all on an OkHttp thread):
1. `AuthInterceptor`. A shared helper `HttpUrl.isApiOrigin(apiBaseUrl)` is true only when `scheme`, `host`
   and `port` all equal those of `API_BASE_URL`. If it is false, proceed unchanged (the token never leaves
   the API origin). Otherwise `idToken(false)`:
   - `Token` → set `Authorization: Bearer …`
   - `NoUser` or `InvalidUser` → proceed without the header (the 401 path below decides)
   - `NetworkFailure` → throw `TokenRefreshNetworkException`
   - `OtherFailure` → throw `TokenRefreshFailedException`
2. **401.** OkHttp calls `TokenAuthenticator.authenticate`:
   - Not the API origin (the same `isApiOrigin` check: scheme, host and port) → `null`.
   - A 401 in the `priorResponse` chain (the second 401) → `endExpiredSession()`, return `null`.
   - Otherwise `idToken(true)`:
     - `Token` → the same request with the new header (retried once)
     - `NoUser` or `InvalidUser` → `endExpiredSession()`, `null`
     - `NetworkFailure` → throw `TokenRefreshNetworkException` (shown as "No connection", no sign-out)
     - `OtherFailure` → throw `TokenRefreshFailedException` (general error)
   - A final 401 reaches the repository as `UNAUTHORIZED`. The ViewModel shows no error for it, because
     the session state has already moved navigation to sign-in with the "expired" text.
3. **503.** The Authenticator is not involved. OkHttp does not retry (no `Retry-After`); the result is
   `UNAVAILABLE` → its own text and "Retry". It never signs out.
4. **Network failure.** An `IOException` → `NO_CONNECTION` → its own text and "Retry". It never signs out,
   and OkHttp does not retry it (`retryOnConnectionFailure(false)`).

**Navigation**:
- `AppNavigation` obtains `SessionViewModel` with `hiltViewModel()` at Activity scope.
- Start key: `rememberNavBackStack(if (signed in) MyGroupsKey else SignInKey)`.
- `LaunchedEffect` collects `session` and calls `backStack.followSession(signedIn)`, a pure helper in
  `BackStack.kt`:
  - signed in while the root is `SignInKey` → `resetTo(MyGroupsKey)`
  - signed out while the root is not `SignInKey` → `resetTo(SignInKey)`
- Screens never navigate on auth themselves. Sign-out from Settings and an expired session take the same
  path.

## 5. UI states and strings
- **Sign-in screen** (`SignInUiState`, sealed):
  - States: `Idle(message: SignInMessage?)` and `InProgress` (button disabled, progress indicator).
  - `SignInMessage`: `EXPIRED` (initial, from `SignedOut(expired = true)`), `NO_GOOGLE_ACCOUNT`,
    `NO_CONNECTION`, `FAILED`.
  - `Cancelled` → `Idle(null)`. Success → `Idle(null)`; navigation follows the session.
  - Layout: app name, subtitle, an M3 `Button` "Sign in with Google", the message below it.
- **My groups** (`MyGroupsUiState`, sealed):
  - States: `Loading`, `Empty`, `Content(groups)`, `Error(kind: LoadError = UNAVAILABLE | NO_CONNECTION | OTHER)`
    with a "Retry" button. `UNAUTHORIZED` → stays `Loading` (navigation leaves the screen).
  - Each row: the name (start), role text (end).
  - The FAB "Create group" (`Icons.Filled.Add`, no direction) is shown in every state except `Loading`.
  - Loading happens on `init` and on "Retry".
- **Create dialog** (`CreateGroupUiState`, sealed, a second `StateFlow`):
  - States: `Hidden`, and `Editing(name, check: NameCheck, inProgress, error: CreateError?)`.
  - `NameCheck`: `OK | BLANK | TOO_LONG`. "Create" is enabled only for `OK` and not in progress.
  - Supporting text: "n/50" (digits only), plus "The name is too long." when `TOO_LONG`. `n` is the code
    point count of the stripped name (`GroupName.codePoints(GroupName.strip(name))`), the same value
    `NameCheck` uses.
    `GroupNameTest` checks that "  😀a  " counts 2.
  - `CreateError`: `NAME_INVALID` (400) | `UNAVAILABLE` | `NO_CONNECTION` | `OTHER`.
  - 201 → `Hidden`, then reload (`Loading` → `Content`).
  - The stripped name is sent.
  - `GroupName.strip` removes code points with `Character.isWhitespace` at both ends, like Java
    `String.strip()`. Kotlin `trim()` would also strip NBSP and make a name like " " blank, which is
    stricter than the server (NFR-04). `String.strip()` itself is not available at minSdk 26.
- **Settings**:
  - An "Account" section with a "Sign out" row (`SettingsViewModel.onSignOut()` → `auth.signOut()`), no
    dialog.
  - The constructor gains `AuthRepository`.

| key | en | iw | ru |
|---|---|---|---|
| sign_in_subtitle | A shared weekly shopping list | רשימת קניות שבועית משותפת | Общий список покупок на неделю |
| sign_in_with_google | Sign in with Google | כניסה עם Google | Войти через Google |
| sign_in_expired | Your sign-in has expired. Please sign in again. | תוקף הכניסה פג. יש להיכנס שוב. | Срок входа истёк. Войдите снова. |
| sign_in_no_google_account | No Google account on this phone. Add one in the phone settings and try again. | אין חשבון Google בטלפון הזה. יש להוסיף חשבון בהגדרות הטלפון ולנסות שוב. | На телефоне нет аккаунта Google. Добавьте его в настройках телефона и попробуйте снова. |
| sign_in_failed | Sign-in failed. Try again. | הכניסה נכשלה. אפשר לנסות שוב. | Не удалось войти. Попробуйте снова. |
| error_server_unavailable | The server is temporarily unavailable. Try again later. | השרת אינו זמין כרגע. אפשר לנסות שוב מאוחר יותר. | Сервер временно недоступен. Попробуйте позже. |
| error_no_connection | No connection to the server. | אין חיבור לשרת. | Нет соединения с сервером. |
| error_general | Something went wrong. | משהו השתבש. | Что-то пошло не так. |
| action_retry | Retry | לנסות שוב | Повторить |
| role_admin | Admin | מנהל | Администратор |
| role_member | Member | חבר | Участник |
| create_group | Create group | יצירת קבוצה | Создать группу |
| create_group_name_label | Group name | שם הקבוצה | Название группы |
| create_group_name_too_long | The name is too long. | השם ארוך מדי. | Слишком длинное название. |
| create_group_name_invalid | The name is not valid. | השם אינו תקין. | Недопустимое название. |
| action_create | Create | יצירה | Создать |
| action_cancel | Cancel | ביטול | Отмена |
| settings_account | Account | חשבון | Аккаунт |
| sign_out | Sign out | יציאה מהחשבון | Выйти из аккаунта |
| loading | Loading | טעינה | Загрузка |

- `loading` is the progress indicator's content description.
- The Hebrew roles use the masculine forms common in apps. The developer may prefer other wording.
- Layout uses start/end only. The only directional icon stays `AutoMirrored.Filled.ArrowBack`.

## 6. Tests (each name starts with its ID)

**AuthInterceptor and Authenticator**
- MockWebServer started on the loopback address. The client gets a `Dns` that maps `api.test` and
  `other.test` to loopback, so two host names reach one server.
- `FakeTokenProvider` counts `idToken(true)` and `endExpiredSession()` calls.

| Test | Expected |
|---|---|
| ADR-006 header to `api.test` | `Bearer t1` |
| ADR-006 no header to `other.test` | header absent |
| ADR-006 same host `api.test`, another port (a second MockWebServer) | header absent on the second server |
| ADR-006 same host and port, `https` base vs an `http` request | header absent (pure `isApiOrigin` unit check, no TLS server needed) |
| ADR-012 `idToken(false)` returns `NetworkFailure` in the interceptor | the call throws `TokenRefreshNetworkException`, `toApiError()` gives `NO_CONNECTION`, 0 sign-outs, 0 requests reach the server |
| 401 → forced refresh → 200 | 2 requests, the second with `t2`; 1 refresh; 0 sign-outs |
| 401, 401 | exactly 2 requests, 1 refresh, 1 sign-out, the call returns 401 (no loop) |
| 503 | 1 request, 0 refreshes, 0 sign-outs, code 503 |
| 401, then the refresh fails for network reasons | `TokenRefreshNetworkException`, 0 sign-outs |
| 401, then the refresh says invalid user | 1 sign-out |
| NoUser in the interceptor | no header |

**`toApiError` / `ApiResultTest`**
- 400, 401, 500 and 503 `HttpException`s, an `IOException`, `TokenRefreshFailedException`.

**`GroupsRepositoryTest`** (MockWebServer and the real `Json`/Retrofit)
- The full group JSON decodes to the full `Group`.
- An unknown field is ignored.
- POST sends `{"name":"…"}` to `/api/groups`.
- 201 → `Success`; 400 → `BAD_REQUEST`; 503 → `UNAVAILABLE`; a disconnect → `NO_CONNECTION`.

**`GroupNameTest`** (BR-16)
- Surrounding spaces are stripped.
- Blank: spaces, tabs, U+2003.
- " " is **not** blank (Java rule).
- 50 code points are allowed: 50 × "😀", which is 100 chars.
- 51 code points are too long.
- Inner spaces are kept.

**ViewModels** (Turbine, `StandardTestDispatcher` via `MainDispatcherRule`)
- **Sign-in:** success; cancelled → no message; no account; no connection; failure; the expired session
  gives the initial `EXPIRED`.
- **My groups:** `Loading` → `Content` / `Empty` / each `Error`; "Retry" reloads.
- **503:** `Error(UNAVAILABLE)` and `fake.signOutCalls == 0`. This is the M2 kill test.
- **Create:** the button state follows `GroupName`; 201 → dialog hidden and a reload; 400 →
  `NAME_INVALID`; 503 / network in the dialog.
- **Settings:** sign-out calls `signOut()` once.

**BackStackTest**
- `resetTo` never empties the stack (checked after each step) and leaves exactly `[key]`.
- `followSession` in both directions; no change when the stack already matches.

**Mutations** (ADR-016). One at a time, each restored by editing it back, then `./gradlew clean` before
the next run and before the final build.

| Mutation | Expected kill |
|---|---|
| **M1**: the prior-401 check removed from `TokenAuthenticator` | "401, 401": the test asserts exactly 2 requests and 1 refresh (the call ends in `ProtocolException` after 20 follow-ups) |
| **M2**: `toApiError()` maps 503 to `UNAUTHORIZED` | the My-groups 503 test (state stays `Loading`, not `Error(UNAVAILABLE)`) and `ApiResultTest` 503 |
| **M3**: the origin check removed from `AuthInterceptor` (the header always added) | the `other.test` and other-port header tests |

## 7. Lint
- Run `lintDebug` with `warningsAsErrors`.
- Expected clean:
  - The cleartext `domain-config` is not a base-config, so `InsecureBaseConfiguration` does not fire.
  - The `.invalid` URL is not flagged.
  - There are no `%d` strings, so `PluralsCandidate` does not fire.
  - Every new string is in all three folders, so `MissingTranslation` does not fire.
- Possible warnings from library binaries (for example `TrustAllX509TrustManager` in a dependency) or
  `CredentialManager*` checks: if any appear, I stop and report each with a proposed `lint.xml` entry and
  reason. I do not silence any of them without the developer's OK.

## 8. Order of work and the docs commit
1. `docs/decisions.md` is already updated by the developer (the Retrofit/OkHttp evidence,
   `GetSignInWithGoogleOption`, the `getIdToken(false)` source). I do not edit it. `android/CLAUDE.md` is
   updated together with the code (code commit).
2. Build files → `data/` → ViewModels → screens → strings → `android/CLAUDE.md` → tests → mutations →
   final build.
3. Report: `prompts/2b-report.md`, as the prompt lists.

## Verification
- From `android/`:
  1. `./gradlew assembleDebug lintDebug testDebugUnitTest`
  2. `./gradlew assembleRelease` (unsigned)
  3. `aapt2 dump xmltree --file AndroidManifest.xml` on both APKs: `networkSecurityConfig` in debug only
  4. `API_BASE_URL` in both generated `BuildConfig.java` files
  5. `./gradlew clean`
- Git checks:
  - `git check-ignore -v -n --no-index android/app/src/debug/AndroidManifest.xml android/app/src/debug/res/xml/network_security_config.xml`
    must print `::` lines (not ignored).
  - `git status --short` after the build: no `build/` output, no `local.properties`.
- No emulator (NFR-10).
- **Manual check (developer):**
  1. Start the backend: `cd backend && ./mvnw spring-boot:run` (Docker running). Then
     `adb reverse tcp:8080 tcp:8080`. Install the debug build on the Galaxy A35 from Android Studio.
  2. Start the app. Expected: the sign-in screen.
  3. Tap "Sign in with Google" and pick an account. Expected: "My groups" with "No groups yet" and the
     FAB.
  4. Open the picker and cancel it. Expected: no message.
  5. Create a group named "  Home  ". Expected: the list shows "Home" with "Admin". Typing more than 50
     characters disables "Create" and shows "The name is too long."
  6. Force-stop and reopen the app. Expected: "My groups" directly, still signed in.
  7. Stop the backend and tap "Retry". Expected: "No connection to the server." with "Retry", and no
     sign-out. Start the backend and tap "Retry". Expected: the list.
  8. Settings → "Sign out". Expected: the sign-in screen without a message. Sign in again. Expected: the
     group is still there.
  9. Switch to Hebrew. Expected: the sign-in screen, the list, the dialog and Settings are mirrored: role
     at the left, FAB at the bottom left, the back arrow pointing right.
  10. Android 13 Go phone (USB debugging on, `adb reverse`): sign in and see "My groups". Expected: the
      same results as steps 3 and 5.

## Open questions
None. The two findings (Retrofit POM on OkHttp 4.12.0, the `getIdToken(false)` source) are already in
ADR-012.

## Plan review changes (round 1)
1. `MutableContextWrapper`: the official sentence is quoted in section 1.2. It is kept, as a local only.
2. The token goes only when scheme, host and port all equal `API_BASE_URL` (`isApiOrigin`, shared by the
   interceptor and the Authenticator). New tests cover another port and another scheme; M3 removes the
   check.
3. New test: `NetworkFailure` in the interceptor → `TokenRefreshNetworkException` → `NO_CONNECTION`, 0
   sign-outs.
4. The "n/50" counter counts the code points of the stripped name (the same value as `NameCheck`).
5. Hebrew `loading`: "טעינה".
