# Step 1g-4: group settings (name and weekly schedule)

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root, including the rule for mutation runs) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-007 (all of it; the section "Group settings" is the specification of this step; also "Groups and members API" with the seven steps and the group lock, and the invites' join, which returns the group), ADR-003 (the `groups` columns, `time_zone` checked in Java), ADR-004, ADR-005 (errors, wrong JSON types, logs), ADR-010 (`startedAt` / `closesAt` never change on an ACTIVE list), ADR-011 (all of it: "Close job", lock order, `GroupSchedule`, `CloseProbe`, the line on a changed schedule), ADR-016.
- `docs/requirements.md`: FR-04, FR-05, FR-07, FR-11, BR-01, BR-02, BR-10, BR-16, LS-01, LS-02, NFR-04, NFR-05, NFR-08, section 5 (`groups`), section 6 item 5.
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`groups`: columns and checks).
- Code: `group/GroupController.java`, `group/GroupService.java`, `group/GroupLock.java`, `group/Group.java`, `group/GroupName.java`, `group/GroupResponse.java`, `group/GroupRepository.java`, `group/MembershipRepository.java`, `group/InviteService.java` (join returns the group), `list/WeeklyClose.java`, `list/GroupSchedule.java`, `list/GroupScheduleRepository.java`, `list/WeekListCloser.java`, `list/WeeklyCloseJob.java`, `common/openapi/ProblemResponses.java`, the Jackson customizer of ADR-005. Tests: `support/*` (especially `DataApiTest`, `LockHolder`, `PausingCloseProbe`, `MutableClock`), `group/CreateGroupTest`, `group/ListGroupsTest`, `group/GroupAccessTest`, `group/GroupApiDocsTest`, `group/MemberChangesTest`, `group/MembershipLockTest`, `group/JoinTest`, `list/WeeklyCloseJobTest` (the `Not/AZone` case, the daylight saving case), `list/WeeklyCloseLockTest`, `list/ListETagTest`; `prompts/1g-3-report.md`.

## Goal
One endpoint exactly as ADR-007 "Group settings" specifies: `PUT /api/groups/{groupId}` with `{name, closeDayOfWeek, closeLocalTime, timeZone}` (all required, a full replacement), ADMIN only, under the group lock with the role read again; the schedule applies to the next list only. Every group response becomes `{id, name, role, closeDayOfWeek, closeLocalTime, timeZone}`. No schema change, no `@Version`, nothing on lists or items.

## Scope
1. Request record and controller method; 200 with the group. Propose the record names and whether `GroupResponse` itself gains the three fields (create, list, get, join, `PUT`).
2. Field checks before any query, in the ADR order of fields `name` (BR-16, `GroupName`), `closeLocalTime` (exactly `HH:mm`, 00:00..23:59, from a `String` field; missing, null or any other string → `must be a time in HH:mm format`), `timeZone` (exactly a member of `ZoneId.getAvailableZoneIds()`, case-sensitive; missing, null or any other string → `must be a known time zone`); one `errors` entry. `closeDayOfWeek` missing, null, unknown, a number or a numeric string → 400 without `errors`, like `role`. Verify in the Jackson source of the version in the build, with our customizer: how a `java.time.DayOfWeek` field reads `"SATURDAY"`, `"saturday"`, `"6"`, `6`, `null` and a missing field; that a number or a boolean for the `String` fields `closeLocalTime` and `timeZone` is 400 without `errors`; say which cases need a check of our own and where (as `role` in step 1c).
3. Service, one transaction, in the ADR order: `GroupLock.lockAndReadCallerRole` (404); not ADMIN → 403; load the group; all four values equal → 200 without a write; otherwise set the changed fields. The time is stored with seconds 0; responses format it as `HH:mm` in the service. Verify in the Hibernate source of the version in the build that the group loaded after the native lock query is read by a new statement, and that an unchanged entity produces no `update` at flush (dirty checking) while a changed one produces exactly one `update groups`; `version` is mapped as a plain column (say what the `update` writes for it).
4. The schedule applies to the next list: the ACTIVE list's `started_at`, `closes_at` and `revision` are untouched; no code on lists. The close job reads the schedule under the same group lock (ADR-011, `GroupScheduleRepository.lockById`); nothing changes there.
5. No new logs (a 403 is logged by the existing handler). Errors only through the existing advice. OpenAPI (NFR-08): 200 with the group schema (`closeDayOfWeek` as an enum, `closeLocalTime` with its `pattern`, an example `timeZone`), 400, 401, 403, 404 as Problem Details; the changed response schema of the other group operations.
6. Verify before you plan, with links to the source of the exact versions in `pom.xml` or the JDK:
   - Spring Framework: `PUT /api/groups/{groupId}` maps next to the existing `GET` (and what `PUT` on that path answers today, if any test pins it); a non-numeric `{groupId}` → 400.
   - JDK 21: what `ZoneId.getAvailableZoneIds()` contains for `UTC`, `Z`, `+02:00`, `GMT+02:00`, `Etc/GMT-2`, `asia/jerusalem`; the longest id (must fit `varchar(64)`); whether the set is computed per call (propose holding it once, or say why not).
   - springdoc: how the `pattern` and the enum appear in `/v3/api-docs` for the chosen records.
   - Search the existing tests for everything this step changes (exact bodies of group responses in create, list, get, join; anything about `PUT` on a group); list them with the change, or say there are none.
7. Update `backend/CLAUDE.md` briefly (the settings endpoint, the schedule only for the next list, zones from the available set), with references to ADR-007. Do not repeat it. Update the javadoc of `Group` (`version` stays unused, ADR-007 "Group settings").

If an ADR does not decide something you need, put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
API tests extend `DataApiTest`; tokens from `TestJwt`; no network; time only through `ApiTest.CLOCK`. New lists come from the real close job after moving the clock (as in `ArchivedWeekTest`). SQL only where a state cannot be reached through the API (say which and why). Assertions only on the test's own groups. For every negative case: status, full body, and the `groups` row unchanged (`xmin` and every column), and the same request without that one cause passes.

- Happy paths:
  - each field changed alone and all together → 200, exact body, every column of `groups` after it (time with seconds 0, name stripped);
  - the same values again → 200, `xmin` of the group unchanged (also with a name that differs only by surrounding spaces);
  - `GET /api/groups/{groupId}`, `GET /api/groups`, create and join return the new shape with the stored schedule; `GET /api/groups` orders by the new name;
  - a MEMBER reads the schedule (`GET`), cannot change it (403).
- Next list only (BR-10, ADR-010, ADR-011):
  - after a change, the active list's body and `revision` are unchanged, and polling with the previous ETag → 304;
  - the real close job at the old `closes_at` creates the next list with `closes_at` from the new schedule; a zone other than `Asia/Jerusalem` (for example `America/New_York`) across its next daylight saving change, the transition taken from the zone rules.
- Validation (each with the order proven by a request with two causes):
  - `name`: the three BR-16 cases; `closeLocalTime`: `"22:00:00"`, `"7:00"`, `"24:00"`, `"22:60"`, `""`, missing, null; `timeZone`: `"+02:00"`, `"Z"`, `"UTC+2"`, `"GMT+02:00"`, `"asia/jerusalem"`, `"Not/AZone"`, `""`, missing, null → 400 with the one `errors` entry; `"UTC"`, `"Etc/GMT-2"` and `"America/New_York"` → 200;
  - `closeDayOfWeek` missing, null, `"saturday"`, `"6"`, `6` → 400 without `errors`; a number for `closeLocalTime` or `timeZone` → 400 without `errors`; non-numeric `groupId` → 400; no token → 401;
  - non-member and missing group → 404; MEMBER → 403; field checks before 404, 404 before 403.
- Concurrency, deterministic (`LockHolder`, `pg_blocking_pids`, bounded waits; the close through the real job with `PausingCloseProbe`):
  - the `PUT` waits for the group lock, then completes;
  - an ADMIN demoted in a transaction that holds the group lock while the `PUT` waits → 403, nothing written (as in `MembershipLockTest`); with that transaction rolled back → 200;
  - the close holds the group (paused by the probe) while the `PUT` waits: the list the close created keeps the old schedule's `closes_at`, the group has the new schedule after the `PUT`, and the next close uses it;
  - the schedule changed and not yet committed in a transaction that holds the group lock while the close waits: after the commit the close's new list follows the new schedule (propose how to hold that transaction: the `PUT` cannot be paused through the API, so say whether the holder changes the row in SQL and why that still proves the ADR claim);
  - a non-member's `PUT` does not wait → 404.
- OpenAPI: extend `GroupApiDocsTest` with the operation and its 200, 400, 401, 403, 404, and the new fields in the group schema.

All existing tests must still pass unchanged, unless item 6 found a test whose expected result this step changes; then the plan names it and the change.

## Mutations (only for the lines ADR-007 "Group settings" lists, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect. Restore each mutated file by editing it back (never by copying a backup) and run `./mvnw clean` before the next mutation run and before the final `verify` (root `CLAUDE.md`).
- the zone checked with `ZoneId.of` instead of the available set: `"+02:00"` → 200 instead of 400;
- no zone check: `"Not/AZone"` → 200 instead of 400 (and the group's next close would fail);
- the decision taken on the role returned by the locking statement instead of the role read again: a demoted ADMIN → 200 instead of 403;
- the same values written anyway (for example a setter call without the equality check that marks the entity dirty, or an explicit `update`): `xmin` of the group changes.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement of the `PUT`, in order, for a change and for the same values, as the tests will see it.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B clean verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1g-4-report.md`: files created and changed, facts with sources, the SQL of the `PUT`, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1g-4, group settings.
