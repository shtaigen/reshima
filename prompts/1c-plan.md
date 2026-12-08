# Step 1c plan: groups and members

Last line of `prompts/1c-groups.md`, quoted as asked: "End of prompt: step 1c, groups and members."

## Context
Step 1c builds the first group-scoped API (ADR-007, "Groups and members API"): FR-04 (create a group with its first ACTIVE list, LS-01), FR-05, FR-08, FR-09, FR-10, with BR-01 (membership in SQL → 404), BR-02 (403), BR-03 (409 `LAST_ADMIN`), BR-10 (default schedule), BR-16 (name). Out of scope: invites (FR-06, FR-07), settings (FR-11), items.

Revision 2: the questions Q1–Q3 of revision 1 are decided in ADR-007 (commit bd8cd62): the seven steps (step 2 reads the caller's membership again; step 3 makes `PUT .../role` ADMIN-only for every target, the caller included), one `errors` entry in the order blank, length, NUL, and a missing, null or unknown role → 400 without `errors`. No open questions remain.

## Facts checked (with sources)
| Fact | Source |
|---|---|
| Boot 4.2.0 manages Hibernate **7.4.15.Final**, Spring Data BOM **2026.1.0** (spring-data-jpa 4.2.0), PostgreSQL JDBC **42.7.14** | `~/.m2/.../spring-boot-dependencies-4.2.0.pom` lines 71, 195, 164 |
| Hibernate `PostgreSQLDialect`: `getForUpdateString()` returns `" for no key update"`; `getWriteLockString(aliases, timeout)` → `for no key update of <aliases>`; `PESSIMISTIC_WRITE` → `getWriteLockString`; `PESSIMISTIC_READ` → `" for share"`. So `@Lock(PESSIMISTIC_WRITE)` emits **`for no key update`**, not `for update` | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/dialect/PostgreSQLDialect.java (also `dialect/lock/internal/PostgreSQLLockingSupport.java`, same tag) |
| `NativeQuery.setLockMode(LockModeType)`: "Not applicable to native SQL queries" (so no `@Lock` on a native query) | https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/query/NativeQuery.html |
| Spring Data `@Lock` on query methods; `AbstractJpaQuery.applyLockMode` calls `query.setLockMode` | https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html; spring-data-jpa `AbstractJpaQuery.java` |
| Row lock conflicts: FOR UPDATE conflicts with all four modes; FOR NO KEY UPDATE "will not block SELECT FOR KEY SHARE"; FOR KEY SHARE conflicts only with FOR UPDATE | https://www.postgresql.org/docs/18/explicit-locking.html (13.3.2, Table 13.3) |
| A foreign-key check on insert of a referencing row runs `SELECT 1 FROM ONLY <pktable> x WHERE pkatt1 = $1 FOR KEY SHARE OF x` | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/utils/adt/ri_triggers.c (`RI_FKey_check`) |
| Read Committed is the default. Each command sees a snapshot from its start. `SELECT FOR UPDATE` waits for a concurrent locker or updater, then returns the updated row (or no row if it was deleted). It "does not see effects of those commands on other rows". In a join, only "rows that contribute to returned join rows" of the named tables are locked | https://www.postgresql.org/docs/18/transaction-iso.html (13.2.1); https://www.postgresql.org/docs/18/sql-select.html (The Locking Clause) |
| Jackson 3: `WRITE_DATES_AS_TIMESTAMPS` defaults to false (moved to `DateTimeFeature`), so `Instant` is written as ISO-8601 with a `Z` | https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.0 (#4845); https://github.com/FasterXML/jackson-future-ideas/wiki/JSTEP-2 |
| springdoc: error responses from `@ControllerAdvice` are documented only with `@ResponseStatus` (ours return `ResponseEntity`), so they are not added automatically | https://springdoc.org/ §4.2 |
| No `Clock` bean exists. The JWT validators use `Clock.systemUTC()` directly (`FirebaseJwtDecoders.java:98`) and must keep doing so: a test clock must not affect token checks | repository grep |
| No OpenAPI `@ApiResponse` pattern exists yet | repository grep |

### Lock: decision and why
- **Native query with a literal `for update of g`** (ADR-007 step 1). `@Lock(PESSIMISTIC_WRITE)` would emit `for no key update`. That mode does not conflict with the FK check's `FOR KEY SHARE`, so ADR-007's "later operations (FR-07 join) … rely on the foreign key's lock on the group row" would silently not serialize. `FOR UPDATE` conflicts with `FOR KEY SHARE` and with itself.
- With a native query, Hibernate emits the SQL as written. The report will quote it from the test log (`logging.level.org.hibernate.SQL=DEBUG` in the test run).
- **Why it serializes two changes in one group:** both transactions run step 1 on the same `groups` row. `FOR UPDATE` conflicts with `FOR UPDATE`, so the second waits until the first commits or rolls back.
  - Its later statements (step 2 re-read, step 4 target, step 6 counts) start after that commit, so under Read Committed they see the committed memberships.
  - Example: of two ADMINs demoting themselves, the second counts admins after the first change and gets 409.
- Step 1 returns the joined membership row as of its own start, so it can be stale after the wait. Step 2 reads it again (ADR-007).
- A non-member's step 1 produces no join row, so it locks nothing and does not wait.

## Files
Main code (`backend/src/main/java/io/github/shtaigen/reshima/`):

| File | Purpose |
|---|---|
| `common/time/ClockConfig.java` | `@Bean Clock clock()` = `Clock.systemUTC()` (ADR-007 "Time comes from a Clock bean") |
| `common/error/ApiException.java` (+ `NotFoundException`, `ForbiddenException`, `ConflictException`, `BadRequestException`, `InvalidFieldException`) | Service errors without messages. `ConflictException` carries a `ConflictCode`. `InvalidFieldException(field, message)` → 400 with one `errors` entry. `BadRequestException` → the fixed 400 body without `errors`. The names do not clash with `jakarta.validation.ValidationException` |
| `common/error/ConflictCode.java` | Enum `LAST_ADMIN` (ADR-005); the code is the enum name |
| `common/error/ProblemTexts.java` (change) | Adds `LAST_ADMIN_DETAIL = "A group must keep at least one admin."` and `forConflict(ConflictCode)`: the 409 text is chosen by reason, and there is no 409 entry in `BY_STATUS` |
| `common/error/Problems.java` (change) | `conflict(ConflictCode)`: the 409 body plus the `code` extension member |
| `common/error/ApiExceptionHandler.java` (change) | Handlers: 400 (both kinds, not logged), 404 (not logged), 403 (INFO, fixed text, no ids), 409 (not logged) |
| `common/openapi/ProblemResponses.java` | Constants for the NFR-08 pattern (below) |
| `group/Group.java` | Entity `groups` (field table below) |
| `group/Membership.java`, `group/Role.java` | Entity `memberships`; enum `ADMIN`, `MEMBER` |
| `group/GroupRepository.java`, `group/MembershipRepository.java` | Queries listed below |
| `group/GroupService.java` | FR-04, FR-05, FR-08 to FR-10. Defaults `DEFAULT_CLOSE_DAY = SATURDAY`, `DEFAULT_CLOSE_TIME = 22:00`, `DEFAULT_TIME_ZONE = Asia/Jerusalem` live only here (BR-10). Name rule (BR-16). The seven steps of ADR-007 |
| `group/GroupController.java`, `group/MemberController.java` | Endpoints exactly as in the ADR-007 table. `CurrentUser` parameter `@Parameter(hidden = true)` |
| `group/CreateGroupRequest`, `ChangeRoleRequest`, `GroupResponse {id,name,role}`, `MemberResponse {userId,displayName,role,joinedAt}` | Records |
| `group/GroupName.java` | BR-16 as a pure function that returns the stripped name or a failure message (used by the service, unit-tested) |
| `list/WeekList.java`, `list/ListStatus.java`, `list/WeekListRepository.java` | Minimal entity for LS-01 |
| `list/WeeklyClose.java` | `static Instant nextClosesAt(Instant now, DayOfWeek day, LocalTime time, ZoneId zone)`: the first schedule moment strictly after `now`, for ADR-011 to reuse |
| `backend/CLAUDE.md` (change) | Short "Groups and access" section: membership in the SQL (BR-01); membership changes follow the seven steps of ADR-007 (lock, re-read, then role); the lock is a native `for update of g`, never `@Lock`; a 409 needs a `ConflictCode` and a text (ADR-005); the 4xx `@ApiResponse` pattern (NFR-08). It refers to the ADRs and does not repeat them |

`nextClosesAt`: `date = now.atZone(zone).toLocalDate().with(nextOrSame(day))`; `c = ZonedDateTime.of(date, time, zone)`; if `!c.toInstant().isAfter(now)`, use `date.plusWeeks(1)`. `ZonedDateTime.of` resolves DST gaps and overlaps by the `java.time` rules.

### Entity fields (all match V1; `ddl-auto: validate`)
| Entity.field | Column | Null | Source |
|---|---|---|---|
| Group.id | `groups.id` identity | no | V1 l.16 |
| Group.name | `name varchar(50)` | no | V1 l.17 |
| Group.closeDayOfWeek (`DayOfWeek`, STRING) | `close_day_of_week varchar(9)` | no | V1 l.18, ADR-003 |
| Group.closeLocalTime (`LocalTime`) | `close_local_time time` | no | V1 l.19 |
| Group.timeZone (`String`, checked with `ZoneId.of`) | `time_zone varchar(64)` | no | V1 l.20, ADR-003 |
| Group.createdAt (`Instant`, micros) | `created_at timestamptz` | no | V1 l.21, ADR-003 |
| Group.version (`long`, not `@Version` in this step: no FR-11 yet) | `version bigint` | no | V1 l.22 |
| Membership.id / groupId / userId (plain `Long`, no associations) | `memberships.*` | no | V1 l.29–31 |
| Membership.role (`Role`, STRING) | `role varchar(6)` | no | V1 l.32 |
| Membership.joinedAt | `joined_at timestamptz` | no | V1 l.33 |
| WeekList.id / groupId | `week_lists.id`, `group_id` | no | V1 l.55–56 |
| WeekList.status (`ListStatus`, STRING) | `status varchar(8)` | no | V1 l.57 |
| WeekList.startedAt / closesAt | `timestamptz` | no | V1 l.58–59 |
| WeekList.closedAt | `timestamptz` | yes | V1 l.60 |
| WeekList.revision (`long`) | `revision bigint` | no | V1 l.61 |

## SQL that touches group data, and where membership is checked
1. **Create (FR-04)**: insert `groups`, `memberships` (caller, ADMIN, `joined_at` = clock), `week_lists` (ACTIVE, `started_at` = clock, `closes_at` = `nextClosesAt`). One `@Transactional` method. No membership check: any user may create.
2. **`GET /api/groups`** (JPQL): `select new GroupResponse(g.id, g.name, m.role) from Membership m join Group g on g.id = m.groupId where m.userId = :caller order by g.name, g.id`. **Check: selects from the caller's memberships.**
3. **`GET /api/groups/{id}`**: `… from Group g join Membership m on m.groupId = g.id and m.userId = :caller where g.id = :groupId`. **Check: join on the caller's membership.** Empty → 404.
4. **`GET …/members`**: `select … from Membership m join User u on u.id = m.userId where m.groupId = :groupId and exists (select 1 from Membership c where c.groupId = :groupId and c.userId = :caller) order by m.joinedAt, m.userId`. **Check: `exists` on the caller.** Empty → 404. The projection has no email.
Membership changes (ADR-007, seven steps, one `@Transactional` method each for PUT and DELETE):
5. **Step 1 (native, lock)**: `select m.role from memberships m join groups g on g.id = m.group_id where m.group_id = :groupId and m.user_id = :caller for update of g`. **Check: the caller's membership in the query.** No row → 404. The returned role is **not** used for decisions; it is returned only so the "role from step 1" mutation is a one-line change.
6. **Step 2 (native, new statement)**: `select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller`. **Check: the caller's membership again, after the lock.** No row → 404. Its role is the caller's role for steps 3 to 7. It is native, so Hibernate cannot answer it from the persistence context.
7. Step 3, no SQL: PUT, the caller is not ADMIN → 403 (any target, self included). DELETE, target ≠ caller and the caller is not ADMIN → 403.
8. Step 4: `findByGroupIdAndUserId(groupId, targetUserId)`: the target, scoped to the group. Empty → 404.
9. Step 5, no SQL: PUT with the target's current role → 200 with the member, no write.
10. Step 6: `count(*) … where group_id = :g and role = 'ADMIN'`; for leaving, also `count(*) … where group_id = :g`. A change removes an ADMIN when target.role = ADMIN and (the new role is MEMBER, or delete). If the admin count is 1: when the caller deletes self and the member count is 1, delete the group; otherwise 409 `LAST_ADMIN`.
11. Step 7: update the role (dirty checking); `delete from memberships where id = :id`; or, when the only member leaves, `delete from groups where id = :g` (memberships, lists and invites cascade, ADR-003), as a `@Modifying(clearAutomatically = true)` query.

## Errors
- 404 and 403: `Problems.forStatus` (fixed ADR-005 bodies). 409: `{title:"Conflict", status:409, detail:"A group must keep at least one admin.", code:"LAST_ADMIN"}`.
- Logs: 403 at INFO with a fixed line (`"403: group role does not allow the operation"`), no ids or input values (ADR-005, NFR-02). 404 and 409 are not logged.
- 400: BR-16 → `errors[{field:"name", message}]` with the three ADR texts. Unknown role, non-numeric ids, unreadable JSON → 400 without `errors` (existing handlers).
- Missing or `null` role (ADR-007): `ChangeRoleRequest(@Nullable Role role)`. The controller throws `BadRequestException` when `role` is null → the fixed 400 body without `errors`, the same as an unknown role. There is no `@NotNull`, which would add `errors`.
- BR-16 implementation: `CreateGroupRequest(@Nullable String name)`. The service calls `GroupName.validate`, which returns at most one failure, the first in ADR order:
  - null → treated as `""`, then `strip()`;
  - blank → `must not be blank`;
  - more than 50 code points (`codePointCount`) → `must be at most 50 characters`;
  - contains `\0` → `must not contain NUL characters`.

  A failure throws `InvalidFieldException("name", message)`, which the advice maps to 400 with exactly one `errors` entry. The stored name is the stripped one.

## NFR-08 pattern (proposed)
Each operation gets explicit `@ApiResponse`s for its 4xx, with `content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))`. Media type and descriptions come from `ProblemResponses` constants. Sets:
- POST: 400, 401.
- GET list: 401.
- GET group and GET members: 400 (non-numeric id), 401, 404.
- PUT role: 400, 401, 403, 404, 409.
- DELETE: 400, 401, 403, 404, 409.

The success response is documented as usual. The test `GroupApiDocsTest` reads `/v3/api-docs` and asserts each operation's 4xx keys. `GET /api/me` has no 4xx documented today; that is outside this step and noted in the report.

## Test clock (ADR-016)
- `support/MutableClock extends Clock`: an `AtomicReference<Instant>`, UTC.
- `ApiTest` gets `public static final MutableClock CLOCK` and `@TestBean(name = "clock", methodName = "testClock")`, the same pattern as `JWKS`. The bean set is identical for every subclass, so the cached context is shared and not recreated.
- `@BeforeEach` in `ApiTest` resets `CLOCK` to a fixed instant (`2026-12-08T10:00:00Z`). Tokens still use real time (`TestJwt` uses `Instant.now()`, the validators use `Clock.systemUTC()`), so moving the test clock never breaks authentication.

## Tests
API tests extend `ApiTest`, one `TestJwt.valid()` (fresh `sub`) per user, user id from `GET /api/me`, DB checked with `JdbcTemplate`. Each negative test asserts: the status; the STRICT body (`code` for 409, `errors` with the exact message for 400); the DB unchanged (row snapshot before and after); then the same request with only that cause removed succeeds.

- `list/WeeklyCloseTest` (unit): Tuesday → the same week's Saturday 22:00; Saturday 21:59:59 → same day 22:00; exactly 22:00 → next Saturday; 22:00:01 → next Saturday. DST: the next spring and autumn transitions after 2026-01-01 come from `ZoneId.of("Asia/Jerusalem").getRules().nextTransition(..)`. For each transition `t`, `now` is derived from it rather than from a fixed weekday: the last Saturday 22:00 local strictly before `t.getInstant()` (found with `previous(SATURDAY)` on the local date and checked to be before `t`), plus 1 second. The test asserts:
  - `now < t.getInstant() < result`, so the transition lies between them;
  - the result is 22:00 local on a Saturday, 7 days after the previous close in local dates;
  - the offset at the result (`rules.getOffset(result)`) equals `t.getOffsetAfter()` and differs from the offset at `now`, which equals `t.getOffsetBefore()`;
  - `Duration.between(now, result)` is not 7 days − 1 s, so the result is not a fixed 7×24 h step.

  This covers the autumn change too: there the transition is on Sunday at 02:00, after a Saturday 22:00.
- `group/GroupNameTest` (unit): the BR-16 cases, plus code points against UTF-16 units, and the order with several failures: 51 code points with a NUL → only the length message; NUL only → only the NUL message (`strip()` does not remove `\0`).
- `group/CreateGroupTest`: 201; `Location: /api/groups/{id}`; body STRICT `{id,name,role:"ADMIN"}`. DB: one group with `SATURDAY`, `22:00`, `Asia/Jerusalem`, `created_at` = clock; the ADMIN membership with `joined_at` = clock; one ACTIVE list with `started_at` = clock, `closes_at` = Saturday 2026-12-12 22:00 `Asia/Jerusalem` (built with `ZonedDateTime.of`), `closed_at` null.
  - BR-16 cases: empty, spaces only, missing, `null`, 51 code points after strip, NUL → 400 with the message and no new rows. 51 code points with a NUL → one `errors` entry (length). 50 code points with spaces → 201, stored stripped. 50 emoji → 201.
- `group/ListGroupsTest`: only the caller's groups, the role per group, order `name, id` (two groups with the same name, plus names whose order is the same under any collation).
- `group/GroupAccessTest` (BR-01): for GET group, GET members, PUT role and DELETE member, a non-member's 404 body equals the body for a missing id (`Long.MAX_VALUE`), and the member's same request succeeds. A removed member gets 404 afterwards.
- `group/MemberChangesTest`:
  - 403 (BR-02, step 3): a MEMBER changes another member's role; **a MEMBER promotes themself (`PUT …/members/{self}/role {ADMIN}`) → 403**, and the row is still MEMBER; a MEMBER removes another member; a MEMBER changes the role of, or removes, a non-member user id (403, not 404). An ADMIN's same request succeeds (the ADMIN promoting that MEMBER → 200, the row is ADMIN), or reaches 404 for the non-member.
  - 400 role: missing, `null`, `"OWNER"` → the fixed 400 body without `errors`, row unchanged; `"ADMIN"` → 200.
  - 404 target: an ADMIN targets an existing user who is not a member.
  - 409 `LAST_ADMIN`: the only ADMIN demotes self; the only ADMIN leaves while others remain. After promoting another member, both succeed.
  - The only member leaves → 204. The group, memberships and lists are gone (SQL counts = 0), and GET → 404.
  - An ADMIN demotes another ADMIN; PUT with the same role → 200 and an unchanged row; a MEMBER leaves → 204.
  - Members response: the keys are exactly `userId, displayName, role, joinedAt` (STRICT), with no email anywhere in the body.
- `group/MembershipLockTest`: deterministic, with no sleeps as the signal, and it can fail but never hang:
  - The holder takes a JDBC connection from the `DataSource` with `autoCommit=false` and gets its pid from `pg_backend_pid()`.
  - The holder runs `set local lock_timeout = '15s'` first, so its own statements never wait without bound.
  - In `finally`, the holder connection is rolled back (if not already committed) and closed, and the executor is shut down with `shutdownNow()`. Rolling back also releases a request that is still blocked.
  - Every wait is bounded: polling `pg_stat_activity` stops after 10 s with a failure; the request's result is read with `future.get(10, SECONDS)`, and a timeout fails the test.
  - Variant A holds `select id from groups where id = ? for update`. Variant B holds an uncommitted `insert into memberships (…)`, the FK check's `FOR KEY SHARE`, which is the FR-07 case.
  - The test starts `PUT …/role` through MockMvc on an executor thread.
  - It polls `select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))` every 20 ms, for at most 10 s, until the count is 1. Then it asserts that the request's future is not done.
  - It rolls the holder back. The future completes within 10 s with 200, and the DB shows the change.
  - Variant B proves `FOR UPDATE` and not `FOR NO KEY UPDATE`.
  - **Stale role, demoted (ADR-007 step 2).** Group: ADMINs A and B, MEMBER C. The holder plays A in an open JDBC transaction: `select … from groups where id = ? for update`, then `update memberships set role = 'MEMBER' where group_id = ? and user_id = B`.
    - B sends `PUT …/members/C/role {ADMIN}`. The test waits until B's session is blocked by the holder's pid, as above.
    - The holder commits. B gets 403 with the fixed body. DB: C is MEMBER, B is MEMBER.
    - Removing the cause: the same scenario with the holder rolling back → B gets 200, and C is ADMIN.
  - **Stale role, removed:** the same, but the holder deletes B's membership → B gets 404 with the fixed body, and C is unchanged.
  - **A non-member does not lock:** the holder holds `for update` on the group. A non-member's `PUT …/role` completes with 404 within 10 s while the lock is still held, and `pg_blocking_pids` never names the holder for it. This kills mutation 1: `GroupAccessTest` cannot, because step 2 still returns 404.
- `group/GroupApiDocsTest`: the NFR-08 assertions above.

## Mutations (scratch run, one at a time; restore, refresh `LastWriteTime`, verify by hash, final `clean verify`)
| # | Mutation | Test that must fail, and the effect |
|---|---|---|
| 1 | Remove the caller condition from the step 1 query | `MembershipLockTest` non-member: the request blocks on the holder's lock (it no longer returns 404 while the lock is held). `GroupAccessTest` still sees 404 through step 2, so the report will say it does not kill this mutation |
| 2 | Remove the caller condition from the GET group query | `GroupAccessTest`: 200 instead of 404 |
| 3 | Remove the `exists` from GET members | `GroupAccessTest`: 200 with the list instead of 404 |
| 4 | Remove the caller condition from GET /api/groups | `ListGroupsTest`: other users' groups appear |
| 5 | Remove the step 3 ADMIN check | `MemberChangesTest` 403 cases: 200 or 204, and the DB changed |
| 6 | Use the role from step 1 instead of step 2 | `MembershipLockTest` stale role, demoted: 200 instead of 403, and C is ADMIN in the DB |
| 7 | Step 3 for PUT only when target ≠ caller | `MemberChangesTest` self-promotion: 200 instead of 403, and the row is ADMIN |
| 8 | Remove step 6 (last-ADMIN check) | `LAST_ADMIN` tests: 200 or 204 instead of 409, and the DB has zero ADMINs in the group |
| 9 | Remove `for update of g` from step 1 | `MembershipLockTest` A and B: no blocked session; the request completes while the lock is held |
| 10 | Extra: `for update` → `for no key update` | `MembershipLockTest` B fails; A passes |

Each result goes into the report. No mutation stays in the files.

## Open questions
None. The revision-1 questions are decided in ADR-007 (commit bd8cd62).

## After approval
- Make the changes; run `.\mvnw.cmd -B verify` in `backend/`; fix failures. Run the mutations, then `clean verify`.
- Write `prompts/1c-report.md`: files, facts with sources, the emitted lock SQL from the test log, test results, mutation results, and differences from the prompt.
- Do not commit or push.
