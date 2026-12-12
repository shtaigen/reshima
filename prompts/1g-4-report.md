# Step 1g-4 report: group settings (ADR-007 "Group settings")

The plan is the approved plan of this session; the review answers are in commit 0adbbaf.
- **Q1:** a padded enum name such as `" SATURDAY "` is accepted (ADR-005, ADR-007).
- **`Allow` header:** pin the header the test actually sees.

**Result:** `.\mvnw.cmd -B clean verify` in `backend/` passes with **695 tests, 0 failures, 0 errors**. That is the 594 tests of before plus 101 new ones.
- Five existing tests changed only their expected group body (F-T).
- Nothing was committed or pushed.

## Files

### Main code (`backend/src/main/java/io/github/shtaigen/reshima/group/`)

| File | Change |
|---|---|
| `UpdateGroupRequest.java` (new) | `record (String name, DayOfWeek closeDayOfWeek, String closeLocalTime, String timeZone)`, all `@Nullable`. `@Schema` adds the pattern and an example for the time, and an example for the zone. |
| `ScheduleInput.java` (new) | The time check: whole-string `matches()` of `^([01][0-9]\|2[0-3]):[0-5][0-9]$`, then `LocalTime.of(h, m)`.<br>The zone check: `AVAILABLE_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds())`, held once.<br>`format` gives `HH:mm`.<br>The two fixed messages. |
| `GroupRow.java` (new) | A package-private record, the result of both JPQL queries. `toResponse()` is the only mapping to `GroupResponse`. |
| `GroupResponse.java` | Now `{id, name, role, closeDayOfWeek, closeLocalTime, timeZone}`. |
| `GroupRepository.java` | `findAllOfCaller` and `findForCaller` use `select new GroupRow(...)`. The joins and the order are unchanged. |
| `Group.java` | Getters for the schedule; `hasSettings` (all four equal); `changeSettings` (sets the differing fields). The javadoc says `version` stays unused (ADR-007). |
| `GroupService.java` | `updateSettings`: field checks, `GroupLock`, 403, `findById`, the same values → no setter call, otherwise `changeSettings`. `create`, `listOfCaller` and `get` map through `GroupRow`. |
| `GroupController.java` | `PUT /api/groups/{groupId}` with `@ResponseStatus(OK)` and `@ApiResponse` 400, 401, 403 and 404. A null day → `BadRequestException`. |
| `InviteService.java` | `join` returns `findForCaller(..).toResponse()`. |

### Docs
- `backend/CLAUDE.md`: a new section "Group settings", three bullets.

### Tests (`backend/src/test/java/io/github/shtaigen/reshima/group/`)

| File | Tests |
|---|---|
| `GroupApiTest.java` | New helpers: settings bodies, `groupJson`, `groupRow` (`xmin` and every column), `DEFAULT_SCHEDULE_JSON`, the real `WeeklyCloseJob` with `runCloseAt`, and list helpers. |
| `ScheduleInputTest.java` (new) | 35 unit tests: accepted and rejected times (including `"22:00\n"` and Arabic-Indic digits), the format, zones, every id within 64, the texts. |
| `GroupSettingsTest.java` (new) | 15 tests:<br>- each field alone and all four: the exact body and every column, `version` 0, `created_at` unchanged;<br>- the same values three ways, with `xmin` unchanged;<br>- a change of case only;<br>- `GET`, list order by the new name, create, join;<br>- a MEMBER reads (200) and gets 403;<br>- a second ADMIN. |
| `GroupSettingsNextListTest.java` (new) | 2 tests:<br>- the active list's body, row (`xmin`, `revision`, `closes_at`) and ETag are unchanged, and the old ETag gets 304;<br>- the real close at the old `closes_at` uses the new schedule (Sunday 09:15 New York), then crosses New York's next daylight saving change (taken from the zone rules) through a missed close, with no SQL. |
| `GroupSettingsValidationTest.java` (new) | 30 tests: every case of the prompt (one `errors` entry, or none), the order of fields with two causes, a null day before the field checks, `" SATURDAY "` → 200, a non-numeric id, 401. Each checks `groupRow` unchanged and the fixed request → 200. |
| `GroupSettingsAccessTest.java` (new) | 6 tests: 404 for a non-member and for a missing group, the same body; 403; the field checks before 404 and before 403; 404 before 403; a removed member gets 404. |
| `GroupSettingsLockTest.java` (new) | 7 tests:<br>- waits for the lock;<br>- demoted while waiting → 403 with `xmin` unchanged, and → 200 after rollback;<br>- the close first (`CLOSE_PROBE`): the created list keeps the old schedule and the next close uses the new one;<br>- the settings first (holder): the commit gives the new schedule, the rollback the old one;<br>- a non-member does not wait. |
| `GroupSettingsHttpTest.java` (new) | 5 tests: the SQL logs of a change (4 statements), of the same values (3) and of a field error (none); `application/json`; `DELETE` and `POST` → 405 with `Allow`. |
| `GroupApiDocsTest.java` | The `PUT` operation's 200, 400, 401, 403 and 404. A new test of the schemas: the day enum in order with no `$ref`, the pattern, the examples, the property set, and `$ref` to `GroupResponse` from `PUT`, `GET` one, `GET` list and join. |
| `CreateGroupTest`, `ListGroupsTest`, `GroupAccessTest`, `JoinTest`, `InviteLockTest` | Only the expected body: the three schedule fields added (F-T of the plan). |

## Facts with sources
The plan's section 2 has the full list with line numbers and URLs: Jackson 3.1.8 (F-J), JDK 21 (F-Z), Spring Framework 7.1.0 (F-S), springdoc 3.2.1 with swagger-core 3.0.0 (F-D), and Hibernate 7.4.15 with Spring Data JPA 4.2.0 (F-H).

The test run confirmed these:
- **Jackson (F-J):** `"saturday"`, `"6"`, `6`, null and missing → 400 without `errors`, and `" SATURDAY "` → `SATURDAY`.
- **Hibernate (F-H 4, 5):** `select new` with the package-private `GroupRow` works. A `time` read back equals `LocalTime.of(h, m)`: the same values give no `update`.
- **springdoc (F-D):** the enum order, the pattern and the examples on record components appear as read in the source.

**Observed `Allow` (the review asked for it):** `DELETE` and `POST` on `/api/groups/{groupId}` answer 405.
- The response has one `Allow` line: `PUT, GET`.
- There is no `HEAD` and no `OPTIONS`.
- The test pins one line and the set `{GET, PUT}`, not the order. Spring collects the methods in a set.

## SQL of the `PUT` (Hibernate log)
The `CurrentUser` lookup runs first, in its own transaction.

A change:
1. `select m.role from memberships m join groups g on g.id = m.group_id where m.group_id = ? and m.user_id = ? for update of g`
2. `select m.role from memberships m where m.group_id = ? and m.user_id = ?`
3. `select g1_0.id,g1_0.close_day_of_week,g1_0.close_local_time,g1_0.created_at,g1_0.name,g1_0.time_zone,g1_0.version from groups g1_0 where g1_0.id=?`
4. `update groups set close_day_of_week=?,close_local_time=?,name=?,time_zone=?,version=? where id=?`

The same values run statements 1-3 only. A field error runs none of them.

## Mutation results (ADR-016)
Each mutation was restored by editing it back, and `.\mvnw.cmd clean` ran before the next run and before the final `verify`.

| # | Mutation | Result |
|---|---|---|
| M1 | Zone checked with `ZoneId.of` | **Killed.** `+02:00`, `Z`, `UTC+2` and `GMT+02:00` gave 200 instead of 400 (`adr007_zone_invalid_400` [1]-[4], `adr007_order_timeBeforeZone`, and 4 unit cases). |
| M2 | No zone check | **Killed.** `Not/AZone` and every other bad zone gave 200. A missing or null zone gave 500, because null went into `time_zone not null`. A temporary test, deleted afterwards, then ran the real close for a group whose zone was stored as `Not/AZone`. The close failed with `ZoneRulesException`, `Weekly close failed for group …` was logged at ERROR, and the list stayed ACTIVE. |
| M3 | The role from the locking statement instead of the role read again | **Killed.** `adr007_callerDemotedWhileWaiting_403_nothingWritten` got 200 instead of 403. |
| M4a | No equality check: `changeSettings` always sets all four fields, even as new `String` and `LocalTime` instances | **Survived, as planned.** All 20 tests of `GroupSettingsTest` and `GroupSettingsHttpTest` passed, so Hibernate's `equals` dirty check wrote nothing. This is the live proof of F-H 2. |
| M4b | The same values written anyway: a temporary native `update groups … where id = ?` on every `PUT` | **Killed.** The three same-values tests failed only on `xmin` (for example 784 → 785, every column equal), and both SQL-log tests failed. |

No mutation is left in the files: a search for `MUTATION`, `writeSettingsAnyway` and `Scratch` under `src` finds nothing.

## Differences from the prompt and the plan
- **About 95 new tests became 101:** more unit cases (blanks, `"22:00 "`, `T22:00`) and a field-error SQL-log test.
- **Validation tests with two causes** check three things: the first error alone, then the second cause alone gives its own error, then the valid body gives 200. "The same request without that one cause passes" cannot hold literally while the other cause remains.
- **M4** was split into M4a (an expected survivor, reported) and M4b (the kill), as the plan said. Removing the equality check alone can never change `xmin` under Hibernate's dirty checking.
- **Tests not on the prompt's list:**
  - `GroupSettingsTest.adr007_secondAdmin_200_roleAdmin`: a second ADMIN, not the creator, may change the settings.
  - `br16_changeOfCaseOnly_isAChange`: a case-only rename is a write.
