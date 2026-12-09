# Step 1e-3: item edit with version and delete, author or ADMIN

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-003 (the `items` columns, foreign keys `ON DELETE SET NULL` for `added_by`), ADR-004 (the step 1e-1, 1e-2 and 1e-3 bullets), ADR-005 (errors; "Items", "Item edit", 400 without `errors`, 403 text), ADR-007 (all of it; the membership changes steps 1 and 2 with the role read again, "Lists and items API", "Quantity and status", and "Edit and delete (step 1e-3)", which is the specification of this step), ADR-008 (all of it), ADR-009, ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 1 (roles), section 2 (IT-04), section 3 "Common errors", FR-14, FR-16, BR-01, BR-02, BR-04, BR-06, BR-07, BR-08, BR-12, BR-13, BR-14, NFR-02, NFR-08, section 5 (`items`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`items`, `week_lists`, `memberships`).
- Code: everything in `list/`, `common/error/*`, `common/json/StrictJsonTypesConfig.java`, `common/openapi/ProblemResponses.java`, `user/CurrentUser.java`; in `group/`: `GroupService`, `MembershipRepository`, `GroupLock`, `Role` (how steps 1 and 2 of membership changes are done). Tests: `support/*`, all of `list/`; `prompts/1e-2-report.md`.

## Goal
`PUT /api/groups/{groupId}/lists/{listId}/items/{itemId}` and `DELETE /api/groups/{groupId}/lists/{listId}/items/{itemId}` exactly as ADR-007 "Edit and delete (step 1e-3)", ADR-005 "Item edit" and ADR-008 specify. No `@Version` (ADR-008), no group lock (ADR-007 explains why), no change to the delta and status behaviour of step 1e-2, no ETag (step 1f), no weekly close job (step 1g).

## Scope
1. `WeekList.editItem(...)` and `WeekList.deleteItem(...)` (ADR-004): the item among the list's items (404), BR-07 (403), BR-12 (409 `LIST_ARCHIVED`), for the edit the `version` (409 `STALE_VERSION`) and the same-values case, then the change (`version + 1`, `updated_at`, `revision + 1`) or the removal (`revision + 1`). These rules must be plain unit tests of `WeekList`. `Item` gets package-private methods; no public setters. The caller's id and whether the caller is ADMIN are parameters; `WeekList` does not query anything.
2. `ConflictCode.STALE_VERSION` with its text in `ProblemTexts` (ADR-005). The 403 is the existing `ForbiddenException` with "Access is denied.".
3. Request validation for the edit with the order of ADR-007: `unit`, `category`, `version` missing or null → 400 without `errors` (name the exception, as for `delta`); `name` and `note` through the existing `ItemInput` checks (reuse them, no second copy of the rules); `name_normalized` recomputed with `ItemName.normalize`. Verify with the existing `StrictJsonTypesConfig` that `{"version":1.5}`, `"1"`, `""`, `true` are 400 without `errors`, and say which Java type `version` has and why.
4. Both operations in one transaction, steps 1–3 of ADR-007: the existing `lockForCaller`, then the role read again in a new native statement in `WeekListRepository` (propose the return type; `list/` must not depend on `group/`'s package-private classes, ADR-004), no row → 404, then the `WeekList` method. Verify before you plan, with links to the PostgreSQL source or documentation: that a `select ... join ... for update of l` that waited returns the joined `memberships` row as of the statement's start (EvalPlanQual rechecks only the locked rows' newest versions), so the new statement is needed. Cite what step 1c's plan relied on, if it is the same fact.
5. Delete through the aggregate: decide from the Hibernate 7 source (with links) how the item row is deleted when `WeekList` removes it from `items` (for example `orphanRemoval = true` on the one-to-many, which today has `cascade = PERSIST`), and show from a test log the emitted `delete from items ...` and the `update week_lists ...`. The delete must happen in the same transaction, under the list lock.
6. Show from a test log the SQL of an edit (`update items` with all columns, `update week_lists`) and that the same-values edit emits no `update` at all.
7. Responses: edit 200 with `ItemResponse`, no `Location`; delete 204 with no body. `GET` on the add's `Location` becomes 405: change `AddItemTest.adr007_getOnTheLocation_404` to a 405 test with the full body (keep its intent, rename it), and say in the report which `Allow` header Spring sends.
8. NFR-08: edit lists 400, 401, 403, 404, 409; delete lists 400, 401, 403, 404, 409; extend `ListApiDocsTest`.
9. Item names, notes and versions are never logged; 403 is logged as the existing `ForbiddenException` path does (say what that is); 409 not logged; extend `ListLogTest`.
10. Update `backend/CLAUDE.md` briefly (BR-07 in `WeekList`, the role read again after the list lock, no group lock), with references to the ADRs. Do not repeat them.

If an ADR does not decide something you need (a status, a text, an order, a field, a lock), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
All API tests extend `ListApiTest` (or `DataApiTest`) and use tokens signed with `TestJwt` (a different `sub` per user); no network. Time only through `ApiTest.CLOCK`; move the clock between the add and the edit so `updated_at` differs from `created_at`. Items in specific states (BOUGHT, `added_by` null, other lists, archived lists) may be inserted directly in SQL, respecting the V1 checks. Check database state with SQL, not only responses. All 323 existing tests must still pass unchanged in behaviour, except the one `GET` on the `Location` test of scope item 7.

Every negative test proves its own reason: status, the full Problem Details body (STRICT), the database unchanged (the item row, `revision`, and `xmin` of the item and list rows where the absence of a write is the point), and the same request with only that one cause removed succeeds (for 403: the same edit by the author or by an ADMIN passes; for `STALE_VERSION`: the same edit with the current version passes).

- `WeekList` (unit): edit by the author, by an ADMIN who is not the author, by a MEMBER who is not the author (403, nothing changed), of an item with `added_by` null (MEMBER 403, ADMIN passes); stale version lower and higher (409, nothing changed); the same values (nothing changed, `version` and `revision` unchanged); a change of case only is a change; the order 404 → 403 → `LIST_ARCHIVED` → `STALE_VERSION`; edit of a BOUGHT item keeps status and `bought_*`; delete: the item removed, `revision + 1`, the same order of checks.
- Edit success: 200 body exactly and equal to the row; every one of the four fields changed; `note` cleared by null, by a missing field and by `"   "`; `name_normalized` recomputed; `version + 1`, `updated_at` = the moved clock, `revision + 1`; `quantity` unchanged, also when the body contains a `quantity` (ignored); a rename to the name of another NEEDED item → 200, both items in the list (BR-06 not applied).
- Edit validation: each `name` and `note` message as in the add; `unit`, `category`, `version` missing or null, unknown `unit`/`category`, `version` as `1.5`, `"1"`, `""`, `true` → 400 without `errors`. A non-member with an invalid body gets 400 (validation before the query).
- Same values: 200, nothing written (`xmin` of item and list, `version`, `updated_at`, `revision`). Stale version with the same values → 409.
- Delete success: 204, no body, the row gone, `revision + 1`; a BOUGHT item; a repeated delete → 404 and `revision` unchanged.
- Access (BR-07, BR-01): for edit and delete: MEMBER non-author → 403; MEMBER author → passes; ADMIN non-author → passes; `added_by` null: MEMBER → 403, ADMIN → passes; non-member → 404; an item of another list of the same group addressed through the active list → 404; an item of another group while the caller is a member of both → 404; a list of another group → 404.
- Order of errors: invalid body and non-member → 400; missing item in an ARCHIVED list → 404; MEMBER non-author on an ARCHIVED list → 403; author on an ARCHIVED list with a stale version → 409 `LIST_ARCHIVED`.
- 409 `LIST_ARCHIVED` and `STALE_VERSION`: body exactly (with `code`), nothing written.
- `GET` on the `Location` → 405, body exactly.
- Locks: deterministic tests with `LockHolder` (own JDBC transaction, `pg_blocking_pids`, every wait bounded), each for the edit and, where it applies, the delete:
  - the holder locks the list and adds 1 to the item's quantity (`1.00` → `2.00`), commits → the edit returns 200 with `2.00`, `version + 1`; the row keeps `2.00`;
  - the holder locks the list and does what a competing edit does (new name, `version + 1`), commits → the edit with the old version → 409 `STALE_VERSION`, the holder's name stays;
  - the holder locks the list and deletes the item, commits → edit 404, delete 404, not 500;
  - the holder locks the list and edits the item, commits → the delete returns 204;
  - the holder locks the list; while the request of an ADMIN non-author waits, a second connection demotes that ADMIN to MEMBER and commits (it does not need the list lock); the holder commits → 403, the item unchanged (`xmin`);
  - the same with the caller removed from the group instead of demoted → 404;
  - the holder locks the list and archives it (and inserts a new ACTIVE list), commits → 409 `LIST_ARCHIVED`, nothing written;
  - the holder deletes the group, commits → 404.

## Mutations (only for access checks, version and races, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status and/or wrong database state), then restore the file:
- the author check always true (MEMBER non-author tests must fail with a changed row);
- the ADMIN check always true;
- the role taken from the locking statement (or from a read before the lock) instead of the new statement: the demotion race test must fail with 200 and a changed row;
- the version check removed: the stale version tests and the edit-edit race must fail;
- the same-values case removed: the `xmin` tests must fail;
- `for update of l` removed: the edit-after-delta test (lost quantity) and the edit-edit race must fail;
- the status check in `editItem` and in `deleteItem` removed.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement that touches list, item or membership data, with where the caller's membership is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1e-3-report.md`: files created and changed, facts with sources, emitted SQL of an edit, a same-values edit and a delete from a test log, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1e-3, item edit with version and delete, author or ADMIN.
