# Step 2c-1 plan: the group screen and members

Prompt: `prompts/2c-1-group-screen.md`. Its last line: "Last line of this prompt: the step is 2c-1, the group screen and members."

## Context
In step 2b a tap on a group in "My groups" does nothing. ADR-012 "Step 2c-1" (the spec) adds the group screen: it lists the members (FR-08), lets an ADMIN change roles (FR-09) and remove members, and lets anyone leave (FR-10, BR-03). This step also turns `ApiError` into a sealed type, so the client can tell 404, 403 and 409 `LAST_ADMIN` apart. It adds no new libraries, no mutations and no Compose UI tests.

## 1. Verify before you plan: sources
Sources were unpacked from the Gradle cache into the scratchpad and read there.

1. **Retrofit 3.0.0** (`retrofit-3.0.0-sources.jar`):
   - In `HttpServiceMethod.parseAnnotations`, a suspend function whose return type is `Unit` sets `continuationIsUnit` (`Utils.isUnit`). `SuspendForBody` then calls `KotlinExtensions.awaitUnit`, which is `awaitNullable`.
   - `OkHttpCall.parseResponse` turns a 204 or 205 into `Response.success(null, …)`. So `suspend fun removeMember(...): Unit` with `@DELETE` returns normally on 204. `Response<Unit>` is not needed.
   - A `PUT` that returns `Member` goes through the plain `await()` path (body converter).
   - Non-2xx: `await`/`awaitNullable` resume with `HttpException(response)` (`KotlinExtensions.kt`). A transport failure resumes with the `IOException` from `onFailure`.
2. **Error body:**
   - Retrofit `OkHttpCall.parseResponse` handles a non-2xx response with `Utils.buffer(rawBody)`. That copies the whole body into an okio `Buffer`, and the network body is closed in `finally`. So `HttpException.response()?.errorBody()` is an in-memory body, and reading it does no network I/O.
   - `HttpException.response()` is `@Nullable` (it is null after the exception has been serialized).
   - OkHttp 5.5.1 `ResponseBody.string()` is `source().use { … }`: it consumes and closes the body, so it can be read only once. The charset is `contentType().charsetOrUtf8()`. The backend sends `application/problem+json` without a charset, so UTF-8 is used.
   - The backend sets `MediaType.APPLICATION_PROBLEM_JSON` in `ApiExceptionHandler.handleApi`, and `AddItemTest` asserts that content type.
   - The body is read in exactly one place: a private `HttpException.conflictCode()` called only from `toApiError()`, and only for a 409. The content type is not checked: a body that is not JSON fails to parse, which gives `code = null`, the same as a missing body.
3. **Backend JSON:**
   - Members (`MemberResponse` record, `MembershipRepository.findMembersForCaller`): `[{"userId":1,"displayName":"…","role":"ADMIN","joinedAt":"2026-12-08T10:00:00Z"}]` (`MemberChangesTest.member(...)`, STRICT).
   - Role `PUT` (`MemberController.changeRole`): 200 with the same member object. The body is `ChangeRoleRequest(Role role)`, so `{"role":"MEMBER"}`.
   - `DELETE`: 204 (`@ResponseStatus(NO_CONTENT)`).
   - `GET /api/me` (`MeController`, `MeResponse(long id, @Nullable String email, String displayName)`): `{"id":…,"email":…,"displayName":…}`.
   - 409 (`Problems.conflict`, `GroupApiTest.LAST_ADMIN`): `{"title":"Conflict","status":409,"detail":"A group must keep at least one admin.","code":"LAST_ADMIN"}`. The member is `code`, a JSON string (`code.name()`).
   - 404: `{"title":"Not Found","status":404,"detail":"Not found."}`. 403: `{"title":"Forbidden","status":403,"detail":"Access is denied."}`. Sources: `ProblemTexts`, `Problems.forStatus`, `ProblemDetailsAccessDeniedHandlerTest`.
   - `GET /api/groups/{id}`: the group shape `{id, name, role, closeDayOfWeek, closeLocalTime, timeZone}` (`GroupAccessTest`).
4. **Navigation 3 1.2.2** (`navigation3-runtime-android-1.2.2-sources.jar`):
   - A key with an argument is a `@Serializable data class GroupKey(val groupId: Long) : NavKey`. `rememberNavBackStack` saves it with the reflective `NavKeySerializer`.
   - The entry gets the key: `entry<GroupKey> { key -> … }` (`EntryProvider.kt`, `content: @Composable (K) -> Unit`). Its content key is `"$key:${key::class}"` (`NavEntry.defaultContentKey`), so each group id gets its own entry.
   - The ViewModel gets the id through Hilt assisted injection:
     - Hilt 2.61 `@HiltViewModel(assistedFactory = …)` (`HiltViewModel.java` in `hilt-android-2.61-sources.jar`).
     - androidx.hilt 1.4.0 `hiltViewModel<VM, VMF>(creationCallback = { it.create(key.groupId) })` (`HiltViewModel.kt` in `hilt-lifecycle-viewmodel-compose-1.4.0-sources.jar`).
     - The entry's `ViewModelStore` is cleared on pop: `ViewModelStoreNavEntryDecorator` has `onPop = { clearKey(key) }` (lifecycle-viewmodel-navigation3 2.11.1).
     - Note: ADR-012 lists "@AssistedInject validation" as a possible breaking change in Hilt 2.61 that was "not used". This step uses it, and the build is the check.
   - **"My groups" fresh after leave or 404:** I pick the Navigation 3 result API, `androidx.navigation3.runtime.result` (`ResultEventBus`, `ResultEffect`, `rememberResultEventBusNavEntryDecorator`, all in 1.2.2 runtime).
     - How it works: the group screen's close callback in `AppNavigation` calls `sendResult(GroupsChanged)` and then `popUnlessRoot()`. The "My groups" entry has `ResultEffect<GroupsChanged> { viewModel.onGroupsChanged() }`. The bus keeps the event in a buffered `Channel` until "My groups" is composed again, then that entry's ViewModel (still in the back stack) reloads once.
     - Why this mechanism:
       - It is the library's own way to return a result to an entry below, with no new library.
       - The reload happens only when the group screen reports a change. Plain back from the group screen does not reload.
       - A "reload on every re-entry" `LaunchedEffect` would also reload after the Activity is recreated (language change) and would double the first load.
       - A singleton event bus of our own would duplicate what the library offers.
     - The cost: the bus is not saved across process death. That does not matter here, because after process death "My groups" gets a new ViewModel, which loads anyway.
5. **Step 2b `when` blocks over `ApiError`:** both are in `MyGroupsViewModel` (`load()` and `onCreateConfirm()`). The other uses are `assertEquals` in tests.
   - Before this step, `toApiError()` mapped 404, 403 and 409 to `OTHER` through its `else` branch.
   - After it, `NOT_FOUND`, `FORBIDDEN` and `is Conflict` are listed next to `OTHER` in both blocks, so they still give `LoadError.OTHER` and `CreateError.OTHER`. A new test pins this.
   - `ApiResultTest` line `assertEquals(ApiError.OTHER, http(404)…)` changes to `NOT_FOUND`. That change is intended.

## 2. Files
New (main, under `io/github/shtaigen/shoppinglist/`):
- `data/groups/Member.kt`: the `Member` and `ChangeRoleRequest` models.
- `data/me/Me.kt`, `data/me/MeApi.kt`, `data/me/MeRepository.kt`, `data/me/MeModule.kt`: `GET /api/me`, only `id`.
- `feature/groups/GroupViewModel.kt`: the screen state, menus, dialogs and actions.
- `feature/groups/GroupScreen.kt`: the Compose screen and its dialogs.
- `ui/navigation/GroupsChanged.kt`: `@Serializable data object GroupsChanged`, the result type.

Changed:
- `data/network/ApiResult.kt`: sealed `ApiError`, `conflictCode()`, `ConflictCodes`.
- `data/network/NetworkModule.kt`: `provideMeApi`.
- `data/groups/GroupsApi.kt`, `GroupsRepository.kt`: the four endpoints.
- `feature/groups/MyGroupsViewModel.kt`: the new `when` branches and `onGroupsChanged()`.
- `feature/groups/MyGroupsScreen.kt`: tapping a row calls `onOpenGroup(id)`; the "tap does nothing" comment goes.
- `ui/navigation/NavKeys.kt`: `GroupKey(groupId)`.
- `ui/navigation/BackStack.kt`: `push(key)`, which adds unless the top is equal, so a double tap does not stack the same group twice.
- `ui/navigation/AppNavigation.kt`: the `GroupKey` entry, the result-bus decorator and `ResultEffect`.
- `res/values{,-iw,-ru}/strings.xml`: the new strings (section 4).
- `android/CLAUDE.md`: the `data/` layout (`data/me`), the error model (sealed `ApiError`, `Conflict(code)`, the body read only in `toApiError()`), and screen results through the Navigation 3 `ResultEventBus`.

Tests (new or changed):
- `ApiResultTest`
- `GroupsRepositoryTest`
- new `MeRepositoryTest`
- `FakeGroupsRepository` (new queues)
- new `FakeMeRepository`
- new `GroupViewModelTest`
- `MyGroupsViewModelTest` (step 2b behaviour for 404/403/409, `onGroupsChanged`)
- `BackStackTest` (`push`)

Unchanged and still green: `MyGroupsNetworkTest` (M2), `TokenAuthenticatorTest`, `AuthInterceptorTest`.

## 3. `data/` signatures
```kotlin
// data/network/ApiResult.kt
sealed interface ApiError {
    data object UNAUTHORIZED : ApiError
    data object BAD_REQUEST : ApiError
    data object FORBIDDEN : ApiError          // 403
    data object NOT_FOUND : ApiError          // 404 (BR-01: removed, or group deleted)
    data class Conflict(val code: String?) : ApiError   // 409; code from Problem Details, null if missing/broken
    data object UNAVAILABLE : ApiError
    data object NO_CONNECTION : ApiError
    data object OTHER : ApiError
}
object ConflictCodes { const val LAST_ADMIN = "LAST_ADMIN" }   // ADR-005
fun Throwable.toApiError(): ApiError   // + HTTP_FORBIDDEN, HTTP_NOT_FOUND, HTTP_CONFLICT -> Conflict(conflictCode())
private fun HttpException.conflictCode(): String?
//   response()?.errorBody()?.string() -> Json.parseToJsonElement -> (as? JsonObject)?["code"]
//   (as? JsonPrimitive)?.takeIf { it.isString }?.content; SerializationException/IOException/IllegalArgumentException -> null
```
- The object names stay in upper case, so the step 2b call sites (`ApiError.UNAUTHORIZED`, …) compile unchanged.
- The body is never logged (NFR-02).
- `apiCall` is unchanged.

```kotlin
// data/groups
@Serializable data class Member(val userId: Long, val displayName: String, val role: GroupRole, val joinedAt: String)
@Serializable data class ChangeRoleRequest(val role: GroupRole)
interface GroupsApi { // + existing
    @GET("api/groups/{groupId}") suspend fun group(@Path("groupId") groupId: Long): Group
    @GET("api/groups/{groupId}/members") suspend fun members(@Path("groupId") groupId: Long): List<Member>
    @PUT("api/groups/{groupId}/members/{userId}/role")
    suspend fun changeRole(@Path("groupId") groupId: Long, @Path("userId") userId: Long, @Body body: ChangeRoleRequest): Member
    @DELETE("api/groups/{groupId}/members/{userId}")
    suspend fun removeMember(@Path("groupId") groupId: Long, @Path("userId") userId: Long)   // Unit, 204
}
interface GroupsRepository { // + existing
    suspend fun group(groupId: Long): ApiResult<Group>
    suspend fun members(groupId: Long): ApiResult<List<Member>>
    suspend fun changeRole(groupId: Long, userId: Long, role: GroupRole): ApiResult<Member>
    suspend fun removeMember(groupId: Long, userId: Long): ApiResult<Unit>   // leave = removeMember(groupId, myId)
}
// data/me
@Serializable data class Me(val id: Long)          // email and displayName are not modelled (ignoreUnknownKeys), NFR-02
interface MeApi { @GET("api/me") suspend fun me(): Me }
interface MeRepository { suspend fun myId(): ApiResult<Long> }
class NetworkMeRepository @Inject constructor(private val api: MeApi) : MeRepository
@Module @InstallIn(SingletonComponent::class) abstract class MeModule { @Binds … }
```

## 4. UI

**Navigation:**
- Tapping a group in "My groups" calls `backStack.push(GroupKey(group.id))`.
- In the entry: `GroupScreen(viewModel = hiltViewModel<GroupViewModel, GroupViewModel.Factory>(creationCallback = { it.create(key.groupId) }), onBack = { backStack.popUnlessRoot() }, onClosed = { bus.sendResult(GroupsChanged); backStack.popUnlessRoot() })`.
- The toolbar arrow (`AutoMirrored.Filled.ArrowBack`) and system back pop the screen without a result.
- `entryDecorators` gains `rememberResultEventBusNavEntryDecorator(bus)`, with `bus = rememberResultEventBus()`.

**ViewModel** (`@HiltViewModel(assistedFactory = GroupViewModel.Factory::class)`, `@AssistedInject constructor(@Assisted groupId: Long, groups: GroupsRepository, me: MeRepository)`):
```kotlin
sealed interface GroupUiState {
    data object Loading; data class Error(val kind: LoadError)   // LoadError reused from step 2b
    data object Gone      // 404: dialog with the text, OK/dismiss -> onClosed
    data object Left      // leave succeeded: screen calls onClosed at once
    data class Content(val group: Group, val rows: List<MemberRow>, val busy: Boolean = false,
                       val dialog: GroupDialog? = null, val message: GroupMessage? = null) { val onlyMember get() = rows.size == 1 }
}
data class MemberRow(val member: Member, val isMe: Boolean, val actions: List<MemberAction>)
enum class MemberAction { MAKE_ADMIN, MAKE_MEMBER, REMOVE }
sealed interface GroupDialog { data class ConfirmRemove(val member: Member); data class ConfirmLeave(val onlyMember: Boolean); data object ConfirmSelfDemotion }
enum class GroupMessage { LAST_ADMIN, NOT_ADMIN, UNAVAILABLE, NO_CONNECTION, OTHER }
```

Loading:
- The first load and Retry go through `Loading`, then the group, members and `/api/me` with three `async` calls in one `coroutineScope`.
- If any of the three fails, the first failure in the order group, members, me decides the state:
  - `UNAUTHORIZED` stays `Loading` (sign-out navigation, as in step 2b).
  - `NOT_FOUND` gives `Gone`.
  - `UNAVAILABLE` and `NO_CONNECTION` give their own `Error`.
  - Everything else gives `Error(OTHER)`.
- `myId` is kept after the first successful load.

Menus, computed in the ViewModel from `group.role` (the caller's role from `GET /api/groups/{id}`):
- ADMIN, another member's row: `MAKE_MEMBER` if that member is ADMIN, otherwise `MAKE_ADMIN`; then `REMOVE`.
- ADMIN, own row: `MAKE_MEMBER` only.
- MEMBER: no actions on any row.
- `isMe` means `userId == myId`.

Actions:
- Make admin and make member for another row run at once.
- Make member on the own row, Remove and Leave open a dialog first.
- While an action runs, `busy = true`: the menus and "Leave group" are disabled, which stops double taps.

After success:
- A role change refreshes the group and the members.
- A removal refreshes the members.
- A refresh keeps `Content` with `busy` and does not flash `Loading`. A refresh failure goes to `Error` or `Gone` as above.
- Leave gives `Left`.

Action errors:
| Error | Result |
|---|---|
| `Conflict("LAST_ADMIN")` | message `LAST_ADMIN` |
| `FORBIDDEN` | message `NOT_ADMIN`, then the group and members are refreshed (the menus follow the new role) |
| `NOT_FOUND` | `Gone` |
| `UNAVAILABLE`, `NO_CONNECTION` | their own messages |
| `Conflict(other or null)`, `BAD_REQUEST`, `OTHER` | `OTHER` |
| `UNAUTHORIZED` | nothing (busy is cleared) |

Messages show in a `Snackbar`; the screen calls `onMessageShown()` after it.

**Screen:**
- `Scaffold` with a `TopAppBar`: the title is the group name, and the navigation icon is the AutoMirrored back arrow.
- Below it, a header row "Your role: Admin" and the section title "Members".
- One row per member, in a `LazyColumn` with key `userId`:
  - the name in its own `Text` (weight 1, ellipsis);
  - "(you)" in a separate `Text`, so the two texts never mix directions;
  - the role text;
  - for an ADMIN, a `MoreVert` `IconButton` (no direction, not mirrored, in `material-icons-core` 1.7.8) with a `DropdownMenu`.
- At the end, "Leave group" as a `TextButton` in the error color.
- Padding uses `horizontal`/`start`/`end` only.
- A member's name inside a sentence (dialogs, the menu's content description) is wrapped in FSI…PDI (`⁨…⁩`), so a Hebrew name in Russian text, or the reverse, renders correctly (ADR-013 isolation).
- `Error` uses the step 2b `ErrorWithRetry` pattern: it moves from `MyGroupsScreen` to an `internal` composable in `feature/groups`.

**Dialogs (`AlertDialog`, confirm and Cancel):**
- remove: title "Remove from the group?", text "%1$s will lose access to this group's lists."
- leave: title "Leave the group?", text "You will lose access to this group's lists." For the only member: "You are the only member. The group will be deleted with its lists and invites." (BR-03)
- self-demotion: title "Stop being an admin?", text "You will no longer be able to manage members of this group."
- Gone: the 404 text with "OK".

**New strings** (Hebrew and Russian wording for review; the three error texts are the ADR table):

| name | English | Russian | Hebrew |
|---|---|---|---|
| group_your_role | Your role: %1$s | Ваша роль: %1$s | התפקיד שלך: %1$s |
| group_members | Members | Участники | חברי הקבוצה |
| member_you | (you) | (вы) | (את/ה) |
| member_actions | Actions for %1$s | Действия: %1$s | פעולות עבור %1$s |
| action_make_admin | Make admin | Сделать администратором | הפיכה למנהל |
| action_make_member | Make member | Сделать участником | הפיכה לחבר |
| action_remove_member | Remove from group | Удалить из группы | הסרה מהקבוצה |
| action_leave_group | Leave group | Выйти из группы | יציאה מהקבוצה |
| action_remove | Remove | Удалить | הסרה |
| action_leave | Leave | Выйти | יציאה |
| action_ok | OK | ОК | אישור |
| remove_member_title | Remove from the group? | Удалить из группы? | להסיר מהקבוצה? |
| remove_member_text | %1$s will lose access to this group's lists. | %1$s потеряет доступ к спискам этой группы. | ל־%1$s לא תהיה עוד גישה לרשימות של הקבוצה. |
| leave_group_title | Leave the group? | Выйти из группы? | לצאת מהקבוצה? |
| leave_group_text | You will lose access to this group's lists. | Вы потеряете доступ к спискам этой группы. | לא תהיה לך עוד גישה לרשימות של הקבוצה. |
| leave_group_only_member_text | You are the only member. The group will be deleted with its lists and invites. | Вы единственный участник. Группа будет удалена вместе со списками и приглашениями. | את/ה החבר/ה היחיד/ה. הקבוצה תימחק יחד עם הרשימות וההזמנות שלה. |
| demote_self_title | Stop being an admin? | Перестать быть администратором? | להפסיק להיות מנהל/ת? |
| demote_self_text | You will no longer be able to manage members of this group. | Вы больше не сможете управлять участниками этой группы. | לא תוכל/י יותר לנהל את חברי הקבוצה. |
| error_last_admin | A group must keep at least one admin. | В группе должен остаться хотя бы один администратор. | בקבוצה חייב להישאר לפחות מנהל אחד. |
| error_group_gone | This group is no longer available. | Группа больше недоступна. | הקבוצה כבר לא זמינה. |
| error_not_admin | You are no longer an admin of this group. | Вы больше не администратор этой группы. | אינך מנהל/ת של הקבוצה הזו יותר. |

The self-demotion confirm button reuses `action_make_member`. Cancel and Retry reuse the step 2b strings.

## 5. Lint
- Expected: 0 errors and 0 warnings, with the same 4 informational hints as step 2b.
- Risks I checked for:
  - `MissingTranslation`: every string goes into all three files.
  - `UnusedResources`: every new string is used.
  - `StateFlowValueCalledInComposition`: states are collected with `collectAsStateWithLifecycle`.
  - `RtlHardcoded`: start/end only.
  - `StringFormatInvalid`: `%1$s` appears in all translations.
- Any new warning gets fixed, not suppressed. If a fix is not possible, I stop and ask, and nothing goes into `lint.xml` without a reason and approval.

## 6. Tests (every test names its ID)
- **`ApiResultTest`:**
  - ADR-005 404 → `NOT_FOUND` and 403 → `FORBIDDEN`.
  - BR-03 409 with the backend's exact `LAST_ADMIN` body (`application/problem+json`) → `Conflict("LAST_ADMIN")`.
  - 409 with an empty body, with a broken body `{"code":`, with a non-string `{"code":5}` and with an array body → each `Conflict(null)`.
  - The existing 401, 503, 400, 500 and network tests stay.
- **`GroupsRepositoryTest`** (MockWebServer):
  - `GET /api/groups/7`.
  - `GET /api/groups/7/members` (member shape plus an unknown field).
  - `PUT /api/groups/7/members/12/role` with body exactly `{"role":"MEMBER"}`, reading the 200 member.
  - `DELETE /api/groups/7/members/12` with 204 → `Success(Unit)`.
  - A 409 `LAST_ADMIN` problem+json through the real client → `Failure(Conflict("LAST_ADMIN"))`.
- **`MeRepositoryTest`:** `GET /api/me`, the `id` is read, and `email` and `displayName` are ignored.
- **`GroupViewModelTest`** (Turbine, `MainDispatcherRule`):
  - FR-08: loading then content; "(you)" by `myId`.
  - Each load error (UNAVAILABLE, NO_CONNECTION, OTHER, a failure of only `/api/me`), and Retry loads all three again.
  - 401 stays Loading.
  - BR-02: the ADMIN menus (another ADMIN, another MEMBER, own row) and the MEMBER view with no menus.
  - FR-09: a role change sends the right call, then refreshes.
  - Self-demotion opens the confirm dialog; after success the refreshed role is MEMBER and all menus are empty.
  - FR-10: remove confirm → `removeMember` → members refreshed.
  - Leave → `Left`.
  - BR-03: the only-member leave dialog has `onlyMember = true`.
  - `LAST_ADMIN` on self-demotion → message.
  - BR-03, the leave path: the only ADMIN leaves while another MEMBER exists. `removeMember` returns `Conflict("LAST_ADMIN")`. Expected: message `LAST_ADMIN`, the state stays `Content` (not `Left`), so nothing is popped, and `busy` is cleared.
  - BR-01 404 on an action and on load → `Gone`.
  - 403 → `NOT_ADMIN` message and a refresh.
  - A `Conflict(null)` → `OTHER`.
- **`MyGroupsViewModelTest`:**
  - ADR-012: 404, 403 and 409 on load and on create still give the general error (step 2b behaviour).
  - `onGroupsChanged()` loads again.
- **`BackStackTest`:** `push` does not add a key equal to the top.
- No mutations (ADR-012 2c-1, ADR-016).

## 7. Build and git checks (Git Bash, from `android/`)
- `./gradlew assembleDebug lintDebug testDebugUnitTest`.
- Then from the repository root: `git status --short`. Expected: only the files above plus `prompts/2c-1-group-screen.md` and `prompts/2c-1-report.md`. No `build/` output and no `local.properties`.
- No commit, no push.
- Then `prompts/2c-1-report.md`: what was created, the sources, the build and test summary, the git output, any differences from this plan, and the manual check steps.

## 8. Manual check (Galaxy A35, local backend, `adb reverse tcp:8080 tcp:8080`, debug build)
1. Sign in and open "My groups". Tap a group. **Expected:** the group screen with the name, "Your role: Admin" and one row with "(you)", whose menu has only "Make member". Back returns to "My groups" (toolbar arrow and system back). *SQL step A here:* add a test user and a MEMBER membership in this group.
2. Open the group again. **Expected:** two rows. The test member's menu shows "Make admin" and "Remove from group".
3. Make the test member admin. **Expected:** their role shows Admin, and their menu shows "Make member" and "Remove". Then make them member again. **Expected:** Member.
4. As the only ADMIN, choose your own "Make member" and confirm. **Expected:** "A group must keep at least one admin." and nothing changes.
5. With the test member as MEMBER, tap "Leave group" and confirm. **Expected:** "A group must keep at least one admin.", and you stay on the screen.
6. Make the test member admin, then demote yourself and confirm. **Expected:** "Your role: Member", no menus anywhere, "Leave group" still shown. *SQL step B:* restore your ADMIN role. Back, then reopen. **Expected:** the ADMIN view.
7. Remove the test member and confirm. **Expected:** one row left.
8. *SQL step C:* add the test member again, then delete your own membership. Then try an action (for example "Make admin"). **Expected:** "This group is no longer available.", and OK returns to "My groups", where the group is gone.
9. Create a group "Solo", open it and tap "Leave group". **Expected:** the dialog says the group will be deleted with its lists and invites. Confirm. **Expected:** back on "My groups", and "Solo" is gone.
10. In a group with the test member as a second ADMIN (*SQL step D*), leave and confirm. **Expected:** the normal leave text, the return, and the group gone from the list.
11. Switch to Hebrew. **Expected:** the group screen, the menus, the dialogs and the snackbar are mirrored (back arrow on the right pointing right, "(את/ה)" on the correct side of the name). Russian too.
12. Stop the backend and open a group. **Expected:** "No connection to the server." with Retry and no sign-out. Start the backend and press Retry. **Expected:** the screen loads.

The developer's assistant gives the SQL at steps A to D.

## 9. Open questions
None. The review accepted the Hebrew and Russian wording. ADR-012 "Step 2c-1", "Plan findings" records these choices: the assisted ViewModel, the result bus, `push` without duplicates, the 404 dialog and the action snackbars, the 409 body read only in `toApiError()`, FSI/PDI around names, and `Me` as `{id}`.
