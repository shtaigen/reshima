# Step 2c-1: the group screen and members

Work in plan mode. Do not change any file until the developer approves the plan.

## Read first
- `CLAUDE.md` (root) and `android/CLAUDE.md`: how we work, the "Never" lists.
- `docs/decisions.md`: ADR-012, its sections "Step 2c: split" and "Step 2c-1: the group screen and members" (written for this step; they are the specification), and "Step 2b" (the pattern for `data/`, `ApiResult`, `toApiError()` and error handling); ADR-005 (Problem Details, 409 `code`, `LAST_ADMIN`); ADR-006 (`GET /api/me`); ADR-007 (the groups and members API table and "Membership changes", the `group` shape in "Group settings"); ADR-013; ADR-016 (mutations, one-phone manual checks).
- `docs/requirements.md`: FR-08, FR-09, FR-10, BR-01, BR-02, BR-03, section 1 (roles), section 6 item 5, NFR-02, NFR-04, NFR-07, NFR-10.
- The existing code in `android/app/src/main/java/...` and its tests (`data/`, `feature/groups`, `ui/navigation`): extend it, do not rewrite it.
- The backend sources of the endpoints you call (`backend/src/main/java/.../group`, `.../user/MeResponse.java`, the Problem Details advice): the exact JSON of responses and errors comes from there, not from guesses.

If an ADR does not decide a question you need answered, stop and ask. Do not invent a decision.

## Goal
Implement exactly the ADR-012 "Step 2c-1" section:
- Tapping a group in "My groups" opens the group screen (a new `@Serializable` `NavKey` that carries the group id). Back returns to "My groups".
- The group screen loads `GET /api/groups/{groupId}`, `GET /api/groups/{groupId}/members` and `GET /api/me` together; one error with "Retry" if any fails.
- Members with name and role; the caller's row (by `userId == me.id`) marked "(you)".
- ADMIN: a menu on each row as the ADR describes (another member: the role it does not have, and "Remove from group"; own row: "Make member" only). MEMBER: no menus. "Leave group" for everyone.
- Confirmation dialogs before remove, leave and self-demotion; the only-member leave text warns that the group will be deleted with its lists and invites (BR-03).
- After success: role change → reload group and members; remove → reload members; leave → back to "My groups", which shows the list loaded again.
- `ApiError` becomes a sealed type with `NOT_FOUND`, `FORBIDDEN` and `Conflict(code: String?)`; `code` is read from the Problem Details body in `toApiError()`; a missing or broken body gives `code = null`. The step 2b screens keep their behaviour.
- Error texts from the ADR table in all three languages; 404 → text and return to "My groups"; 403 → text and reload; 409 with another or no `code` → the general error; 401, 503, no connection, other as in step 2b.
- `data/groups` gets the four endpoints; a new `data/me` with `GET /api/me` (only `id` is used; do not keep or log the email, NFR-02).
- Every new string in `values`, `values-iw`, `values-ru` (ADR-013); start/end only; `AutoMirrored` icons where they have a direction.
- No new libraries. If you find you need one, stop and say why (the developer fetches `maven-metadata.xml`).
- Update `android/CLAUDE.md` where the `data/` layout or the error model changes.
- Not in this step: invites and join (2c-2), group settings (2c-3), the list screen (2d), Compose UI tests, mutations.

## Verify before you plan
Name the source (documentation page, library source file with version, or backend source file) for each point:
1. Retrofit 3.0.0: a `suspend` function for `DELETE` with a 204 response (`Unit` return type or `Response<Unit>`), and for `PUT` returning a body; what is thrown on non-2xx (source of `KotlinExtensions.kt` / `HttpServiceMethod.kt` 3.0.0).
2. Reading the error body from `HttpException`: `response()?.errorBody()`, that it can be read only once, the content type `application/problem+json`, and that the body is closed after reading (Retrofit and OkHttp 5.5.1 sources). Where in the code it is read, so `toApiError()` stays the one place.
3. The exact JSON of the backend for: the member list, the role `PUT` response, `GET /api/me`, a 409 `LAST_ADMIN` (the `code` member, its name and type), a 404 and a 403 (from the backend sources or tests).
4. Navigation 3 1.2.2: a key with an argument (the group id), getting it in the entry, and how "My groups" shows a fresh list after returning from leave or from a 404 (its ViewModel stays in the back stack). Say which mechanism you pick and why.
5. The step 2b `when` blocks over `ApiError` that change when it becomes sealed, and that their behaviour stays the same.

## Build on this machine
- Windows, Git Bash, Android SDK at `C:\Android\Sdk`, Temurin 21.
- From `android/`: `./gradlew assembleDebug lintDebug testDebugUnitTest` (same as CI).
- Do not start an emulator (NFR-10). The backend and the phone are for the developer's manual check.

## Tests
- `toApiError()`: 404, 403, 409 with `LAST_ADMIN`, 409 without a body, 409 with a broken body; the existing 401 and 503 tests stay green.
- The repository against MockWebServer (`mockwebserver3`): exact paths, methods and the `PUT` body for each of the four endpoints and `GET /api/me`; unknown fields ignored.
- The group screen ViewModel with Turbine and `kotlinx-coroutines-test`: loading → content and each load error with "Retry"; the ADMIN and MEMBER menus; the "(you)" row; the only-member leave text; role change, remove and leave success; `LAST_ADMIN`; 404 → return; 403 → text and reload; the menus after a self-demotion.
- Every test names its requirement or ADR id.
- No mutations in this step (ADR-012 "Step 2c-1", ADR-016).

## Git checks the plan must include
- `git status --short` after the build: no build output, no `local.properties`.

## Plan contents
1. The sources for each point under "Verify before you plan".
2. Every file to create or change, with a one-line purpose.
3. The classes of `data/` with their public signatures; the new `ApiError` and `toApiError()`.
4. The UI states of the group screen, the dialogs, the navigation change, and every new string in English, Hebrew and Russian.
5. Lint: new warnings and how they are handled.
6. The manual check for the developer, as steps with "Expected", on the Galaxy A35 with the local backend over `adb reverse`, following the ADR list (a test member added with SQL; leave the SQL itself to the developer's assistant, only say at which step it is needed).
7. Open questions, if any.

## Report
When the code is done and the build passes, write `prompts/2c-1-report.md`: what was created, the sources, the build and test summary (tasks, test counts, lint), the git checks with their output, anything that differed from the plan, and the manual check steps. Do not commit or push.

Last line of this prompt: the step is 2c-1, the group screen and members.
