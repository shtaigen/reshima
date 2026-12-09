# Step 1e-3 report: item edit with version and delete, author or ADMIN

Date: 2026-12-09.

**Plan revisions:**
- **Revision 1:** no open questions.
- **Revision 2:** three changes at your review, all implemented:
  - mutation M3b;
  - demotion and removal through the API in `ItemEditLockTest`, with a bounded no-wait check and `pg_blocking_pids`;
  - fact F11 (unknown properties), with sources.

Nothing was committed or pushed. I did not write `prompts/1e-3-plan.md`.

## Result
- **Build:** `.\mvnw.cmd -B clean verify` in `backend/` gives **BUILD SUCCESS: 389 tests, 0 failures, 0 errors.**
  - That is the 323 from 1e-2, unchanged in behaviour except the 405 test, plus 66 new.
  - The final run was on the restored tree, after the mutations.
- **Mutations (ADR-016):** **9 of 9 killed**, each by the test that checks its effect (table below).
  - Every restore was checked by SHA-256 against the original bytes.
  - `src/main` contains no `isAuthor = true`, `lockRoleForCaller` or `lockedRole`, and `for update of l` is still there.
- **`Allow` on `GET …/items/{itemId}`:** `PUT, DELETE`.

## Files created
Main code (`backend/src/main/java/io/github/shtaigen/reshima/list/`):

| File | Purpose |
|---|---|
| `EditItemRequest` | `record (@Nullable String name, @Nullable Unit unit, @Nullable Category category, @Nullable String note, @Nullable Long version)` |
| `ItemEdit` | `record (name, nameNormalized, unit, category, @Nullable note)`: the edit after validation |

Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`):

| File | Tests | Covers |
|---|---|---|
| `WeekListEditDeleteTest` (unit) | 17 | <ul><li>Edit and delete by the author, an ADMIN, a MEMBER non-author (403, nothing changed), and with `added_by` null.</li><li>Stale version, lower and higher.</li><li>Same values; a case-only change; each field alone is a change.</li><li>BOUGHT item: status, `bought_*` and quantity kept.</li><li>The order 404 → 403 → `LIST_ARCHIVED` → `STALE_VERSION`, for the edit and the delete.</li><li>A stale version with the same values → 409.</li></ul> |
| `EditItemTest` | 10 | <ul><li>All four fields: STRICT body equal to the row, no `Location`, `name_normalized`, `version` 1, `updated_at` = the moved clock, `created_at` kept, `revision + 1`.</li><li>Each field alone.</li><li>Note cleared by null, by a missing field and by `"   "`.</li><li>A `quantity` in the body is ignored.</li><li>BOUGHT item.</li><li>BR-06 not applied.</li><li>Same values, including a name differing only in surrounding whitespace: `xmin` of item and list, row, `revision` unchanged.</li><li>Stale `0, 2, -1, Long.MAX_VALUE` → 409, nothing written; the current version → 200.</li><li>Stale with the same values → 409.</li><li>The edited item appears in the active list as returned.</li></ul> |
| `EditItemValidationTest` | 8 | <ul><li>Name and note messages; a name error comes before a note error; 100 emoji code points are valid.</li><li>`unit`, `category`, `version` missing or null.</li><li>Unknown, lower-case and numeric enum values.</li><li>`version` as `1.5`, `1.0`, `"1"`, `"0"`, `""`, `" "`, `true`, `false`, `[0]`, `{}`.</li><li>An empty body, `{` and `{}`.</li><li>A non-member with an invalid body → 400; with a valid body → 404.</li></ul>Every case checks `state`, both `xmin`, and that the valid edit then gives 200. |
| `DeleteItemTest` | 5 | <ul><li>204 with no body and no content type; the row is gone; `revision + 1`; another item unchanged (row and `xmin`).</li><li>A BOUGHT item.</li><li>A repeated delete → 404, `revision` and list `xmin` unchanged.</li><li>A deleted item is not in the list, and an edit of it → 404.</li><li>A body on DELETE is ignored.</li></ul> |
| `ItemEditAccessTest` | 15 | <ul><li>BR-07: MEMBER non-author → 403, then the author passes and an ADMIN passes; `added_by` null; a MEMBER promoted to ADMIN passes.</li><li>BR-01: non-member, missing id, non-numeric ids, another list's item, another group's item, another group's list.</li><li>Order: a missing item in an ARCHIVED list → 404; a MEMBER non-author on an ARCHIVED list → 403 while the author gets 409; the author with a stale version on an ARCHIVED list → `LIST_ARCHIVED`, then with the list ACTIVE → `STALE_VERSION`; an invalid body from a non-member → 400.</li></ul>Each refusal runs both operations and checks `state`, item `xmin` and list `xmin`, then the passing variant. |
| `ItemEditLockTest` | 10 | The lock tests of the plan. Demotion and removal each run for the edit and for the delete. |

`ListLogTest` gained 1 test.

## Files changed
| File | Change |
|---|---|
| `common/error/ConflictCode.java` | `STALE_VERSION` |
| `common/error/ProblemTexts.java` | `STALE_VERSION` text "The item has changed since it was loaded." and its `forConflict` case |
| `list/WeekList.java` | `orphanRemoval = true` on `items`; `editItem`, `deleteItem` and private `findItemFor` (404, then BR-07 403); javadoc |
| `list/Item.java` | Package-private `hasEditableValues(ItemEdit)` and `edit(ItemEdit, now)`; javadoc |
| `list/ItemInput.java` | The name and note checks moved unchanged into private `validName` and `validNote`, used by `validate` (same order) and by the new `validateEdit` |
| `list/WeekListRepository.java` | `Optional<String> findCallerRole(groupId, caller)` (native) |
| `list/ListService.java` | `ADMIN_ROLE`; `editItem`, `deleteItem` (both `@Transactional`, flush inside); private `isAdmin` (step 2) |
| `list/ListController.java` | `PUT` and `DELETE …/items/{itemId}`: 200 and 204; responses 400, 401, 403, 404, 409; a null `unit`, `category` or `version` → `BadRequestException` |
| `backend/CLAUDE.md` | Three lines under "Lists and items" |
| test `ListApiTest.java` | `STALE_VERSION` and `METHOD_NOT_ALLOWED` bodies; `addedItemBy`; edit and delete request helpers; `editFields`, `editJson`, `sameValuesJson`; `version`, `itemRow` |
| test `AddItemTest.java` | `adr007_getOnTheLocation_404` → `adr007_getOnTheLocation_405`: STRICT body, `application/problem+json`, `Allow` = {PUT, DELETE} compared as a set |
| test `ListApiDocsTest.java`, `ListLogTest.java` | Extended |

`ApiExceptionHandler`, `ProblemResponses`, `StrictJsonTypesConfig`, `DataApiTest` and `LockHolder` are unchanged.

**The 403 path:** `ForbiddenException`. `ApiExceptionHandler.handleApi` logs the fixed line
`403: group role does not allow the operation` at INFO, with no ids or values. `ListLogTest` checks that it appears
exactly once. 409 is not logged.

## Facts, with sources (checked at the plan)
F1–F11 are in the plan, with their URLs. In short:

| # | Fact | Source |
|---|---|---|
| F1 | Read Committed: "it is the updated version of the row that is locked and returned"; "it does not see effects of those commands on other rows in the database" | https://www.postgresql.org/docs/18/transaction-iso.html |
| F2 | EvalPlanQual: for relations not locked, "we want to use the same rows from these relations that were joined to the locked rows" | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| F3 | `ExecLockRows`: `TUPLE_LOCK_FLAG_FIND_LAST_VERSION`; recheck only `if (tmfd.traversed)`; non-locked rows are fetched only for an EPQ recheck; `TM_Deleted` → "don't return it" | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c |
| F3a | The same fact as 1c (`prompts/1c-plan.md` l.19), 1d (`prompts/1d-report.md` l.64–65) and 1e-1 | — |
| F4, F5 | `orphanRemoval` → `DELETE_ORPHAN` + `REMOVE` (`BinderHelper.aggregateCascadeTypes`). At flush, `PERSIST_ON_FLUSH` with `deleteOrphans()` = true → `Cascade.deleteOrphans` → `eventSource.delete`. Deletes run last | Jakarta `OneToMany.java`; Hibernate 7.4.15 `BinderHelper`, `CascadeStyles`, `CascadingActions`, `Cascade`, `AbstractFlushingEventListener` |
| F6 | No dirty property → no update | Hibernate 7.4.15 `DefaultFlushEntityEventListener` |
| F7 | 405: `HttpRequestMethodNotSupportedException(method, allowedMethods)`, `Allow` joined by ", " | Spring 7.1.0 `RequestMappingInfoHandlerMapping`, `HttpRequestMethodNotSupportedException` |
| F8, F9 | `Long` is `LogicalType.Integer`; per-type coercion (String, EmptyString, Boolean → `Fail`) is checked first; Float → Integer is `Fail` with `ACCEPT_FLOAT_AS_INT` off; `null` → null for the wrapper | Jackson 3.1.8 `NumberDeserializers`, `StdDeserializer`, `CoercionConfigs` |
| F10 | hibernate-core 7.4.15.Final, jackson-databind 3.1.8, spring-webmvc 7.1.0 (Spring Boot 4.2.0) | `pom.xml`, `~/.m2` |
| F11 | `FAIL_ON_UNKNOWN_PROPERTIES(false)`, "disabled by default as of Jackson 3.0". Boot and Spring do not turn it on; neither does our configuration | Jackson 3.1.8 `DeserializationFeature`; Boot 4.2.0 `JacksonAutoConfiguration`, `JacksonHttpMessageConvertersConfiguration`; Spring 7.1.0 `AbstractJacksonHttpMessageConverter` |

**Confirmed at implementation:**
- F5, the delete through orphan removal: the log below shows `delete from items where id=?`. `CollectionEntry.getOrphans`
  was not read; the log is the proof.
- F7: the observed header is `Allow: PUT, DELETE`.
- F11: `EditItemTest.fr14_quantityInTheBody_ignored` passes.

## Emitted SQL
From `.\mvnw.cmd -B test "-Dtest=EditItemTest#fr14_allFourFieldsChanged*+adr008_sameValues*,DeleteItemTest#fr16_deleteByAuthor*" -Dlogging.level.org.hibernate.SQL=DEBUG`.
Each request starts with the `users` lookup of `CurrentUser`. The lock statement is logged over several lines; its
first line is shown.

```
-- edit, all four fields (EditItemTest.fr14_allFourFieldsChanged_…)
select l.* from week_lists l  join memberships m … for update of l          -- step 1
select m.role from memberships m where m.group_id = ? and m.user_id = ?        -- step 2
select i1_0.list_id,i1_0.id,…,i1_0.version from items i1_0 where i1_0.list_id=?
update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?
update items set bought_at=?,bought_by=?,bought_by_name=?,category=?,name=?,name_normalized=?,note=?,
                 quantity=?,status=?,unit=?,updated_at=?,version=? where id=?

-- same-values edit (EditItemTest.adr008_sameValues_…, twice): no update at all
select l.* from week_lists l  join memberships m … for update of l
select m.role from memberships m where m.group_id = ? and m.user_id = ?
select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?

-- delete (DeleteItemTest.fr16_deleteByAuthor_…)
select l.* from week_lists l  join memberships m … for update of l
select m.role from memberships m where m.group_id = ? and m.user_id = ?
select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?
update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?
delete from items where id=?
```

- The item update lists every updatable column. So under the list lock the edit writes the current quantity; without
  the lock it would write a stale one (M6).
- The role is read before the items load. The items load lazily, on the first access in `WeekList`.

## SQL that touches list, item or membership data (where membership is checked)
1. **Lock:** `lockForCaller`, unchanged. Membership is checked in the join.
2. **Role read again:** the new statement, after the lock. No row → 404.
3. **Items load:** only for the locked list. The item is found among these rows.
4. **`update week_lists`, `update items`, `delete from items`:** only the locked list and that item, and only on a
   real change.

`list/` imports nothing from `group/`; the tests use `group.Role` only for test data.

## Mutations (ADR-016)
The scratch script `mutate1e3.ps1`:
- each mutation is literal replacements with an expected match count;
- only the named test classes run, with `clean test`;
- the original bytes are restored and checked by SHA-256.

The two lock-test helpers (`ItemEditAccessTest.assertRefused`, `ItemEditLockTest.roleChangeWhileWaiting`) use soft
assertions, so a failure reports both the wrong status and the written row.

| # | Mutation | Failed tests | Effect |
|---|---|---|---|
| M1 | Author check always true | `ItemEditAccessTest`: 5 BR-07 and order tests. `WeekListEditDeleteTest`: 6 | MEMBER non-author: edit 200 with a new item `xmin`, delete 204 with the row gone, `state` changed. On an archived list: 409 instead of 403. Unit: no `ForbiddenException` |
| M2 | ADMIN flag always `true` | `ItemEditAccessTest`: the same 5. `ItemEditLockTest`: both demotion tests | Edit 200 with the row written; delete 204 with the row gone. Demotion race: edit 200, row `milk/PCS/OTHER/v0` → `Oat milk/L/DAIRY_EGGS/v1`, new `xmin`, `revision` 3 |
| M3 | Role read before `lockForCaller` | `ItemEditLockTest`: demotion ×2, removal ×2 | Demotion: edit 200 with the row changed, delete 204 with the row gone. Removal: edit 200 and delete 204 instead of 404 |
| M3b | Role from the locking statement (`select m.role from week_lists l join memberships m … for update of l`, then `findById`) | `ItemEditLockTest`: demotion ×2, removal ×2 | The same as M3: edit 200 with `name` "Oat milk", `version` 1, item `xmin` 776 → 779, `revision` 2 → 3; delete 204 with the row gone. The holder had updated `l`, so EvalPlanQual rechecked it and still returned the `memberships` row as of the statement's start (ADMIN). This is the live proof of F2/F3 |
| M4 | Version check removed | `EditItemTest`: 2. `ItemEditLockTest.br14_editAfterAnEdit…`. `WeekListEditDeleteTest`: 2 | 200 instead of 409. The edit-edit race overwrote the holder's name |
| M5 | Same-values case removed | `EditItemTest.adr008_sameValues…` (item `xmin` 822 → 823). `WeekListEditDeleteTest.adr008_sameValues…` (`updatedAt`, `version`, `revision` changed) | A same-values edit wrote and raised `version` and `revision` |
| M6 | `for update of l` removed | `ItemEditLockTest`: all 10 | **Lost delta:** body and row `1.00` instead of `2.00`. **Edit-edit:** 200, the holder's name overwritten. **After a delete, group deleted, archived:** 500 instead of 404 or 409. **Delete after an edit:** `revision` 2 instead of 3 (the stale entity wrote its old revision). **Demotion and removal:** 200 or 204 (the request waits only at its own `UPDATE`, after it has read the role) |
| M7 | Status check in `editItem` removed | `ItemEditAccessTest`: 2 order tests. `ItemEditLockTest.br12…`. `WeekListEditDeleteTest`: edit order | Archived list: edit 200 with the row written, or `STALE_VERSION` instead of `LIST_ARCHIVED` |
| M8 | Status check in `deleteItem` removed | `ItemEditAccessTest`: 2 order tests. `ItemEditLockTest.br12…`. `WeekListEditDeleteTest`: delete order | Archived list: 204 with the row gone, instead of 409 |

In the demotion and removal tests, in every run (unmutated and M2, M3, M3b):
- Mom's `PUT …/members/{dad}/role` returned 200, and `DELETE …/members/{dad}` returned 204, within 5 s while Dad's
  request waited;
- `pg_blocking_pids` of Dad's session was exactly `{holder}`.

This confirms ADR-007: a role change does not take the list lock.

## Differences from the plan or prompt, and notes
1. **`ListService.editItem` signature.** It takes `unit`, `category` and `version` as non-null arguments (checked
   by the controller) and the request, instead of the request alone. The nullness is then explicit in the types.
2. **Soft assertions** in `assertRefused` and `roleChangeWhileWaiting`, added after the first mutation run.
   - That run killed every mutation, but it stopped at the status assertion, so the changed row was not visible.
   - On the unmutated tree the tests check the same things as before.
3. **The mutation script failed twice before it ran:**
   - a PowerShell parse error;
   - a Maven stderr warning under `ErrorActionPreference = Stop`.

   Neither run executed a test. The second one had applied M1 and restored it; I checked that the file was restored.
   One rerun with `-Only` skipped everything (the list arrived as one string). I noticed it from the identical
   timings and fixed it.

   The final table is from one full run with `clean test`, followed by `clean verify`.
4. **Measuring the `Allow` header.** I read it with a temporary test class (`ScratchAllowHeaderTest`). I deleted
   it and ran `mvnw clean` afterwards.
5. **Tests added beyond the plan's list:**
   - 100 code points are a valid name;
   - numeric and `"0"` enum values;
   - more wrong `version` shapes;
   - an empty or unreadable body;
   - a MEMBER promoted to ADMIN;
   - a DELETE with a body;
   - the edited item in the active list;
   - the admin delete on an archived list.
6. **`docs/decisions.md` was not changed.** The status lines still say "Planned" for 1e-3 (ADR-004, ADR-005,
   ADR-007, ADR-008). They are left for your docs commit.
7. **Warnings** are unchanged from 1e-2 (Mockito self-attaching; springdoc docs on by default).
