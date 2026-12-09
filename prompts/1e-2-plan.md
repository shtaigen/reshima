# Step 1e-2 plan: item quantity delta and bought status

## Context
Step 1e-1 added the active list view and the item add, under the list lock. This step adds the other two item changes that any member may make (BR-07):
- `POST .../items/{itemId}/quantity {delta}`: FR-15 quantities, BR-05, BR-09.
- `PUT .../items/{itemId}/status {status}`: FR-15, IT-02, IT-03.

Both follow ADR-007 "Quantity and status (step 1e-2)" and ADR-008. Both run through the `WeekList` aggregate under the existing list lock.

Out of scope: edit and delete, the author-or-ADMIN rule (1e-3), `@Version`, ETag (1f) and the close job (1g).

**Open questions: none.** ADR-007 (2026-12-09), ADR-008 and ADR-005 decide every status, text, order, field and lock this step needs (docs commit 52f9da7).

## Files to change (main, `backend/src/main/java/io/github/shtaigen/reshima/`)

| File | Change |
|---|---|
| `list/Item.java` | Three package-private mutators, no public setters:<ul><li>`changeQuantity(BigDecimal quantity, Instant now)` sets `quantity` and `updatedAt`.</li><li>`markBought(long by, String byName, Instant now)` sets `status = BOUGHT`, `boughtBy`, `boughtByName`, `boughtAt = now` and `updatedAt`.</li><li>`markNeeded(Instant now)` sets `status = NEEDED`, clears the three `bought_*` fields, and sets `updatedAt`.</li></ul>`version` is never touched. Update the class javadoc. |
| `list/WeekList.java` | `Item changeQuantity(long itemId, BigDecimal delta, Instant now)` and `Item setStatus(long itemId, ItemStatus status, long callerId, String callerName, Instant now)`. The caller is passed as id and name, as `addItem` does, so the entity does not import `user/`. Order (ADR-007 step 2), shared by both:<ol><li>A private `findItem(itemId)` searches `items` (lazy, so read after the lock). No match → `NotFoundException`.</li><li>Status not ACTIVE → `ConflictException(LIST_ARCHIVED)`.</li><li>Then, for the delta: `quantity.add(delta)`. A result `<= 0` → `InvalidFieldException("delta", RESULT_NOT_POSITIVE)`; `> 9999` → `InvalidFieldException("delta", RESULT_TOO_LARGE)`. Otherwise `item.changeQuantity` and `revision++`. The status keeps its value and `bought_*` are untouched.</li><li>Then, for the status: the same status → return the item, nothing set. Otherwise `markBought` or `markNeeded`, and `revision++`.</li></ol> |
| `list/ItemInput.java` | New `static BigDecimal validateDelta(BigDecimal delta)`, pure Java. Checks in ADR-007 order:<ol><li>`signum() == 0` → `DELTA_ZERO` "must not be 0".</li><li>`stripTrailingZeros().scale() > QUANTITY_SCALE` → reuses `TOO_MANY_DECIMALS`.</li><li>`compareTo(QUANTITY_MAX) >= 0` → `RESULT_TOO_LARGE` "must not make the quantity more than 9999".</li><li>`compareTo(QUANTITY_MAX.negate()) <= 0` → `RESULT_NOT_POSITIVE` "must not make the quantity 0 or less".</li></ol>It then returns `delta.setScale(2, UNNECESSARY)`. This is exact after the checks, and bounded (\|delta\| < 9999), so `1.500000` or `1e2` cannot give the response a scale other than 2. `QUANTITY_MAX` and `QUANTITY_SCALE` are reused. The two `RESULT_*` constants are also used by `WeekList` for the result check, so each text exists once. |
| `list/QuantityDeltaRequest.java` (new) | `record QuantityDeltaRequest(@Nullable BigDecimal delta)` |
| `list/ItemStatusRequest.java` (new) | `record ItemStatusRequest(@Nullable ItemStatus status)` |
| `list/ListService.java` | Two `@Transactional` methods:<ul><li>`changeQuantity(CurrentUser, groupId, listId, itemId, BigDecimal delta)`: `ItemInput.validateDelta` (before any query), then `weekLists.lockForCaller(...)` or `NotFoundException`, then `list.changeQuantity(...)`, then `ItemResponse.from`.</li><li>`setStatus(...)`: the same lock, then `list.setStatus(..., caller.id(), caller.displayName(), now())`.</li></ul>`now()` is the existing `Clock` truncated to µs. No explicit flush: the commit writes. The class javadoc is extended. |
| `list/ListController.java` | Two operations, both `@ResponseStatus(OK)`, with `@ApiResponse` 400, 401, 404 and 409 from `ProblemResponses`, and no `Location`:<ul><li>`@PostMapping("/api/groups/{groupId}/lists/{listId}/items/{itemId}/quantity")`</li><li>`@PutMapping(".../items/{itemId}/status")`</li></ul>A null `delta` or `status` → `throw new BadRequestException()` (common/error), exactly as `MemberController.changeRole` handles `role`: 400 without `errors`. Neither path maps `.../items/{itemId}`, so `AddItemTest`'s `GET` on the `Location` stays 404. |
| `backend/CLAUDE.md` | Under "Lists and items", two short lines:<ul><li>Every item change goes through a `WeekList` method under `lockForCaller` (ADR-004, ADR-007).</li><li>`version` is raised only by the FR-14 edit, and never with `@Version` (ADR-008).</li></ul> |

No change to `common/`, migrations, `ProblemTexts` or `ConflictCode`: no new status or text.

## Facts checked, with sources
1. **`BigDecimal`, JDK 21** (Temurin 21.0.12.1 `lib/src.zip`, `java.base/java/math/BigDecimal.java`; upstream https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/java/math/BigDecimal.java). For `1e999999999`, `-1e999999999` and `1e-999999999`, the unscaled value is compact (`intCompact` ±1) and the scale is ∓999999999.
   - `signum()` l.2673–2676: `Long.signum(intCompact)`. Cheap.
   - `stripTrailingZeros()` l.3090–3094 calls `createAndStripZerosToMatchScale(intCompact, scale, Long.MIN_VALUE)`. At l.5237 the loop is `while (Math.abs(compactVal) >= 10L && ...)`: false for ±1, so there is no iteration and no `checkScale`. Then `valueOf(1, scale)` (l.1292–1300) is a plain constructor. `scale()` l.2689 returns the field. Cheap, no throw.
   - `compareTo` l.3128–3143: the scales differ, so the sign check runs (opposite signs return at once) and then `compareMagnitude`. At l.3158–3166, `sdiff` is a `long`, and adjusted exponents `xae = precision - scale` and `yae` are compared. They differ (10^9 vs 4, or −999999998 vs 4), so it returns before `longMultiplyPowerTen` and `bigMultiplyPowerTen` (l.3167+). Cheap, no throw.
   - `add`, javadoc l.1376–1378: "whose value is (this + augend), and whose scale is max(this.scale(), augend.scale())". With equal scales, l.5279–5281 has `sdiff == 0` → `add(xs, ys, scale1)`, and l.5271–5275 is an exact long sum (BigInteger on overflow). Two scale-2 operands give an exact scale-2 result. The quantity comes from `numeric(6,2)` with scale 2 (1e-1 report: pgjdbc `ByteConverter.numeric`), and the delta is `setScale(2)` after validation.
2. **Jackson 3.1.8**, the same sources as the 1e-1 report:
   - https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/jdk/NumberDeserializers.java: `BigDecimalDeserializer.logicalType()` returns `LogicalType.Float`. An `ID_NUMBER_INT` token goes to `_checkIntToFloatCoercion` and falls through to `p.getDecimalValue()`. `ID_STRING` goes to `_checkFromStringCoercion`, and a boolean goes to `default: handleUnexpectedToken`.
   - https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/cfg/CoercionConfigs.java: the scalar gate exempts `targetType == Float && inputShape == Integer`, and the default action is `TryConvert`. `StrictJsonTypesConfig` sets `Fail` for Float only for `String`, `EmptyString` and `Boolean`.
   - Result: `{"delta":1}` is read. `"1"`, `""` and `true` are 400, as `AddItemValidationTest` already shows for `quantity`.
   - Enums: `FAIL_ON_NUMBERS_FOR_ENUMS` plus Integer→Fail make `0` and `"0"` 400, and `"bought"` is unknown → 400, as for `role` and `unit`.
3. **PostgreSQL 18, Read Committed**, https://www.postgresql.org/docs/18/transaction-iso.html, 13.2.1, verbatim: "UPDATE, DELETE, SELECT FOR UPDATE, and SELECT FOR SHARE commands behave the same as SELECT in terms of searching for target rows: they will only find target rows that were committed as of the command start time. However, such a target row might have already been updated (or deleted or locked) by another concurrent transaction by the time it is found. In this case, the would-be updater will wait for the first updating transaction to commit or roll back (if it is still in progress). … If the first updater commits, the second updater will ignore the row if the first updater deleted it, otherwise it will attempt to apply its operation to the updated version of the row. The search condition of the command (the WHERE clause) is re-evaluated to see if the updated version of the row still matches the search condition. If so, the second updater proceeds with its operation using the updated version of the row. In the case of SELECT FOR UPDATE and SELECT FOR SHARE, this means it is the updated version of the row that is locked and returned to the client."
   - Also: "Read Committed mode starts each command with a new snapshot that includes all transactions committed up to that instant".
   - https://www.postgresql.org/docs/18/sql-update.html: "The expression can use the old values of this and other columns".
   - **Why a delta is lost without `for update of l`:** the list `select` does not block. The items load reads `1.00` while the holder's `+1` is uncommitted, and Java computes `2.00`. Hibernate's `update items set …, quantity=? … where id=?` then waits on the holder's row lock. After the commit, the `WHERE id=?` is re-checked on the new row version and still matches, so the update writes the bound constant `2.00` computed from the old read. The holder's `+1` is lost.
   - With the lock, the items are read in a new statement after the holder commits (new snapshot), so they show `2.00`.
4. **No-write proof via `xmin`**, https://www.postgresql.org/docs/18/ddl-system-columns.html: xmin is "The identity (transaction ID) of the inserting transaction for this row version. (… each update of a row creates a new row version …)". So any `UPDATE`, even to the same values, changes `xmin`.
   - A `FOR UPDATE` lock marks the row ("SELECT FOR UPDATE modifies selected rows to mark them locked", explicit-locking.html, 13.3.2), but in `xmax`, not `xmin`.
   - So the list's `xmin` stays the same under the lock alone. Tests compare `select xmin::text` of the item row and the list row before and after.
5. **Hibernate 7.4.15, no write without a change.** https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/event/internal/DefaultFlushEntityEventListener.java: `scheduleUpdate` runs only if `isUpdateNecessary(event)`, that is `!isDirtyCheckPossible() || hasDirtyProperties() || hasDirtyCollections(event)`.
   - Nothing set → no dirty property. The inverse `items` collection was only initialized, not modified. So there is no `update` for either entity.
   - Without `@DynamicUpdate` (javadoc: with it, updates "only include columns which are actually being updated"), the update is the static SQL of all updatable columns. The 1e-1 log already shows `update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?`.
   - The expected item update is `update items set bought_at=?,bought_by=?,bought_by_name=?,category=?,name=?,name_normalized=?,note=?,quantity=?,status=?,unit=?,updated_at=?,version=? where id=?`, without the `updatable = false` columns `list_id`, `added_by`, `added_by_name` and `created_at`.
   - **These statements can only be shown from a test log once the code exists.** I will run with `-Dlogging.level.org.hibernate.SQL=DEBUG` and put the log of a delta, a status change and a repeated status in the report. Plan mode does not allow a scratch run now.

## SQL touching list or item data (membership)
1. **Lock (both operations):** the existing `lockForCaller`, unchanged:
   ```sql
   select l.* from week_lists l
   join memberships m on m.group_id = l.group_id and m.user_id = :caller
   where l.id = :listId and l.group_id = :groupId
   for update of l
   ```
   **Membership is checked here.** A non-member gets no row, locks nothing and does not wait → 404.
2. **Items load:** `select … from items where list_id = ?`, lazy, after 1, only for the locked list. The item is found among these rows, so an item of another list or group is never seen.
3. **Real change only:** `update items set … where id = ?` for that item, and `update week_lists set …, revision = ? … where id = ?` for the locked list.
4. **Same status:** no statement after 2.

## Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`)
All API tests extend `ListApiTest` and use `TestJwt` users. The clock is moved (`CLOCK.set`) between the add and the change. Negative tests check the status, the STRICT body, an unchanged `state(..)` (with `xmin` where a write is the point), and that the same request with only that cause removed succeeds.

**`ListApiTest` helpers:** `changeQuantityRequest`/`changeQuantity`, `setStatusRequest`/`setStatus`, `deltaJson`, `statusJson`, `xmin(table, id)`, `setQuantity(itemId, value)` (SQL, within V1 checks), `markBoughtInSql(itemId, user, at)`.

- **`WeekListTest`** (extended, unit):
  - delta → new quantity, `updatedAt`, `revision + 1`, `version` 0;
  - result 0 or below, and above 9999 → the right message, nothing changed;
  - missing item → `NotFoundException`;
  - ARCHIVED → `LIST_ARCHIVED` before the result check and before the same-status case;
  - BOUGHT sets the three fields; NEEDED clears them;
  - the same status → nothing changed, revision unchanged;
  - a delta on BOUGHT keeps the status and `bought_*`.
- **`ChangeQuantityTest`:**
  - 200 body STRICT-equal to `itemJson(row)`, no `Location`;
  - `+1`, `-0.5` and `0.25` on `1.00`; integer token `1`; `revision + 1`; `updated_at` = the moved clock; `version` 0;
  - `-0.99` on `1.00` → `0.01`; `1` on `9998.00` → `9999.00`;
  - `9998.99` on `0.01` → `9999.00` (passes the field check);
  - the response and the row keep scale 2 whatever form the delta takes: `1e2` on `1.00` → `101.00`; `0.500` on `1.00` → `1.50`;
  - ADR-009 flow: a 409 `DUPLICATE`, then a delta on `duplicate.id`;
  - a delta on a BOUGHT item → 200, still BOUGHT, `bought_*` unchanged.
- **`ChangeQuantityValidationTest`:**
  - `0`, `0.00`, `-0` → must not be 0;
  - `0.001`, `1.005` → decimals;
  - `9999`, `1e999999999` → more than 9999; `-9999`, `-1e999999999` → 0 or less; `1e-999999999` → decimals. The exponent cases run under `assertTimeoutPreemptively(5 s)`;
  - result: `1.00` with `-1` → 0 or less; `9998.00` with `1.01` → more than 9999;
  - `"1"`, `""`, `true`, missing and `null` → 400 without `errors`;
  - a non-member with an invalid delta → 400; with a valid delta → 404.
- **`ItemStatusTest`:**
  - BOUGHT by a member who is not the author sets `bought_by`, the display name and `bought_at` (= clock µs);
  - NEEDED clears them;
  - undo (NEEDED) of a BOUGHT item while another NEEDED item with the same normalized name exists → 200, two NEEDED rows (ADR-007: undo does not apply BR-06);
  - the same status again (BOUGHT by another user after moving the clock, and NEEDED on NEEDED) → 200, and the item and list `xmin`, `updated_at`, `revision` and the first buyer are unchanged;
  - `"UNKNOWN"`, `"bought"`, `0`, `"0"`, missing and `null` → 400 without `errors`.
- **`ItemChangeAccessTest`:**
  - a non-member gets 404 for both operations;
  - a missing item id → 404; a non-numeric item id → 400;
  - an item of the group's ARCHIVED list addressed through the active list → 404, both rows unchanged;
  - an item of another group, while the caller is a member of both → 404;
  - a list of another group → 404.
  - Order: invalid delta and non-member → 400; a missing item in an ARCHIVED list → 404; ARCHIVED with an out-of-range delta → 409; ARCHIVED with the same status → 409.
- **`ItemChangeArchivedTest`:** 409 `LIST_ARCHIVED` for both operations, STRICT body, `state` and `xmin` unchanged.
- **`ItemChangeLockTest`:** `LockHolder` and `awaitBlockedBy`, every wait bounded.
  1. A delta waits on the held list, then completes after the release.
  2. Lost update: the holder locks the list, runs `update items set quantity = quantity + 1` (1.00 → 2.00) and `revision = revision + 1`, then commits. The delta `+1` → `3.00`; the row is `3.00`; revision = the holder's + 1.
  3. The holder archives the list and inserts a new ACTIVE list, then commits → 409, quantity unchanged.
  4. The holder first locks the list (`LOCK_LIST`), as the step 1e-3 delete will, then deletes the item and commits → 404 with the STRICT body, no item row, and `revision` equal to the value after the holder's commit (the request writes nothing).
  5. The holder deletes the group, then commits → 404.
  6. A non-member does not wait → 404 while the holder is still open.
  7. Status: the holder sets the item BOUGHT by another user, then commits → `PUT BOUGHT` 200 with the holder's buyer. The item `xmin` and revision equal the values after the holder's commit.
- **`ListApiDocsTest`:** the `post …/quantity` and `put …/status` operations each list exactly 200, 400, 401, 404 and 409, and every 4xx has `application/problem+json`.
- **`ListLogTest`:** a new test with a 200 delta, a 400 delta, a result-range 400, two status changes and a 409 on an archived list. The output must contain none of: the item name, the note, the distinctive delta texts, `BOUGHT`, `NEEDED`, `LIST_ARCHIVED`.

All 276 existing tests stay green and unchanged.

## Mutations (scratch run, one at a time, files restored and checked by SHA-256)
| # | Mutation | Must fail |
|---|---|---|
| M1 | `lockForCaller`: `(m.user_id = :caller or true)` | non-member tests for delta and status in `ItemChangeAccessTest`; `ItemChangeLockTest` 6 |
| M2 | Item lookup outside the locked list: in `ListService`, before the `WeekList` call, add `entityManager.find(Item.class, itemId)` to `list.getItems()` | the other-list item and other-group item tests (200 and the foreign row changed) |
| M3 | `changeQuantity` status check `&& false` | `ItemChangeArchivedTest` (delta), the order test (409 → 400), `WeekListTest`, `ItemChangeLockTest` 3 |
| M4 | `setStatus` status check `&& false` | `ItemChangeArchivedTest` (status), the archived-same-status order test, `WeekListTest` |
| M5 | Same-status case removed | `ItemStatusTest` same-status tests (`xmin`, `revision`, first buyer), `ItemChangeLockTest` 7, `WeekListTest` |
| M6 | `for update of l` removed | `ItemChangeLockTest` 2 (2.00 instead of 3.00) and 3 (500 on `uq_week_lists_one_active_per_group` instead of 409) |

## Verification
- Run `.\mvnw.cmd -B verify` in `backend/` (Docker running). Expected: 276 existing tests plus the new ones, all green.
- Run `.\mvnw.cmd -B test -Dtest=ItemChangeLockTest,ItemStatusTest -Dlogging.level.org.hibernate.SQL=DEBUG` for the emitted SQL of a delta, a status change and a repeated status.
- Mutations M1–M6 as in the table.
- Report in `prompts/1e-2-report.md`:
  - files created and changed;
  - facts with sources;
  - the SQL log;
  - test counts;
  - mutation results;
  - differences from the prompt. Expected: `setStatus` takes `callerId` and `callerName` rather than `CurrentUser`; the SQL is shown from the log only after the code exists.
- No commit, no push.
