# Step 1c report: groups and members

Date: 2026-12-08. Plan revision 1 had three open questions; they were decided in ADR-007 (commit bd8cd62). Revision 2 was approved after two more fixes (the DST `now` derived from the transition; the lock test bounded and cleaned up in `finally`). Nothing committed or pushed. I did not write `prompts/1c-plan.md`.

## Result
- `.\mvnw.cmd -B clean verify` in `backend/`: **BUILD SUCCESS, 155 tests, 0 failures, 0 errors** (109 from step 1b + 46 new).
- Mutations (ADR-016): **10 of 10 killed**, each by the test that checks its effect (details below). No mutation is left in the files: every restore was checked by SHA-256 against the backup, and the final run was `clean verify`.
- The test log has 5 Spring contexts, the same set as in step 1b: `ApplicationContextTest`, the one shared `ApiTest` context, and 3 for `JwksAvailabilityTest` (`@DirtiesContext`). The test clock did not split the context cache.

## Files changed
| File | Change |
|---|---|
| `backend/CLAUDE.md` | New section "Groups and access": membership in the SQL, the seven steps, the native `for update of g` (never `@Lock`), 409 = `ConflictCode` + text, `Clock` bean, the OpenAPI 4xx pattern |
| `common/error/ProblemTexts.java` | `LAST_ADMIN` text; `forConflict(ConflictCode)` (409 text by reason, none by status) |
| `common/error/Problems.java` | `conflict(ConflictCode)`: 409 body + extension member `code` |
| `common/error/ApiExceptionHandler.java` | `@ExceptionHandler(ApiException.class)`: 400 (with one `errors` entry, or without), 403 (INFO, fixed line), 404, 409 (neither logged) |
| `test/.../support/ApiTest.java` | `CLOCK` (`MutableClock`) as `@TestBean(name = "clock")`, reset to `DEFAULT_NOW` = 2026-12-08T10:00:00Z before each test |
| `test/.../ApplicationContextTest.java` | Javadoc: validate now also covers `Group`, `Membership`, `WeekList` |

## Files created
Main code (`io.github.shtaigen.reshima`):

| File | Purpose |
|---|---|
| `common/time/ClockConfig.java` | `Clock` bean (`systemUTC`). Token checks keep their own `Clock.systemUTC()` |
| `common/error/ApiException.java` + `NotFoundException`, `ForbiddenException`, `ConflictException`, `BadRequestException`, `InvalidFieldException` | Sealed service errors without message or stack trace. No name clash with `jakarta.validation.ValidationException` |
| `common/error/ConflictCode.java` | `LAST_ADMIN` |
| `common/openapi/ProblemResponses.java` | Media type and descriptions for the `@ApiResponse` 4xx pattern (NFR-08) |
| `group/Group.java`, `Membership.java`, `Role.java` | Entities for `groups` and `memberships` (ids, no associations) |
| `group/GroupRepository.java`, `MembershipRepository.java` | Queries below |
| `group/GroupService.java` | FR-04, FR-05, FR-08 to FR-10; BR-10 defaults (the only place they are defined); the seven steps |
| `group/GroupName.java` | BR-16: `normalize` (null → "", `strip()`), `violation` (first of blank, length in code points, NUL) |
| `group/GroupController.java`, `MemberController.java` | The six endpoints of the ADR-007 table |
| `group/CreateGroupRequest`, `ChangeRoleRequest`, `GroupResponse`, `MemberResponse` | Records |
| `list/WeekList.java`, `ListStatus.java`, `WeekListRepository.java` | Minimal entity for LS-01 |
| `list/WeeklyClose.java` | `nextClosesAt(now, day, time, zone)`: the first schedule moment strictly after now (for ADR-011 to reuse) |

Tests (`io.github.shtaigen.reshima`):

| File (tests) | Covers |
|---|---|
| `support/MutableClock.java` | Settable UTC clock |
| `list/WeeklyCloseTest` (5) | Before, exactly at, after 22:00; spring and autumn DST transitions from the zone rules |
| `group/GroupNameTest` (4) | BR-16 rules, code points against UTF-16 units, one failure in order |
| `group/GroupApiTest` | Shared helpers: users via `/api/me`, groups, direct membership inserts, DB snapshots |
| `group/CreateGroupTest` (11) | FR-04/LS-01 end to end; creation exactly at the close; every BR-16 case |
| `group/ListGroupsTest` (2) | FR-05 scoping, roles, order `name, id` |
| `group/GroupAccessTest` (5) | BR-01 for the four group-scoped endpoints; a removed member gets 404 |
| `group/MemberChangesTest` (12) | 403, 404 target, 400 role, non-numeric ids, 409, the only member leaving, successful changes, members fields |
| `group/MembershipLockTest` (6) | Lock (FOR UPDATE holder, FK FOR KEY SHARE holder), stale role (demoted, demotion rolled back, removed), a non-member does not lock |
| `group/GroupApiDocsTest` (1) | NFR-08: every operation's 4xx with `application/problem+json` |

## Facts, with sources (checked at the plan)
| Fact | Source |
|---|---|
| Boot 4.2.0 manages Hibernate 7.4.15.Final, Spring Data 2026.1.0, PostgreSQL JDBC 42.7.14 | `spring-boot-dependencies-4.2.0.pom` lines 71, 195, 164 |
| Hibernate `PostgreSQLDialect`: `PESSIMISTIC_WRITE` → `getWriteLockString` → `" for no key update"` (with `of <aliases>`); `PESSIMISTIC_READ` → `" for share"` | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/dialect/PostgreSQLDialect.java |
| `NativeQuery.setLockMode(LockModeType)`: "Not applicable to native SQL queries" | https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/query/NativeQuery.html |
| Row lock conflicts (Table 13.3): FOR UPDATE conflicts with all modes; FOR NO KEY UPDATE does not block FOR KEY SHARE | https://www.postgresql.org/docs/18/explicit-locking.html |
| FK check: `SELECT 1 FROM ONLY <pktable> x WHERE pkatt1 = $1 FOR KEY SHARE OF x` | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/utils/adt/ri_triggers.c (`RI_FKey_check`) |
| Read Committed: a snapshot per command; `SELECT FOR UPDATE` waits and returns the updated locked row; it "does not see effects of those commands on other rows" | https://www.postgresql.org/docs/18/transaction-iso.html |
| Jackson 3: `WRITE_DATES_AS_TIMESTAMPS` defaults to false → `Instant` as ISO-8601 with `Z` | https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.0 (#4845); confirmed by the STRICT `joinedAt` assertions (`"2026-12-08T10:01:00Z"`) |
| springdoc documents `@ControllerAdvice` responses only with `@ResponseStatus` | https://springdoc.org/ §4.2 |

## Emitted lock SQL (test log, `-Dlogging.level.org.hibernate.SQL=DEBUG`, `MembershipLockTest#adr007_forUpdateHeldOnTheGroup_changeWaits_thenCompletes`)
```
14:33:25.796 [pool-3-thread-1] select m.role from memberships m join groups g on g.id = m.group_id
                               where m.group_id = ? and m.user_id = ?
                               for update of g
14:33:25.879 [pool-3-thread-1] select m.role from memberships m where m.group_id = ? and m.user_id = ?
14:33:25.886 [pool-3-thread-1] select m1_0.id,m1_0.group_id,m1_0.joined_at,m1_0.role,m1_0.user_id from memberships m1_0 where m1_0.group_id=? and m1_0.user_id=?
14:33:25.913 [pool-3-thread-1] update memberships set role=? where id=?
14:33:25.918 [pool-3-thread-1] select u1_0.id,u1_0.display_name,m1_0.role,m1_0.joined_at from memberships m1_0 join users u1_0 on u1_0.id=m1_0.user_id where m1_0.group_id=? and m1_0.user_id=?
```
- Step 1 is the native text, unchanged: `for update of g`, not `for no key update`.
- Step 2 started 83 ms after step 1, after the holder's rollback released the lock.
- Then step 4 (target), step 7 (update), and the response query, which Hibernate's auto-flush runs after the update.

Why it serializes two changes in one group:
- Both changes run step 1 on the same `groups` row. FOR UPDATE conflicts with FOR UPDATE, and with the FK's FOR KEY SHARE (the future FR-07 insert), so the second waits.
- Its later statements start after the first commits, so under Read Committed they see the committed memberships. Step 2 re-reads the caller, because step 1's joined membership row is as of its own start.
- `MembershipLockTest` shows both sides: the demoted caller gets 403, the removed caller gets 404, and with the demotion rolled back the caller gets 200.

## SQL that touches group data (caller membership in the SQL)
- `GET /api/groups`: from the caller's memberships, joined with `groups`, `order by g.name, g.id`.
- `GET /api/groups/{id}`: `groups` joined with the caller's membership.
- `GET .../members`: `exists` on the caller's membership; an empty result → 404.
- Changes: step 1 (lock through the caller's membership); step 2 (the caller's membership again).
- Steps 4, 6 and 7 run only after steps 1 and 2.
- Deleting the group (the only member leaves) is a native `delete from groups where id = ?`; memberships and lists cascade.
- Create: three inserts, no check (any user).

## Tests
All 46 new tests pass. Every negative test asserts:
- the status and the STRICT Problem Details body (`code` for 409, exactly one `errors` entry for BR-16);
- an unchanged database (group, memberships and lists rows compared before and after);
- that the request with only that cause removed succeeds.

Tests added beyond the plan's list:
- `CreateGroupTest.br10_createdExactlyAtTheClose…`: the clock at the close plus 123 456 789 ns. `created_at` and `started_at` are truncated to microseconds, and `closes_at` is the next week.
- `MemberChangesTest.adr005_nonNumericIds_400WithoutErrors`.
- The 400 role cases include `"admin"` (lower case): an unknown value, so 400.

## Mutations (ADR-016)
Method: `scratchpad/mutate.ps1`.
- Each mutation is a literal replacement that must match exactly once.
- Only the named tests run (`.\mvnw.cmd -B test -Dtest=…`, which recompiles).
- The original bytes are restored, `LastWriteTime` is set (the step 1b pitfall), and the SHA-256 is compared with the backup.

| # | Mutation | Test that failed | Effect |
|---|---|---|---|
| M1 | Step 1 without the caller condition (`or true`, `limit 1`) | `MembershipLockTest.br01_nonMember_doesNotWaitForTheGroupLock_404` | The non-member's request waited on the holder's lock ("did not complete within 10 s"). `GroupAccessTest` passed 5/5 (step 2 still gives 404), as the plan predicted |
| M2 | GET group without the caller condition | `GroupAccessTest.br01_getGroup…` | 200 instead of 404 (also `removedMember…`: 500 from a two-row result) |
| M3 | GET members without the `exists` | `GroupAccessTest.br01_getMembers…`, `br01_removedMember…` | 200 with the member list instead of 404 |
| M4 | GET /api/groups without the caller condition | `ListGroupsTest.fr05_onlyTheCallersGroups…` | 7 groups instead of 5 (Bob's groups included) |
| M5 | Step 3 ADMIN check removed (PUT and DELETE) | 4 `MemberChangesTest.br02_*` tests | 200/204 instead of 403; for a non-member target, 404 instead of 403 |
| M6 | Role from step 1 instead of step 2 | `MembershipLockTest.adr007_callerDemotedWhileWaiting_403`, `adr007_callerRemovedWhileWaiting_404` | 200 instead of 403 and 404: the stale ADMIN role from the locking statement let B promote C |
| M7 | Step 3 for PUT only when target ≠ caller | `MemberChangesTest.br02_memberPromotesThemself…` | 200 instead of 403 (the MEMBER became ADMIN) |
| M8 | Step 6 removed (PUT and DELETE) | `MemberChangesTest.br03_onlyAdminDemotesThemself…`, `br03_onlyAdminLeaves…`, `br03_onlyMemberLeaves…` | DB first: the admin's row was `MEMBER` / gone, so the change was applied and zero ADMINs remained. The only-member case left the group row (expected 0, was 1), because the group deletion is inside step 6 |
| M9 | `for update of g` removed | 5 `MembershipLockTest` tests | "No session was blocked by the holder within 10 s" |
| M10 | `for update` → `for no key update` | `MembershipLockTest.adr007_foreignKeyShareHeldByAnInsert…` | Not blocked by the FK's FOR KEY SHARE; the FOR UPDATE holder test still passed |

## Differences from the plan or prompt, and notes
1. **`@ResponseStatus(HttpStatus.OK)`** on the three GET and the PUT operations. With explicit `@ApiResponse`s and no `@ResponseStatus`, springdoc did not add the 200 response (`GroupApiDocsTest` caught it). POST (`CREATED`) and DELETE (`NO_CONTENT`) already had one. Recorded in `backend/CLAUDE.md`.
2. **The two 409 tests check the database before the status**, so M8 shows its effect (change applied, zero ADMINs) rather than only a wrong status.
3. **Mutation script, first two attempts:**
   - The first stopped after M1 without results: PowerShell 5.1 with `ErrorActionPreference=Stop` treats Maven's stderr as an error. Maven now runs through `cmd /c` with its output in a file.
   - In the second run, M1 used `A#m+B`, which Surefire reads as one pattern, so `GroupAccessTest` did not run. M1 was re-run with `A#m,B`.
   - Every restore matched its hash.
4. **`Location`** is the relative `/api/groups/{id}`, literally as in ADR-007.
5. **The entity name `Group` in JPQL** works in Hibernate 7.4 (`from Group g`); no rename was needed.
6. **A role in a different case** (`"admin"`) is 400 like any unknown role (Jackson enum names are case-sensitive). ADR-007 says "unknown role"; I read that as including this case.
7. **The members query joins the `User` entity** of `user/` in JPQL. No Java dependency on the `user` package, only on the entity name.
8. **`GET /api/me`** still documents no 4xx (NFR-08). It is outside this step; the same pattern can be applied when that endpoint is next touched.
9. Warnings unchanged from 1b: Mockito self-attaching; springdoc says the docs endpoints are on by default (step 3a). The ERROR/WARN lines in the test log come from tests that trigger 500/503 on purpose.
10. A stray placeholder file (`group/GroupDtos.java`) was created by mistake during implementation and deleted at once. It is not in the tree.

## Open points for you
- Note 1 (`@ResponseStatus` for documentation) and note 6 (case-sensitive role) are my readings; please confirm or change them in an ADR.
