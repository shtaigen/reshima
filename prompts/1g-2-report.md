# Step 1g-2 report: the history of archived weeks (ADR-007 "History API")

Plan: `prompts/1g-2-plan.md` (F1..F8). Result: `.\mvnw.cmd -B clean verify` in `backend/` passes:
**510 tests, 0 failures, 0 errors**. That is 484 before plus 26 new. No existing test was changed except the planned extension of `ListApiDocsTest`. Nothing was committed or pushed.

## Files

### Main (`backend/src/main/java/io/github/shtaigen/reshima/list/`)

| File | Purpose |
|---|---|
| `ArchivedListRow.java` (new) | Package-private record `(Long id, Instant startedAt, Instant closesAt, Instant closedAt, Long notBoughtCount)`. Hibernate builds it from the typed result mapping. It never leaves the service. |
| `ArchivedListSummary.java` (new) | `public record (long id, Instant startedAt, Instant closesAt, Instant closedAt, long notBoughtCount)`: one element of the weeks array, mapped by hand from the row (ADR-004). |
| `ArchivedListResponse.java` (new) | `public record (long id, Instant startedAt, Instant closesAt, Instant closedAt, List<ItemResponse> items)`: one archived week. No `revision`. |
| `WeekList.java` | `@SqlResultSetMapping(name = "ArchivedListRow")` with `@ConstructorResult` and typed `@ColumnResult`s: `Long`, three `Instant`s, `Long`. |
| `WeekListRepository.java` | `findArchivedWeeksForCaller` (`@NativeQuery(..., sqlResultSetMapping = "ArchivedListRow")`) and `findArchivedForCaller` (`@Query(nativeQuery = true)` → `Optional<WeekList>`). |
| `ListService.java` | `archivedWeeks(caller, groupId)`: step 1 `findCallerRole`, step 2 the weeks. `archivedWeek(caller, groupId, listId)`: step 1 the joined ARCHIVED list, step 2 the lazy items sorted by `ItemOrder`. Both are `@Transactional(readOnly = true)`, with no lock and no logs. |
| `ListController.java` | `GET /api/groups/{groupId}/lists/archived` and `GET /api/groups/{groupId}/lists/{listId}`. Each has `@ResponseStatus(OK)` and `@ApiResponse` 400/401/404. No `Cache-Control`, no `ETag`. |

### Test (`backend/src/test/java/io/github/shtaigen/reshima/list/`)

| File | Purpose |
|---|---|
| `HistoryApiTest.java` (new) | Abstract base. It provides paths and requests, `closeAt` (the real job), `addedItemIn` with a category, `markBought`, expected JSON built from the stored rows (`weeksJson`, `weekJson`), and `insertArchived` (SQL, for the `id desc` tie only). |
| `ArchivedWeeksTest.java` (new, 7) | The list of weeks: an empty group, three weeks newest first with exact fields and no ACTIVE list, `notBoughtCount` cases, the `id desc` tie, BR-01 404s with the member counter-case, 400, 401. |
| `ArchivedWeekTest.java` (new, 12) | One week: exact fields, NFR-05 order across categories/status/`created_at`/id, BR-08 author deleted after the close, an empty week, four 404 causes (each paired with a 200), 400 for both ids, 401, a query parameter ignored, unchanged after a later close. |
| `HistoryHttpTest.java` (new, 6) | `/lists/active` still routes to the view with its ETag; PUT/DELETE → 405 `Allow: GET`; HEAD on both paths; the exact headers of both 200s; two SQL log tests. |
| `ListApiDocsTest.java` (+1 test, +2 lines) | Both operations' 200/400/401/404, and the 200 schemas: an array of `ArchivedListSummary`, and `ArchivedListResponse`. |

### Docs
`backend/CLAUDE.md`: a new section "History (ADR-007 "History API")" with four bullets.

## Facts with sources
These are the plan's F1..F8, with the same URLs. Versions: Spring Framework 7.1.0, Spring Security 7.2.0, Spring Data JPA 4.2.0, Hibernate 7.4.15.Final, pgjdbc 42.7.14, Tomcat 11.0.27, springdoc 3.2.1.

- **F1** A literal segment beats `{listId}`: `PathPattern.SPECIFICITY_COMPARATOR` scores captures. Confirmed live: `adr007_activeLiteralStillRoutesToView_withEtag`, and every `/lists/archived` test gets the array.
- **F2** A non-numeric `listId` → 400 through the advice. Confirmed live.
- **F3** 405 with `Allow: GET` exactly (`getAllowedMethods` lists only the declared methods). Confirmed live on both paths.
- **F4** HEAD runs the GET handler. Confirmed live.
- **F5** Spring Security `CacheControlHeadersWriter` writes its three headers on a 200 without `Cache-Control`. Confirmed by the exact header test.
- **F6** The typed `@SqlResultSetMapping` delivers `Instant`s equal to the stored values and an exact `Long` count. The plan listed two points as not read in source: the `TIMESTAMP_UTC` → `Instant` step and the label matching. The STRICT tests against the JDBC-read rows confirm both.
- **F7** HEAD body: see Differences.
- **F8** No existing test requested `GET`, `PUT` or `DELETE` on `.../lists/{listId}` or `.../lists/archived`, so no expected status changed.

## SQL
From `.\mvnw.cmd -B test "-Dtest=HistoryHttpTest#adr007_archived*" -Dlogging.level.org.hibernate.SQL=DEBUG`. Each request starts with the `CurrentUser` lookup `select u1_0.id, ... from users u1_0 where u1_0.firebase_uid=?`.

List of weeks:
```sql
select m.role from memberships m where m.group_id = ? and m.user_id = ?
select l.id, l.started_at, l.closes_at, l.closed_at,
       (select count(*) from items i where i.list_id = l.id and i.status = 'NEEDED') as not_bought_count
from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = ?
where l.group_id = ? and l.status = 'ARCHIVED'
order by l.closes_at desc, l.id desc
```
One week:
```sql
select l.* from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = ?
where l.id = ? and l.group_id = ? and l.status = 'ARCHIVED'
select i1_0.list_id,i1_0.id,i1_0.added_by,i1_0.added_by_name,i1_0.bought_at,i1_0.bought_by,i1_0.bought_by_name,i1_0.category,i1_0.created_at,i1_0.name,i1_0.name_normalized,i1_0.note,i1_0.quantity,i1_0.status,i1_0.unit,i1_0.updated_at,i1_0.version from items i1_0 where i1_0.list_id=?
```
The SQL log tests pin these as follows:
- The weeks request runs exactly the role statement and then the weeks statement, and no statement reads rows of `items` (`from items i1_0`).
- The one-week request runs the list statement and then the items statement.

## Exact headers (MockMvc, pinned by `HistoryHttpTest`)
Both 200s:
- `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`
- `Content-Type: application/json`
- `Expires: 0`
- `Pragma: no-cache`
- `X-Content-Type-Options: nosniff`
- `X-Frame-Options: DENY`
- `X-XSS-Protection: 0`

There is no `ETag`. The 404s carry `ListETagTest.problemHeaders()`: the same set, with `application/problem+json`. The 405s carry `Allow: GET`.

## Mutation results
Each mutation was applied on its own and run with the named test class, then restored. SHA-256 of both files equals the copy taken before the mutations: `ListService.java` `D58203D4…4CB5`, `WeekListRepository.java` `5E6DAE88…DB22`. `grep "or true|:caller = :caller"` finds nothing. The final clean `verify` ran after all restores.

| # | Mutation | Result |
|---|---|---|
| M1 | `archivedWeeks` without step 1 (`findCallerRole`) | **Killed.** `ArchivedWeeksTest.br01_nonMember_and_missingGroup_…`: `expected: 404 but was: 200` (a non-member got `[]`) |
| M2 | one-week statement without `join memberships m …` | **Killed.** `ArchivedWeekTest.br01_nonMember_404_afterJoining200`: `expected: 404 but was: 200` |
| M3 | weeks statement `(l.status = 'ARCHIVED' or true)` | **Killed.** All 7 tests of `ArchivedWeeksTest`: the ACTIVE list appears, e.g. "Expected 3 values but got 4", or "Expected 0 values but got 1" for a new group |
| M4 | one-week statement `(l.status = 'ARCHIVED' or true)` | **Killed.** `ArchivedWeekTest.br01_activeList_404_archivedWeek200`: `expected: 404 but was: 200` |

**Process mistake, corrected.**
- **What went wrong.** I first restored the files with `Copy-Item`, which keeps the backup's older timestamp, so Maven's incremental compile kept the mutated classes. M1 was therefore still compiled into the first M2–M4 runs. The SQL log run then showed M4 still in `target/classes`.
- **Correction.** I refreshed the timestamps and ran `clean`, then reran M2 and M3 alone, restoring with edits. They were killed with the same results. M4's first run already carried only M4 in the class it tests. M1 carried no other mutation in its own run.
- **Final state.** The final `clean verify` ran on the restored sources.

## Differences from the prompt and the plan
1. **HEAD "without a body".** MockMvc keeps the bytes a HEAD handler writes, and Tomcat drops them (`Http11Processor`, step 1f). `adr007_head_bothPaths_200_sameHeadersAndBytesAsGet` asserts status 200, the exact GET headers, and bytes equal to the GET body. This is the step 1f precedent. Testing against a real Tomcat would need a second context; not done.
2. **OpenAPI media type of the 200s: `*/*`, not `application/json`.**
   - springdoc derives the 200 from the return type and `@ResponseStatus`, and uses its default media type. All other `@ResponseStatus` operations get the same; only the active list declares `application/json` explicitly.
   - The new `ListApiDocsTest.nfr08_history_200Schemas` checks the schemas under `*/*`.
   - If you want `application/json` documented, add an explicit `@ApiResponse(responseCode = "200", content = @Content(mediaType = "application/json", ...))` to both, as the active list has.
3. **SQL log filter.** As planned: every Hibernate statement except the `users` lookup, because the role statement touches neither `week_lists` nor `items`.
4. **Test split.** The 404 cases of one week are four separate tests (active list, missing id, other group, non-member), each paired with a 200, instead of one combined test. A shared base `HistoryApiTest` was added.
5. **ADR status.** `docs/decisions.md` is unchanged. ADR-007's status line still says the history is "Planned"; marking it Accepted is for your docs commit.
