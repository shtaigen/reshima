# Step 2c-1 report: the group screen and members

Prompt: `prompts/2c-1-group-screen.md`. Spec: ADR-012 "Step 2c-1" with its "Plan findings". Plan: approved with two additions from the review: the leave-path `LAST_ADMIN` test and manual step 5. Nothing is committed or pushed.

## What was created
Main code, under `android/app/src/main/java/io/github/shtaigen/shoppinglist/`:

| File | Purpose |
|---|---|
| `data/network/ApiResult.kt` | `ApiError` is a sealed interface: the `UNAUTHORIZED`, `BAD_REQUEST`, `UNAVAILABLE`, `NO_CONNECTION` and `OTHER` objects, plus the new `FORBIDDEN`, `NOT_FOUND` and `Conflict(code: String?)`. `toApiError()` maps 403, 404 and 409. A private `HttpException.conflictCode()` reads the 409 Problem Details `code`; it is called only from `toApiError()`, and the body is never logged. `ConflictCodes.LAST_ADMIN`. |
| `data/groups/Member.kt` (new) | `Member(userId, displayName, role, joinedAt)` and `ChangeRoleRequest(role)` |
| `data/groups/GroupsApi.kt`, `GroupsRepository.kt` | `group`, `members`, `changeRole` (`PUT …/role`, returns `Member`) and `removeMember` (`DELETE`, `Unit`, 204) |
| `data/me/` (new): `Me.kt`, `MeApi.kt`, `MeRepository.kt`, `MeModule.kt` | `GET /api/me` modelled as `{id}` only; `MeRepository.myId()` |
| `data/network/NetworkModule.kt` | `provideMeApi` |
| `feature/groups/GroupViewModel.kt` (new) | Assisted `@HiltViewModel` with the group id. States: `Loading`, `Error`, `Gone`, `Left`, `Content` (rows, busy, dialog, message). It also holds the menus (BR-02), the dialogs, the actions, the refresh and the error mapping. |
| `feature/groups/GroupScreen.kt` (new) | The screen: top bar with the AutoMirrored back arrow, role header, member rows with "(you)" and the `MoreVert` menu, "Leave group", confirmation dialogs, the 404 dialog and the snackbar |
| `feature/groups/GroupsCommon.kt` (new) | `ErrorWithRetry`, `GroupRole.textRes()` and `LoadError.textRes()`, moved out of `MyGroupsScreen` and made `internal`; `isolated(name)` for FSI/PDI |
| `feature/groups/MyGroupsViewModel.kt` | The `when` blocks list `NOT_FOUND`, `FORBIDDEN` and `is Conflict` as the general error (step 2b behaviour). New `onGroupsChanged()`. |
| `feature/groups/MyGroupsScreen.kt` | Rows are clickable (`onOpenGroup`) |
| `ui/navigation/NavKeys.kt`, `BackStack.kt`, `GroupsChanged.kt` (new), `AppNavigation.kt` | `GroupKey(groupId)`, `push(key)`, the `GroupKey` entry, and the `ResultEventBus` with `ResultEffect<GroupsChanged>` in the "My groups" entry |
| `res/values{,-iw,-ru}/strings.xml` | 21 new strings in each language (the plan's table) |
| `android/CLAUDE.md` | The `data/me` layout, the error model, `push` and results through the `ResultEventBus`, assisted ViewModels, `isolated(name)` |

Tests, under `android/app/src/test/java/io/github/shtaigen/shoppinglist/`:
- `ApiResultTest`: rewritten with problem+json bodies, 3 new tests.
- `GroupsRepositoryTest`: 7 new tests.
- `MeRepositoryTest`: new, 1 test.
- `FakeGroupsRepository`: queues and records for the 4 endpoints, plus `member(...)`.
- `FakeMeRepository`: new.
- `GroupViewModelTest`: new, 18 tests.
- `MyGroupsViewModelTest`: 3 new tests.
- `BackStackTest`: 2 new tests.
- `MyGroupsNetworkTest`: changed; see "Differences from the plan".

## Sources (verify before you plan)
All library sources come from the Gradle cache jars of the versions in use; the backend sources come from the repository.
1. **Retrofit 3.0.0**, `HttpServiceMethod.parseAnnotations`:
   - A suspend `Unit` return goes to `SuspendForBody` with `isUnit`, which calls `KotlinExtensions.awaitUnit` → `awaitNullable`.
   - `OkHttpCall.parseResponse` turns 204/205 into `Response.success(null, …)`.
   - A non-2xx response resumes the call with `HttpException(response)`.
2. **The error body:**
   - `OkHttpCall.parseResponse` buffers the non-2xx body (`Utils.buffer`) and closes the raw body.
   - OkHttp 5.5.1 `ResponseBody.string()` is `source().use { … }`: one read, which closes the body, with the charset from `charsetOrUtf8()`.
   - The backend sends `application/problem+json` (`ApiExceptionHandler.handleApi`).
3. **The backend JSON:**
   - `MemberResponse(userId, displayName, role, joinedAt)` (`MemberChangesTest`).
   - `PUT …/role` returns the member; `DELETE` returns 204 (`MemberController`).
   - `MeResponse(id, email, displayName)`.
   - 409: `{"title":"Conflict","status":409,"detail":"A group must keep at least one admin.","code":"LAST_ADMIN"}` (`GroupApiTest.LAST_ADMIN`, `Problems.conflict`).
   - 404 and 403 bodies: `ProblemTexts`, `ProblemDetailsAccessDeniedHandlerTest`.
4. **Navigation 3 1.2.2:**
   - `EntryProvider.entry<K> { key -> }`; the content key is `"$key:${key::class}"` (`NavEntry.defaultContentKey`).
   - The `result/` package: `ResultEventBus` (a buffered `Channel` per type), `ResultEffect`, `rememberResultEventBusNavEntryDecorator`.
   - Hilt 2.61 `HiltViewModel.assistedFactory`; androidx.hilt 1.4.0 `hiltViewModel<VM, VMF>(creationCallback)`.
   - lifecycle-viewmodel-navigation3 2.11.1: `onPop = { clearKey(key) }`.
5. **The step 2b `when` blocks:** only in `MyGroupsViewModel.load()` and `onCreateConfirm()`. Both now list the new cases explicitly as the general error, and three tests pin this.

## Build and tests
Command: Git Bash, from `android/`, after `./gradlew clean`: `./gradlew assembleDebug lintDebug testDebugUnitTest`.
- **BUILD SUCCESSFUL in 35s**, 64 actionable tasks, 64 executed.
- **Tests: 98, 0 failures, 0 errors, 0 skipped.** Step 2b had 63, so 35 are new. Per class:

  | Class | Tests |
  |---|---|
  | GroupViewModelTest | 18 |
  | GroupsRepositoryTest | 13 |
  | MyGroupsViewModelTest | 11 |
  | BackStackTest | 9 |
  | SignInViewModelTest | 8 |
  | ApiResultTest | 7 |
  | AppLanguageTest | 7 |
  | AuthInterceptorTest | 6 |
  | TokenAuthenticatorTest | 6 |
  | SettingsViewModelTest | 6 |
  | GroupNameTest | 5 |
  | MeRepositoryTest | 1 |
  | MyGroupsNetworkTest | 1 |

- **Lint: 0 errors, 0 warnings, 4 hints.** These are the same `OldTargetApi` and `NewerVersionAvailable` hints as in step 2b. Nothing was added to `lint.xml`.
- Compiler: one `w:`, in `MyGroupsNetworkTest.kt:34`: `UnconfinedTestDispatcher` needs `@OptIn(ExperimentalCoroutinesApi)`. That line comes from step 2b and was not changed in this step; left as it was.
- No line in a changed Kotlin file is over 120 characters (checked with `awk`).
- Mutations: none (ADR-012 2c-1, ADR-016).

## Git checks
`git status --short` from the repository root after the build:
```
 M android/CLAUDE.md
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/data/groups/GroupsApi.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/data/groups/GroupsRepository.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/data/network/ApiResult.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/data/network/NetworkModule.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/feature/groups/MyGroupsScreen.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/feature/groups/MyGroupsViewModel.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/ui/navigation/AppNavigation.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/ui/navigation/BackStack.kt
 M android/app/src/main/java/io/github/shtaigen/shoppinglist/ui/navigation/NavKeys.kt
 M android/app/src/main/res/values-iw/strings.xml
 M android/app/src/main/res/values-ru/strings.xml
 M android/app/src/main/res/values/strings.xml
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/data/groups/FakeGroupsRepository.kt
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/data/groups/GroupsRepositoryTest.kt
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/data/network/ApiResultTest.kt
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/feature/groups/MyGroupsNetworkTest.kt
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/feature/groups/MyGroupsViewModelTest.kt
 M android/app/src/test/java/io/github/shtaigen/shoppinglist/ui/navigation/BackStackTest.kt
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/data/groups/Member.kt
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/data/me/
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/feature/groups/GroupScreen.kt
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/feature/groups/GroupViewModel.kt
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/feature/groups/GroupsCommon.kt
?? android/app/src/main/java/io/github/shtaigen/shoppinglist/ui/navigation/GroupsChanged.kt
?? android/app/src/test/java/io/github/shtaigen/shoppinglist/data/me/
?? android/app/src/test/java/io/github/shtaigen/shoppinglist/feature/groups/GroupViewModelTest.kt
?? prompts/2c-1-group-screen.md
?? prompts/2c-1-plan.md
```
- `git status --short --ignored` shows `android/app/build/`, `android/build/` and `android/local.properties` only as ignored (`!!`). No build output and no `local.properties` among the changes.
- `.gitignore` is unchanged.
- Git prints "LF will be replaced by CRLF" for the changed files. The index keeps LF (`git ls-files --eol`: `i/lf w/lf`, `* text=auto`), so these warnings are harmless.

## Differences from the plan
1. **Lint `BidiSpoofing` (an error) on `"⁨$name⁩"`.** Lint's Trojan Source check rejects bidi controls in string literals. Fix, without a suppression: `isolated(name)` builds FSI and PDI from code points (`Char(0x2068)`, `Char(0x2069)`). Behaviour is unchanged.
2. **`MyGroupsNetworkTest` (step 2b, kills M2) failed once in the full run** (`expected Error(UNAVAILABLE) but was Loading`), then passed 5 of 5 times alone.
   - Cause: a race that predates this step. With `UnconfinedTestDispatcher`, the ViewModel resumes on the OkHttp callback thread. The test checked the state right after `loaded.complete()` and `advanceUntilIdle()`, while the ViewModel could still be about to set its state on that thread.
   - Fix (test only): wait for the state to leave `Loading`, with `withContext(Dispatchers.Default) { withTimeout(5_000) { uiState.first { it != Loading } } }`, then assert `Error(UNAVAILABLE)`.
   - It still kills M2: with 503 mapped to 401 the state stays `Loading`, so the test fails on the 5-second timeout.
   - The developer may want this noted in ADR-012 step 2b.
3. **New file `feature/groups/GroupsCommon.kt`:** it holds `ErrorWithRetry` and the two `textRes()` helpers that both screens use, plus `isolated()`. The plan said only that `ErrorWithRetry` would move to "an internal composable in `feature/groups`".
4. **`GroupsChanged` is a plain `data object`, not `@Serializable`.** The result bus keys results by class and never serializes them.
5. **`onClosed` in `AppNavigation` acts only while `GroupKey(id)` is on top.** So a dialog "OK" and a dismissal arriving together send one result and pop once.
6. **More tests than the plan listed:**
   - `GroupViewModelTest`: a second action while one runs is ignored; a final 401 on an action frees the screen; an action a MEMBER is not offered is ignored.
   - `GroupsRepositoryTest`: make admin sends `ADMIN`; a 404 and a 403 through the real client.

## Manual check (Galaxy A35, Android 14; developer)
Setup: start the local backend (`./mvnw spring-boot:run` with Docker), run `adb reverse tcp:8080 tcp:8080`, and install the debug build from Android Studio. The developer's assistant gives the SQL at steps A to D.
1. Sign in and open "My groups". Tap a group. **Expected:** the group screen with the name, "Your role: Admin" and one row with "(you)", whose menu has only "Make member". Back returns to "My groups" (toolbar arrow and system back). *SQL step A:* add a test user and a MEMBER membership in this group.
2. Open the group again. **Expected:** two rows. The test member's menu shows "Make admin" and "Remove from group".
3. Make the test member admin. **Expected:** their role is Admin, and their menu shows "Make member" and "Remove from group". Make them member again. **Expected:** Member.
4. As the only ADMIN, choose your own "Make member" and confirm. **Expected:** "A group must keep at least one admin." and nothing changes.
5. With the test member as MEMBER, tap "Leave group" and confirm. **Expected:** "A group must keep at least one admin.", and you stay on the screen.
6. Make the test member admin, then demote yourself and confirm. **Expected:** "Your role: Member", no menus anywhere, "Leave group" still shown. *SQL step B:* restore your ADMIN role. Back, then reopen. **Expected:** the ADMIN view.
7. Remove the test member and confirm. **Expected:** one row left.
8. *SQL step C:* add the test member again, then delete your own membership. Try an action (for example "Make admin"). **Expected:** "This group is no longer available.", and "OK" returns to "My groups", where the group is gone.
9. Create a group "Solo", open it and tap "Leave group". **Expected:** the dialog says the group will be deleted with its lists and invites. Confirm. **Expected:** back on "My groups", and "Solo" is gone.
10. In a group with the test member as a second ADMIN (*SQL step D*), leave and confirm. **Expected:** the normal leave text, the return, and the group gone from the list.
11. Switch to Hebrew. **Expected:** the group screen, the menus, the dialogs and the snackbar are mirrored: the back arrow is on the right pointing right, and "(את/ה)" is on the correct side of the name. Check Russian too.
12. Stop the backend and open a group. **Expected:** "No connection to the server." with "Retry", and no sign-out. Start the backend and press "Retry". **Expected:** the screen loads.

Deferred to the two-device checks (ADR-016): what the other person sees when they are removed or demoted while their group screen is open.
