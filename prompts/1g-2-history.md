# Step 1g-2: the history of archived weeks

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-007 (all of it; the section "History API" is the specification of this step; also "Lists and items API" with the view, and the role read `findCallerRole` in "Edit and delete"), ADR-003, ADR-004, ADR-005 (errors, logs), ADR-010 (the line "History", the cache headers and the SQL log approach of step 1f), ADR-011 ("Close job": `closed_at`, `started_at`), ADR-014 (`on delete set null`), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: LS-02, FR-12, FR-18, BR-01, BR-08, BR-11, BR-12, NFR-05, NFR-08, section 5 (`week_lists`, `items`), section 6 item 4 (History).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`week_lists`, `items`, the indexes `ix_week_lists_group_closes_at` and `ix_items_list_needed_name`, the checks on `status` and `closed_at`).
- Code: `list/ListController.java`, `list/ListService.java` (`active`), `list/WeekListRepository.java`, `list/WeekList.java`, `list/Item.java`, `list/ItemOrder.java`, `list/ItemResponse.java`, `list/ActiveListResponse.java`, `list/WeeklyCloseJob.java`, `common/openapi/ProblemResponses.java`. Tests: `support/*` (especially `ApiTest`, `DataApiTest`, `MutableClock`), `list/ActiveListTest`, `list/ListAccessTest`, `list/ListApiDocsTest`, `list/ListETagTest` (the exact header sets and the SQL log tests `adr010_304ReadsNoItems_sqlLog`, `adr010_200ReadsListThenItems_sqlLog`), `list/WeeklyCloseAfterTest`; `prompts/1f-report.md`, `prompts/1g-1-report.md`.

## Goal
Two read-only endpoints exactly as ADR-007 "History API" specifies: the list of a group's archived weeks with the not-bought count, and one archived week with its items. No filter parameter (the client filters), no paging, no ETag, no schema change, no copying (step 1g-3), no group settings (step 1g-4).

## Scope
1. `GET /api/groups/{groupId}/lists/archived` → 200 `[{id, startedAt, closesAt, closedAt, notBoughtCount}]`, ordered `closes_at desc, id desc`. One read-only transaction: step 1 `findCallerRole` (no row → 404), step 2 the weeks statement joined with the caller's membership, with `notBoughtCount` as a correlated `count(*)` subquery on `items` with `status = 'NEEDED'`. Propose how the native result is mapped (a record constructor, an interface projection, a `Tuple`), with the types of `count(*)` (`bigint`) and of the timestamps, verified in the source.
2. `GET /api/groups/{groupId}/lists/{listId}` → 200 `{id, startedAt, closesAt, closedAt, items: [item]}`. One read-only transaction: step 1 the native `week_lists` statement joined with the caller's membership and `l.status = 'ARCHIVED'` (no row → 404); step 2 the items loaded lazily, ordered by `ItemOrder`, mapped by `ItemResponse`. Propose the name of the response record (it is not `ActiveListResponse`: no `revision`, a `closedAt`).
3. No `Cache-Control` from the controller; Spring Security's defaults stay. No `ETag`. No logs. Errors only through the existing advice (401 → 400 → 404).
4. OpenAPI (NFR-08): both operations with the 200 schema (an array for the weeks) and 400, 401, 404 as Problem Details, as the existing operations in `ListController` do.
5. Verify before you plan, with links to the source of the exact versions in `pom.xml`:
   - Spring Framework: a literal segment (`/lists/archived`, `/lists/active`) is preferred over the pattern `/lists/{listId}` for `GET` (the `PathPattern` comparison in `RequestMappingInfo` / `PathPatternsRequestCondition`); a non-numeric `{listId}` is a type mismatch handled as 400 by our advice; `PUT` and `DELETE` on `/lists/{listId}` answer 405 with an `Allow` header (which methods it lists, `HEAD` and `OPTIONS` included or not); `HEAD` maps to the `GET` handler.
   - Spring Security (the version in the build): the exact default cache headers written on a 200 without `Cache-Control` (`CacheControlHeadersWriter`), to pin them in tests.
   - Spring Data JPA / Hibernate: the mapping of the native weeks statement you propose (item 1).
   - Search the existing tests for any request to `GET .../lists/{listId}` or to `.../lists/archived` that expects 404 or another status that this step changes; list them, or say there are none.
6. Update `backend/CLAUDE.md` briefly (the two endpoints, membership in SQL, no ETag, the client filters), with references to ADR-007. Do not repeat it.

If an ADR does not decide something you need, put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
API tests extend `DataApiTest`; tokens from `TestJwt`; no network. Time only through `ApiTest.CLOCK`. Archived weeks are produced by the real close job (`WeeklyCloseJob.run()` after moving the clock), as in `WeeklyCloseAfterTest`; items and their statuses through the API before the close. SQL only where a state cannot be reached through the API (for example two archived weeks with equal `closes_at` for the `id desc` tie, respecting the V1 checks). Assertions only on the test's own groups (other test classes' lists may be closed by the same run, see the 1g-1 report).

- List of weeks:
  - a new group → 200 `[]`;
  - three closed weeks → newest first; the fields exactly (`id`, `startedAt`, `closesAt`, `closedAt` as stored, `notBoughtCount`), no other fields; the ACTIVE list is never in the result;
  - `notBoughtCount`: a week with NEEDED and BOUGHT items counts only NEEDED; a week without items → 0; a week with only BOUGHT items → 0; a deleted item is not counted;
  - the `id desc` tie for equal `closes_at`;
  - a non-member and a missing group → the same 404 (full body); a member of the group → 200; a non-numeric `groupId` → 400; no token → 401.
- One week:
  - the fields exactly, `closedAt` not null, no `revision`; items in NFR-05 order across categories, NEEDED before BOUGHT, `created_at`, `id`; BOUGHT items show `boughtById`, `boughtByName`, `boughtAt`; an author deleted after the close → `addedById` null, `addedByName` kept (BR-08);
  - an empty archived week → `items: []`;
  - the ACTIVE list's id on this path → 404; a missing id → 404; an archived week of another group, for a member of both groups → 404; a non-member → 404; all with the same full body; a non-numeric `groupId` or `listId` → 400; no token → 401;
  - a query parameter such as `?status=NEEDED` is ignored: all items are returned (the client filters, ADR-007);
  - the week stays the same after later closes (one more run of the job a week later).
- Routing: `GET .../lists/active` still returns the active list with its ETag; `PUT` and `DELETE` on `.../lists/{listId}` → 405 with the `Allow` header you verified; `HEAD` on both new paths → 200 without a body.
- Headers: the exact header set of both 200s (no `ETag`; Spring Security's cache headers as verified), as `ListETagTest` pins them.
- SQL log (the approach of step 1f): the list of weeks runs exactly the role statement and the weeks statement and selects no rows of `items` (the count is a subquery of the weeks statement); one week runs the list statement, then the items statement.
- OpenAPI: extend `ListApiDocsTest` with both operations and their 200, 400, 401, 404.

All existing tests must still pass unchanged, unless item 5 found a test whose expected status this step changes; then the plan names it and the change.

## Mutations (only for the lines ADR-007 "History API" lists, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect, then restore the file:
- without step 1 of the list of weeks (the role statement): a non-member gets 200 `[]` instead of 404;
- without the membership join in the one-week statement: a non-member gets 200;
- `l.status = 'ARCHIVED'` turned into `(l.status = 'ARCHIVED' or true)` in the weeks statement: the ACTIVE list appears in the history;
- the same in the one-week statement: the ACTIVE list is returned with 200.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement of both endpoints, and the statements the SQL log tests expect.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1g-2-report.md`: files created and changed, facts with sources, the SQL of both endpoints, the exact headers, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1g-2, the history of archived weeks.
