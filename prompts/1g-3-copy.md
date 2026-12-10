# Step 1g-3: copy items from an archived week into the active list

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root, including the new rule for mutation runs) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-007 (all of it; the section "Copy API" is the specification of this step; also "Lists and items API" with the add and its lock, "Quantity and status", "Edit and delete" and "History API"), ADR-003, ADR-004, ADR-005 (errors, wrong JSON types, logs), ADR-008 (the new line on the copy), ADR-009, ADR-010 ("What the ETag covers"), ADR-011 ("Close job", lock order, `CloseProbe`), ADR-014 (`on delete set null`), ADR-016.
- `docs/requirements.md`: IT-01, FR-13, FR-18, FR-19, BR-01, BR-04, BR-05, BR-06, BR-11, BR-12, BR-13, NFR-05, NFR-08, section 5 (`items`), section 6 item 4 (History).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`items`: `quantity numeric(6,2)`, the checks; `week_lists`).
- Code: `list/ListController.java`, `list/ListService.java` (`addItem`, `archivedWeek`), `list/WeekList.java` (`addItem`, `changeQuantity`, `findDuplicate`, `findItem`), `list/Item.java`, `list/ItemInput.java`, `list/NewItem.java`, `list/ItemName.java`, `list/ItemResponse.java`, `list/WeekListRepository.java` (`lockForCaller`, `findArchivedForCaller`), `common/openapi/ProblemResponses.java`, the Jackson customizer of ADR-005. Tests: `support/*` (especially `DataApiTest`, `LockHolder`, `PausingCloseProbe`, `MutableClock`), `list/AddItemTest`, `list/DuplicateItemTest`, `list/ListLockTest`, `list/ChangeQuantityValidationTest`, `list/ArchivedWeekTest`, `list/HistoryApiTest`, `list/WeeklyCloseLockTest`, `list/ListApiDocsTest`, `list/ListETagTest`; `prompts/1g-2-report.md`.

## Goal
One endpoint exactly as ADR-007 "Copy API" specifies: `POST /api/groups/{groupId}/lists/{listId}/copy` with `{sourceListId, itemIds}` copies items of an ARCHIVED week of the group into the ACTIVE list `listId`, applying BR-06 to each item, in one transaction under the target list lock, with one `revision + 1`. No schema change, no server-side "not bought" mode, no group settings (step 1g-4).

## Scope
1. Request record and controller method; 200 with `{created: [item], increased: [item]}` (`ItemResponse`); propose the record names.
2. Field checks of `itemIds` before any query, in the ADR order (empty, more than 500, an id twice), one `errors` entry `itemIds` with the fixed messages. Missing or null `sourceListId` or `itemIds`, a null element, or an element that is not a JSON integer → 400 without `errors`. Verify in the Jackson source of the version in the build how a `List<Long>` (or `long[]`, propose which) reads `[null]`, `[1.5]`, `["1"]`, `[true]`, `1` (not an array) and `[]`, with our customizer; say which cases need a check of our own and where.
3. Service, one transaction, in the ADR order: `lockForCaller` on the target (404); `findArchivedForCaller` on the source in a new statement (404); then a new aggregate method on the target (for example `WeekList.copyItems(...)`): every id among the source's items, else 404; target not ACTIVE → 409 `LIST_ARCHIVED`; then each source item in `created_at, id` order through the duplicate rule (same normalized name, NEEDED, first by `created_at, id`, same unit, sum at most 9999 → raise, `updated_at` = now, `version` unchanged; otherwise a new NEEDED item copied as the ADR lists, author = caller); `revision + 1` once; flush; build the response (each active item at most once, final state, `created` wins over `increased`, processing order). All or nothing on any error. Do not call `addItem` in a loop.
4. Copied values are not validated again (the ADR explains why); `name_normalized` is computed again with `ItemName.normalize`. Propose how a new `Item` is built from a source `Item` without weakening the existing `NewItem` path.
5. No logs. Errors only through the existing advice. OpenAPI (NFR-08): 200 with its schema, 400, 401, 404, 409 as Problem Details.
6. Verify before you plan, with links to the source of the exact versions in `pom.xml`:
   - Spring Framework: `POST .../lists/{listId}/copy` does not clash with the existing mappings; what `GET`, `PUT`, `DELETE` on it answer (405 and the exact `Allow`); a non-numeric `{listId}` → 400.
   - Hibernate: two `WeekList` instances in one persistence context (the locked target and the unlocked source), the source items loaded lazily; the order of SQL at flush for several `IDENTITY` inserts and several item updates together with the `week_lists` update; that `numeric(6,2)` overflow is a database error at flush (what the client would see: the 500 of the catch-all), for the 9999 mutation.
   - Search the existing tests for anything this step changes (a request to `.../copy`, `revision` expectations); list them, or say there are none.
7. Update `backend/CLAUDE.md` briefly (the copy endpoint, one revision per copy, the source read without a lock), with references to ADR-007. Do not repeat it.

If an ADR does not decide something you need, put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
API tests extend `DataApiTest`; tokens from `TestJwt`; no network; time only through `ApiTest.CLOCK`. Source weeks are produced by the real close job after moving the clock (as in `ArchivedWeekTest`); items and statuses through the API before the close. SQL only where a state cannot be reached through the API (say which and why). Assertions only on the test's own groups. For every negative case: status, full body, and the target list and its items unchanged (`revision`, `xmin` of the list row and of the item rows), and the same request without that one cause passes.

- Happy paths:
  - copy of NEEDED and BOUGHT source items into an empty active list → 200, all in `created`, every column of the new rows (author = caller, `added_by_name` = caller's display name, NEEDED, `bought_*` null, `version` 0, `created_at` = `updated_at` = now, `name_normalized` recomputed), `revision + 1` exactly once for several items;
  - the source week unchanged after the copy;
  - processing order by the source's `created_at, id`, whatever the order of `itemIds`; response arrays in that order.
- Duplicate rule (BR-06, BR-13, BR-05):
  - same normalized name and same unit → quantity raised, `updated_at` = now, `version` unchanged, in `increased`; a normalization-only match (case, niqqud, spaces) also raises;
  - same name, another unit → a new item;
  - a BOUGHT item of the active list is not a duplicate → a new item;
  - several NEEDED duplicates → the first by `created_at, id` is raised;
  - sum exactly 9999 → raised; sum above 9999 → a new item, the existing quantity unchanged;
  - duplicates inside the selection: same unit → the first created, the second raises it, the item only in `created` with the final quantity; another unit → two items;
  - an active item raised by two source items appears once in `increased` with the final quantity.
- Errors, each with the order of the ADR proven by a request with two causes:
  - `itemIds` empty, 501 ids (500 → passes the check), a repeated id → 400 `errors` `itemIds`; missing or null `sourceListId` or `itemIds`, `[null]`, `[1.5]`, `["1"]`, a non-array → 400 without `errors`; non-numeric `groupId` or `listId` → 400; no token → 401;
  - non-member, missing group, a target list of another group (member of both) → 404; the target is an archived week → 409 `LIST_ARCHIVED` (stale id after the close);
  - source: the active list's id, a missing id, an archived week of another group (member of both) → 404;
  - an id of an item of another week of the same group, of another group, or a missing id → 404, nothing written even when the other ids are valid;
  - field checks before 404, source 404 and item 404 before 409 `LIST_ARCHIVED`.
- Concurrency, deterministic (`LockHolder`, `pg_blocking_pids`, bounded waits; the close through the real job with `PausingCloseProbe`):
  - the copy waits for the target list lock, then completes;
  - a copy that waited for the weekly close → 409 `LIST_ARCHIVED`, nothing written in either list;
  - two copies of the same selection, the second waiting for the first (through the API) → one row per item, quantities doubled, `revision` + 2 in total;
  - a copy that waited for an add of the same name and unit raises that item;
  - a non-member's copy does not wait → 404; the group deleted while the copy waits → 404.
- ETag: after a copy, polling the active list with the previous ETag → 200 with the new body.
- Routing: `GET`, `PUT`, `DELETE` on `.../copy` → 405 with the `Allow` you verified.
- OpenAPI: extend `ListApiDocsTest` with the operation and its 200, 400, 401, 404, 409.

All existing tests must still pass unchanged, unless item 6 found a test whose expected result this step changes; then the plan names it and the change.

## Mutations (only for the lines ADR-007 "Copy API" lists, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect. Restore each mutated file by editing it back (never by copying a backup) and run `./mvnw clean` before the next mutation run and before the final `verify` (root `CLAUDE.md`).
- without `for update of l` in `lockForCaller`: two concurrent copies create two rows per item instead of raising;
- `l.status = 'ARCHIVED'` turned into `(l.status = 'ARCHIVED' or true)` in `findArchivedForCaller`: the active list's id as the source → 200;
- the unit check removed: an item in `KG` raises one in `PCS`;
- the 9999 check removed: the sum overflows `numeric(6,2)` → 500;
- the item lookup not limited to the source week's items: an item of another week is copied.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement of the copy, in order, as the tests will see it.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B clean verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1g-3-report.md`: files created and changed, facts with sources, the SQL of the copy, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1g-3, copy items from an archived week.
