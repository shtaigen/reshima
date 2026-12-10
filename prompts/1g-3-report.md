# Step 1g-3 report: copy items from an archived week (ADR-007 "Copy API")

Plan: `prompts/1g-3-plan.md`. The review answers are in commit 5cf7367:
- **Q1:** the unit is part of the match; there is no further candidate above 9999.
- **Q2:** the M5 form is accepted.

**Result:** `.\mvnw.cmd -B clean verify` in `backend/` passes with **594 tests, 0 failures, 0 errors**. That is 510 before plus 84 new. No existing test changed its expected result; `ListApiDocsTest` was extended as planned. Nothing was committed or pushed.

## Files

### Main (`backend/src/main/java/io/github/shtaigen/reshima/list/`)

| File | Change |
|---|---|
| `CopyItemsRequest.java` (new) | `record (Long sourceListId, long[] itemIds)`. A `long[]`, so Jackson rejects a null element (F-J). |
| `CopyItemsResponse.java` (new) | `record (List<ItemResponse> created, List<ItemResponse> increased)`. |
| `CopiedItems.java` (new) | A package-private record of entities: the aggregate's result, mapped by the service. |
| `ItemInput.java` | `validateItemIds`: empty, then more than 500, then a repeated id. Three fixed messages and the constant 500. |
| `NewItem.java` | `copiedFrom(Item stored)`: the stored values plus a recomputed `name_normalized`. A request's input still goes only through `ItemInput.validate`. |
| `WeekList.java` | `copyItems(...)`; `findSameNameAndUnit` (Q1); `FIRST_ADDED` with `nullsLast` on the id, for items created by the same copy. |
| `ListService.java` | `copyItems`: the field checks, `lockForCaller`, `findArchivedForCaller`, `WeekList.copyItems`, the flush, then the response. No logs. |
| `ListController.java` | `POST /api/groups/{groupId}/lists/{listId}/copy`: `@ResponseStatus(OK)` and `@ApiResponse` 400, 401, 404 and 409. A null `sourceListId` or `itemIds` is a 400 without `errors`. |

### Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`)

| File | Tests |
|---|---|
| `CopyApiTest.java` (new) | Base class: requests, `addedWith` (all values through the API), the expected body built from the stored rows, and `snapshot` (the list and items with `xmin`). |
| `WeekListCopyTest.java` (new) | 17 unit tests: the order of checks, copied values, processing order, the duplicate rule with the unit, 9999, duplicates without ids, the response sets, and one source/target instance with no `ConcurrentModificationException`. |
| `CopyItemsTest.java` (new) | 15 tests: every column of new rows; the source unchanged; processing order; BR-06 with the unit, including Q1's "milk L, then milk PCS"; BR-13; BOUGHT; the first by `created_at, id`; 9999 exactly and above; above 9999 with no second candidate; duplicates inside the selection; raised twice. |
| `CopyItemsValidationTest.java` (new) | 26 tests: the three `itemIds` messages and their order (500 passes the check), field checks before membership and source, 19 wrong bodies without `errors`, non-numeric ids, 401. |
| `CopyItemsAccessTest.java` (new) | 14 tests: the target, the source and the items as 404s; a stale target 409; the order with two causes; the M5 kill test (Differences 2). |
| `CopyItemsLockTest.java` (new) | 6 tests: waiting for the lock; the close (`CLOSE_PROBE`) → 409; two copies → one row per item, doubled, `revision` +2; an add committed while waiting → raised; a non-member does not wait; a group deleted → 404. |
| `CopyItemsHttpTest.java` (new) | 5 tests: GET, PUT and DELETE → 405 `Allow: POST`; the exact 200 headers; the ETag after a copy; the SQL logs of a 200 and of a 409. |
| `ListApiDocsTest.java` | The copy operation's 200, 400, 401, 404 and 409, and the 200 schema `CopyItemsResponse` under `*/*`. |

### Docs
`backend/CLAUDE.md`: a new section "Copy (ADR-007 "Copy API")" with three bullets.

## Facts with sources
These are the plan's F-J, F-S, F-H and F-T, with the same URLs. Versions: Spring Boot 4.2.0, Spring Framework 7.1.0, Jackson 3.1.8, Hibernate 7.4.15.Final, pgjdbc 42.7.14, PostgreSQL 18.

- **F-J (Jackson):** `long[]` rejects `[null]` (`FAIL_ON_NULL_FOR_PRIMITIVES`, on by default in Jackson 3), as well as floats, strings, booleans, a scalar, an object and a `long` overflow. Confirmed live: all 19 bodies of `adr005_missingNullOrWrongType_400WithoutErrors` answer 400 without `errors`.
- **F-S (routing):** GET, PUT and DELETE on `.../copy` answer 405 with `Allow: POST` exactly; a non-numeric id answers 400. Confirmed live.
- **F-H1 and F-H2 (flush order):** the inserts come first, in processing order, then `update week_lists`, then `update items`. Confirmed by the SQL log test.
- **F-H4 (one instance):** a copy of a list into itself runs over the snapshot. Confirmed by the unit test and by M2, which answered 200 rather than 500.
- **F-H5 (overflow):** the open point is now closed by observation. Under M4 the log shows `org.springframework.dao.DataIntegrityViolationException: could not execute statement [ERROR: numeric field overflow ...]` (logged at WARN by `org.hibernate.orm.jdbc.error`), so the repository proxy translates Hibernate's `DataException`. The client sees the catch-all 500.
- **F-T (existing tests):** no existing test touched `/copy`.

## SQL of a copy
From `CopyItemsHttpTest.adr007_copy_sqlLog_lockSourceItemsInsertRevisionRaise`: one item created, one raised. The `users` lookup is filtered out.
1. `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = ? where l.id = ? and l.group_id = ? for update of l`
2. `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = ? where l.id = ? and l.group_id = ? and l.status = 'ARCHIVED'` (no lock)
3. `select i1_0.… from items i1_0 where i1_0.list_id=?` (source)
4. `select i1_0.… from items i1_0 where i1_0.list_id=?` (target)
5. `insert into items (…) values (…)`
6. `update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?`
7. `update items set … where id=?`

A 409 (`br12_copy409_sqlLog_noTargetItemsNoWrite`) runs only statements 1 to 3: no target items are read and nothing is written.

## Mutation results
- Each mutation was applied alone and run with `clean test` on the named class.
- Each was restored by editing it back, never by copying a file.
- Afterwards, a search for `or true`, `if (true)` and `this.getItems()` finds nothing in `list/`, and `WeekListRepository.java` has no diff.
- The final `clean verify` ran on the restored sources.

| # | Mutation | Result |
|---|---|---|
| M1 | `lockForCaller` without `for update of l` | **Killed.** `CopyItemsLockTest.br06_twoCopies…`: "Expected size: 2 but was: 4" (two rows per item). In the same run: the close race gave 500 instead of 409 (`uq_week_lists_one_active_per_group`); the group delete gave 500 instead of 404 (`items_list_id_fkey`); the add race left 2 rows instead of 1. |
| M2 | `findArchivedForCaller`: `(l.status = 'ARCHIVED' or true)` | **Killed.** `CopyItemsAccessTest.br01_activeListAsSource_404`: "expected: 404 but was: 200". |
| M3 | `findSameNameAndUnit` without the unit filter | **Killed.** `CopyItemsTest.br06_anotherUnit_newItem`: "expected: 1.00 but was: 2.00" (KG raised PCS). `br06_milkLThenMilkPcs…` and `fr19_duplicatesInSelection_anotherUnit_twoItems` failed too. |
| M4 | the 9999 check removed | **Killed.** `CopyItemsTest.br05_sumAbove9999…` and `br05_firstSameUnitItemOverflows…`: "expected: 200 but was: 500", with "numeric field overflow" in the log. |
| M5 | the item lookup over the target's items | **Killed.** `CopyItemsAccessTest.br01_onlyAnItemOfTheActiveList_404_notCopied`: "expected: 404 but was: 200". |

## Differences from the prompt and the plan
1. **The two-copies race: a waiter-chain helper.**
   - PostgreSQL queues the second waiter for a row behind the first waiter's tuple lock, so `pg_blocking_pids` of the second copy names the first copy, not the holder.
   - `awaitBlockedCount` in `CopyItemsLockTest` therefore counts the recursive chain of waiters behind the holder; it is bounded like the other waits.
   - The first version, which counted only sessions blocked directly by the holder, timed out.
2. **M5's kill test is new.**
   - The planned test (`milk` plus an item of the active list) answers 404 under M5 too, because the valid source id is then not found; only its counter-request failed.
   - So it did not show the effect. `br01_onlyAnItemOfTheActiveList_404_notCopied` sends only the active list's item: 404 with the correct code, 200 under M5.
3. **Two tests reordered to fail on the effect.**
   - `CopyItemsTest.br06_anotherUnit_newItem` first failed under M3 with a `NoSuchElementException` (an empty `created`). Its assertions are reordered so the effect comes first (the PCS item unchanged, two rows).
   - `CopyApiTest.responseIds` now asserts status 200 first, so a 500 under M4 is reported as "expected: 200 but was: 500".
4. **Test counts.** `CopyItemsAccessTest` has one more test than planned (point 2). `WeekListCopyTest` adds two cases: an item of the target is not a source item, and two new items without ids, where the first created is the candidate.
5. **ADR status.** `docs/decisions.md` is unchanged. ADR-007 still says the copy is "Planned for step 1g-3" (and ADR-008 and ADR-010 have their lines too); marking it Accepted is for your docs commit.
