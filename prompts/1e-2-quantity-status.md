# Step 1e-2: item quantity delta and bought status

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-003 (the `items` columns and the `bought_*` checks), ADR-004 (the step 1e-1 and 1e-2 bullets), ADR-005 (errors; "Items", "Strings for numbers", 400 without `errors`), ADR-007 (all of it; "Lists and items API" and its "Quantity and status (step 1e-2)" part are the specification of this step), ADR-008 (all of it), ADR-009 (raising a duplicate's quantity), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 2 (item lifecycle IT-02, IT-03), section 3 "Common errors", FR-14, FR-15, BR-01, BR-05, BR-07, BR-08, BR-09, BR-12, BR-14, NFR-02, NFR-05, NFR-08, section 5 (`items`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`items`, `week_lists`).
- Code of 1e-1: everything in `list/`, `common/json/StrictJsonTypesConfig.java`, `common/error/*`, `common/openapi/ProblemResponses.java`, `user/CurrentUser.java`, and how `PUT .../members/{userId}/role` answers a missing role (400 without `errors`). Tests: `support/ApiTest.java`, `support/TestJwt.java`, `support/MutableClock.java`, `support/DataApiTest.java`, `support/LockHolder.java`, `list/ListApiTest.java`, `list/ListLockTest.java`, `list/AddItemTest.java`, `list/AddItemValidationTest.java`, `list/WeekListTest.java`, `list/ListApiDocsTest.java`, `list/ListLogTest.java`; `prompts/1e-1-report.md`.

## Goal
`POST /api/groups/{groupId}/lists/{listId}/items/{itemId}/quantity` and `PUT /api/groups/{groupId}/lists/{listId}/items/{itemId}/status` exactly as ADR-007 "Quantity and status (step 1e-2)" and ADR-008 specify. No edit, no delete, no author-or-ADMIN rule (step 1e-3), no `@Version` (ADR-008: not used at all), no ETag (step 1f), no weekly close job (step 1g).

## Scope
1. `WeekList.changeQuantity(itemId, delta, now)` and `WeekList.setStatus(itemId, status, caller, now)` (ADR-004): find the item among the list's items (404 if absent), check BR-12 (409 `LIST_ARCHIVED`), then the result range or the same-status case, then change the item and raise `revision`. These rules must be plain unit tests of `WeekList`. `Item` gets package-private methods for the change; no public setters. `updated_at` = now on a real change; `version` never changes in this step.
2. Validation of `delta` with the texts and order of ADR-007, before any database query, one `errors` entry `field: "delta"`. Reuse the `quantity` constants of `ItemInput` where the text is the same; propose where the delta checks live. Missing or null `delta` and missing or null `status` → 400 without `errors`, the same way `role` is handled; name the exception used.
3. Verify before you plan, in the JDK 21 source, with links: that `BigDecimal.signum`, `stripTrailingZeros().scale()` and `compareTo` with `9999` / `-9999` are cheap for `1e999999999`, `-1e999999999` and `1e-999999999` (no expansion of the unscaled value), and that `add` of two values with scale at most 2 is exact with a result of scale at most 2. Also that Jackson reads `{"delta":1}` (integer token) into `BigDecimal`, and `{"delta":"1"}`, `""`, `true` fail with the existing `StrictJsonTypesConfig`.
4. Both operations in one transaction, as ADR-007 steps 1 and 2: the existing `lockForCaller` (`for update of l`), then the `WeekList` method. Verify before you plan and show from a test log:
   - the SQL Hibernate emits for the change: the `update items ...` (which columns: all, since there is no `@DynamicUpdate`) and the `update week_lists ...` for `revision`;
   - that the same status again emits no `update` at all (nothing set, nothing dirty), and how the test proves no write (compare `xmin` of the item row and the list row before and after, besides `updated_at`, `revision` and `bought_*`);
   - why, without `for update of l`, two concurrent deltas lose one (the waiting `UPDATE` re-checks its `WHERE` on the newest row version under Read Committed but writes the value computed in Java from the old read). Quote the PostgreSQL documentation (Read Committed, `UPDATE`), with a link.
5. `bought_by` = caller id, `bought_by_name` = `CurrentUser.displayName()`, `bought_at` = `Clock` truncated to microseconds (ADR-003); `NEEDED` clears all three. A delta on a BOUGHT item keeps the status and the `bought_*` fields.
6. Responses: 200 with `ItemResponse`; no `Location`. The paths do not map `.../items/{itemId}`, so `AddItemTest`'s `GET` on the `Location` stays 404 unchanged.
7. NFR-08: both operations list 400, 401, 404, 409; extend `ListApiDocsTest`.
8. Item names, notes, deltas and statuses are never logged; 409 not logged; extend `ListLogTest`.
9. Update `backend/CLAUDE.md` briefly (every item change through `WeekList` under the list lock; `version` only for FR-14), with references to the ADRs. Do not repeat them.

If an ADR does not decide something you need (a status, a text, an order, a field, a lock), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
All API tests extend `ListApiTest` (or `DataApiTest`) and use tokens signed with `TestJwt` (a different `sub` per user); no network. Time only through `ApiTest.CLOCK`; move the clock between the add and the change so `updated_at` and `bought_at` differ from `created_at`. Items in specific states (BOUGHT, other lists, archived lists) may be inserted directly in SQL, respecting the V1 checks. Check database state with SQL, not only responses. All 276 existing tests must still pass unchanged in behaviour.

Every negative test proves its own reason: status, the full Problem Details body (STRICT), the database unchanged (the item row, `revision`, and `xmin` where a write is the point), and the same request with only that one cause removed succeeds.

- `WeekList` (unit): delta → new quantity, `updated_at`, `revision + 1`, `version` unchanged; result 0 and below, above 9999 → the right message, nothing changed; missing item → not found; ARCHIVED → `LIST_ARCHIVED` before the result check and before the same-status case; status BOUGHT, NEEDED, the same status (nothing changed, `revision` unchanged); delta on BOUGHT keeps the status.
- Delta success: 200 body exactly and equal to the row; `+1`, `-0.5`, `0.25` on `1.00`; integer token `1`; `revision + 1`; a duplicate from a 409 `DUPLICATE` raised by its `duplicate.id` (ADR-009 flow).
- Delta validation, each message and boundary: `0`, `0.00`, `-0` → `must not be 0`; `0.001`, `1.005` → decimals; `9999`, `-9999`, `1e999999999`, `-1e999999999`, `1e-999999999` (under `assertTimeoutPreemptively(5 s)`); `9998.99` accepted by the field check. Result: quantity `1.00` with `-1` → 0 or less, with `-0.99` → `0.01`; quantity `9998.00` with `1` → `9999.00`, with `1.01` → more than 9999. `{"delta":"1"}`, `""`, `true`, missing, null → 400 without `errors`. A non-member with an invalid delta gets 400 (validation before the query).
- Status: BOUGHT sets the three fields (another member than the author buys); NEEDED clears them; the same status again → 200, nothing written (`xmin`, `updated_at`, `revision`, first buyer kept even when another user repeats BOUGHT); delta on a BOUGHT item → 200, still BOUGHT, `bought_*` unchanged. Unknown, lower-case (`"bought"`), numeric (`0`) and numeric-string (`"0"`) status, missing and null → 400 without `errors`.
- Order of errors: invalid delta and non-member → 400; missing item in an ARCHIVED list → 404; ARCHIVED list and a delta that would break the range → 409; ARCHIVED list and the same status → 409.
- 404 (BR-01): non-member; missing item id; non-numeric item id → 400; an item of another list of the same group (an ARCHIVED list) addressed through the active list → 404, both rows unchanged; an item of another group while the caller is a member of both groups → 404; a list of another group → 404.
- 409 `LIST_ARCHIVED` for both operations: body exactly, nothing written.
- Locks: deterministic tests with `LockHolder` (own JDBC transaction, `pg_blocking_pids`, every wait bounded):
  - a delta waits while the list row is held `for update` and completes after release;
  - lost update: the holder locks the list and does `update items set quantity = quantity + 1` on the item (`1.00` → `2.00`), commits → the delta `+1` returns `3.00`, the row is `3.00`, `revision` is the holder's plus one;
  - the holder locks the list and archives it (and inserts a new ACTIVE list), commits → 409 `LIST_ARCHIVED`, quantity unchanged;
  - the holder locks the list and deletes the item, commits → 404, not 500 (the delete of step 1e-3);
  - the holder deletes the group, commits → 404;
  - a non-member's delta does not wait for a held list lock (404 at once);
  - status: the holder locks the list and sets the item BOUGHT by another user, commits → `PUT BOUGHT` returns 200 with the holder's buyer, no write by the request.

## Mutations (only for access checks and races, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status and/or wrong database state), then restore the file. A condition in a query is mutated as `(condition or true)`:
- the caller's membership condition in `lockForCaller` (the new non-member tests must fail too);
- the item lookup not restricted to the locked list (for example, found by id through a repository or the persistence context): the other-list and other-group tests must fail;
- the status check in `changeQuantity` and in `setStatus`;
- the same-status case removed (`xmin`, `revision` and the first buyer tests must fail);
- `for update of l` removed (the lost update test and the archive race test must fail).
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement that touches list or item data, with where the caller's membership is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1e-2-report.md`: files created and changed, facts with sources, emitted SQL of a delta, a status change and a repeated status from a test log, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1e-2, item quantity delta and bought status.
