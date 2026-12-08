# Step 1e-1: active list view and item add

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-003 (the `items` and `week_lists` columns and checks), ADR-004 (`WeekList` as the aggregate root, the step 1e-1 bullet), ADR-005 (errors; the "Items" and "Strings for numbers" bullets, the `duplicate` member), ADR-007 (all of it; the "Lists and items API" part is the specification of this step), ADR-008 (`revision`), ADR-009 (the normalization function), ADR-011 (why an ACTIVE list past `closes_at` is still writable), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 1 (roles), section 2 (list and item lifecycle), section 3 "Common errors", FR-12, FR-13, BR-01, BR-04, BR-05, BR-06, BR-08, BR-12, BR-13, NFR-04, NFR-05, NFR-08, section 5 (`week_lists`, `items`, categories).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`week_lists`, `items`).
- Code of 1c and 1d: `list/WeekList.java`, `WeekListRepository.java`, `ListStatus.java`, `group/GroupService.java`, `GroupLock.java`, `MembershipRepository.java`, `InviteService.java`, `common/json/StrictJsonTypesConfig.java`, `common/error/*` (`ApiExceptionHandler`, `Problems`, `ProblemTexts`, `ConflictCode`, `ConflictException`, `InvalidFieldException`), `common/openapi/ProblemResponses.java`, `user/CurrentUser.java`; tests `support/ApiTest.java`, `support/TestJwt.java`, `support/MutableClock.java`, `group/GroupApiTest.java`, `group/GroupLockTestSupport.java`, `group/InviteLockTest.java`, `group/GroupApiDocsTest.java`; `prompts/1d-report.md`.

## Goal
`GET /api/groups/{groupId}/lists/active` and `POST /api/groups/{groupId}/lists/{listId}/items` exactly as ADR-007 "Lists and items API" specifies. No quantity delta, no bought, no edit, no delete (steps 1e-2, 1e-3), no ETag (step 1f), no weekly close job (step 1g).

## Scope
1. `Item` entity and enums `ItemStatus`, `Unit`, `Category` in `list/`, matching V1 (`ddl-auto: validate`). `Category` constants in the order of requirements section 5 (that order is the NFR-05 order). For each field: column, nullability, source (V1 line or ADR).
2. `WeekList` becomes the aggregate root (ADR-004): a lazy one-to-many of its items and `addItem(...)`, which checks BR-12 (409 `LIST_ARCHIVED`) and BR-06 (409 `DUPLICATE`), creates the NEEDED item and raises `revision`. These rules must be plain unit tests of `WeekList`. `GroupService.create` keeps working unchanged in behaviour.
3. The `list/` package checks membership in its own queries (ADR-004, ADR-007). It must not depend on package-private classes of `group/`.
4. Name normalization (BR-13, ADR-009): one function, the four steps in the ADR order. Validation of `name`, `quantity`, `note` with the texts and order of ADR-007, before any database query; one `errors` entry. Defaults `quantity` 1, `unit` `PCS`, `category` `OTHER`, constants in the service.
5. `StrictJsonTypesConfig`: coercion from string, empty string and boolean into `LogicalType.Integer` and `LogicalType.Float` fails (ADR-005 "Strings for numbers"). Verify before you plan, in the Jackson source of the version in `pom.xml`, with links:
   - what Jackson does today with `{"quantity":"1.5"}`, `{"quantity":""}`, `{"quantity":true}`, `{"quantity":null}` for a `BigDecimal` field (`CoercionConfigs` defaults, `NumberDeserializers.BigDecimalDeserializer`), and what it does after the change;
   - that a JSON float is read into `BigDecimal` exactly (no `double` on the way), and what `StreamReadConstraints` limits for very long numbers and large exponents;
   - how a `numeric(6,2)` value comes back from Hibernate (scale) and how Jackson writes it (`1.00`, `100.00`, never `1E+2`).
   Existing tests of 1c and 1d must still pass.
6. 409 `DUPLICATE` carries the existing item in the extension member `duplicate`, serialized exactly like an `item` of the list response; 409 `LIST_ARCHIVED` has no extra members. Texts in `ProblemTexts`, codes in `ConflictCode`. Propose how `ConflictException` / `Problems.conflict` carry the payload without exposing entities.
7. Add in one transaction, as ADR-007 steps 1 and 2: the literal native `select l.* ... for update of l` mapped to `WeekList`, then `addItem`. Verify before you plan, and quote the source with a link (PostgreSQL documentation and, where it is not explicit, `nodeLockRows.c` / EvalPlanQual):
   - under Read Committed, after waiting, `for update of l` returns the latest committed version of the locked `week_lists` row, so a status changed to ARCHIVED by the transaction it waited for is seen;
   - a locked row deleted by that transaction (group deleted, cascade) gives no row;
   - the items are read by a statement that starts after the lock is granted, so committed items of the transaction it waited for are seen. Show the SQL Hibernate emits for loading the items and prove no item was loaded into the persistence context before the lock.
   Also state why the persistence context cannot hand back a stale `WeekList` here.
8. View as ADR-007: the ACTIVE list joined with the caller's membership, then the items in a second statement; order by a Java comparator (category order, NEEDED before BOUGHT, `created_at`, `id`).
9. `added_by_name` from `CurrentUser.displayName()`. Time from the `Clock` bean, truncated to microseconds (ADR-003). Item names and notes are never logged. 409 is not logged.
10. NFR-08: both operations list their 4xx (GET: 400, 401, 404; POST: 400, 401, 404, 409); extend `GroupApiDocsTest` or add a list docs test.
11. Update `backend/CLAUDE.md` briefly (list lock, aggregate root, normalization in one function, strict numbers), with references to the ADRs. Do not repeat them.

If an ADR does not decide something you need (a status, a text, an order, a field, a lock, a default), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
The test helpers in `group/` are package-private. Move what list tests need (users, groups, memberships, `state(..)`, Problem Details constants, the lock holder and `pg_blocking_pids` wait) into public classes in `support/` and keep the group tests on them; propose the split in the plan. All 207 existing tests must still pass unchanged in behaviour.

All API tests extend `ApiTest` and use tokens signed with `TestJwt` (a different `sub` per user); no network. Time only through `ApiTest.CLOCK`. Check database state with SQL (`JdbcTemplate`), not only responses; extend `state(..)` with the group's items. An ARCHIVED list is created directly in SQL (no close job yet), respecting the V1 checks.

Every negative test proves its own reason: status, the full Problem Details body, the database unchanged (items and `revision`), and the same request with only that one cause removed succeeds.

- Normalization (unit): full-width `ＭＩＬＫ`, `"  Milk \t\n Bread  "`, U+00A0 between words, `חָלָב` = `חלב`, U+FB2A, maqaf kept, `МОЛОКО` → `молоко`, `İ` with `Locale.ROOT`, a name of marks only → empty.
- `WeekList.addItem` (unit): ARCHIVED → `LIST_ARCHIVED` before the duplicate check; NEEDED duplicate → `DUPLICATE` with the first by `created_at, id`; BOUGHT same name → added; `ADD_SEPARATE` with and without a duplicate → added; `revision` raised only when added.
- Comparator (unit): every category, both statuses, equal `created_at` ordered by `id`.
- GET: fields exactly; empty list; order across categories and statuses (items inserted directly); a BOUGHT item shows `boughtById`, `boughtByName`, `boughtAt`; a deleted author → `addedById` null, `addedByName` kept; ARCHIVED lists of the group are never returned; non-member and missing group → the same 404 body; a member gets 200.
- POST success: 201, `Location`, body fields exactly; database row: every column (`name` stripped, `name_normalized`, `quantity`, defaults, `note` null for `"   "`, `status` NEEDED, `added_by`, `added_by_name`, `created_at` = `updated_at` = `CLOCK`, `version` 0, bought columns null); `revision` + 1.
- Validation, each message and boundary: name blank, null, missing, 100 and 101 code points (also with surrogate pairs), NUL; quantity 0, -1, 0.01, 9999, 9999.01, 1.001, `1.500`, `1e2`; note 200 and 201 code points, NUL; order between fields (blank name with quantity 0 → only `name`; bad quantity with a long note → only `quantity`). `{"quantity":"1.5"}`, `""`, `true` → 400 without `errors`; unknown, lower-case and numeric-string `unit`, `category`, `onDuplicate` → 400 without `errors`. NUL never gives 500. A non-member with an invalid body gets 400 (validation is before the query).
- Duplicates: 409 body exactly (with `duplicate`); nothing written, `revision` unchanged; match after normalization (`"  MILK "` vs `milk`, niqqud); a BOUGHT item is not a duplicate; an item of an ARCHIVED list is not a duplicate; several NEEDED → the first by `created_at, id`; `ADD_SEPARATE` → two rows.
- 404 (BR-01): non-member; missing list id; a list of another group while the caller is a member of both groups → 404 and no item in either list.
- 409 `LIST_ARCHIVED`: body exactly, nothing written; an archived list that also has a duplicate → `LIST_ARCHIVED`; an ACTIVE list past `closes_at` → 201 (ADR-007).
- Locks: deterministic tests with the shared holder (own JDBC transaction, `pg_blocking_pids`, every wait bounded):
  - the add waits while the list row is held `for update` and completes after release;
  - the holder locks the list and inserts a NEEDED item with the same name, commits → the add returns 409 `DUPLICATE` with the holder's item, one row;
  - the holder locks the list, archives it (status, `closed_at`) and inserts a new ACTIVE list, commits → the add returns 409 `LIST_ARCHIVED`, no item in either list;
  - the holder deletes the group, commits → the add returns 404, not 500;
  - a non-member's add does not wait for a held list lock (404 at once).

## Mutations (only for access checks and races, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status and/or wrong database state), then restore the file. A condition in a query is mutated as `(condition or true)`:
- the caller's membership condition in the add locking query, and in the GET query;
- `l.group_id = :groupId` in the add locking query;
- the status check in `addItem`;
- the NEEDED condition of the duplicate check;
- `for update of l` removed (the duplicate race test and the archive race test must fail).
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create, change or move, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL query that touches list or item data, with where the caller's membership is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1e-1-report.md`: files created, changed and moved, facts with sources, emitted SQL of the locking query and the items load from a test log, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1e-1, active list view and item add.
