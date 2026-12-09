# Step 1e-2 report: item quantity delta and bought status

Date: 2026-12-09.

**Plan revisions:**
- **Revision 1:** no open questions.
- **Revision 2:** three tests added at your review, all implemented:
  - `ItemChangeLockTest` 4: the holder locks the list before the delete.
  - `ChangeQuantityTest`: scale 2 for the deltas `1e2` and `0.500`.
  - `ItemStatusTest`: undo next to a NEEDED item with the same name.

Nothing was committed or pushed. I did not write `prompts/1e-2-plan.md`.

## Result
- **Build:** `.\mvnw.cmd -B clean verify` in `backend/` gives **BUILD SUCCESS: 323 tests, 0 failures, 0 errors.**
  - That is 276 from 1e-1 (unchanged in behaviour) plus 47 new.
  - The final run was on the restored tree, after the mutations.
- **Mutations (ADR-016):** **6 of 6 killed**, each by the test that checks its effect (table below).
  - Every restore was checked by SHA-256 against the original bytes.
  - `src/main` contains no `or true`, `&& false`, `foreign(` or `PersistenceContext`.
- **ERROR lines in the test log:** three, the same planned 500s as in 1e-1.

## Files created
Main code (`backend/src/main/java/io/github/shtaigen/reshima/list/`):

| File | Purpose |
|---|---|
| `QuantityDeltaRequest` | `record (@Nullable BigDecimal delta)` |
| `ItemStatusRequest` | `record (@Nullable ItemStatus status)` |

Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`):

| File | Tests | Covers |
|---|---|---|
| `ChangeQuantityTest` | 6 | <ul><li>STRICT body equal to the row, scale 2 in the body text and the row, `updated_at` = the clock (µs), `created_at` and `version` unchanged, `revision + 1`, no `Location`.</li><li>Deltas `1`, `1.0`, `-0.5`, `0.25`; the boundaries `0.01` and `9999.00` (`9998.99` on `0.01`).</li><li>`1e2` → `101.00` and `0.500` → `1.50`.</li><li>Another member changes the author's item (BR-07).</li><li>The ADR-009 flow: a 409 `DUPLICATE`, then a delta on `duplicate.id`.</li><li>A delta on a BOUGHT item keeps BOUGHT and `bought_*`.</li></ul> |
| `ChangeQuantityValidationTest` | 7 | <ul><li>`0`, `0.00`, `-0`, `0e5`; `0.001`, `1.005`, `-0.001`; `±9999`, `9999.00`.</li><li>`±1e999999999` and `1e-999999999` under `assertTimeoutPreemptively(5 s)`.</li><li>Result checks: `9998.99`, `-1`, `-1.01` on `1.00`; `1.01` on `9998.00`.</li><li>`"1"`, `""`, `" "`, `true`, missing, `null` and an empty body → 400 without `errors`.</li><li>A non-member gets 400 for an invalid delta, then 404 for a valid one.</li></ul>Every case checks `state`, the item and list `xmin`, and that the fixed request gives 200. |
| `ItemStatusTest` | 6 | <ul><li>BOUGHT by a non-author sets the three fields; NEEDED clears them.</li><li>Undo next to a NEEDED item with the same name → two NEEDED rows.</li><li>BOUGHT again by another user, later → nothing written (`xmin` of the item and the list, `state`, the first buyer kept); NEEDED again → the same.</li><li>`"UNKNOWN"`, `"bought"`, `0`, `"0"`, `true`, missing, `null` and an empty body → 400 without `errors`.</li></ul> |
| `ItemChangeAccessTest` | 9 | <ul><li>A non-member gets 404, then 200 once a member.</li><li>A missing item id → 404.</li><li>Non-numeric group, list or item id → 400.</li><li>An item of the group's archived list through the active list → 404.</li><li>An item of another group, and a list of another group, while a member of both → 404.</li><li>Order: a missing item in an archived list → 404; archived with an out-of-range delta → 409; archived with the same status → 409.</li></ul>Each 404 runs both operations and checks every involved group's `state`. |
| `ItemChangeArchivedTest` | 3 | Delta, BOUGHT and undo on an archived list → STRICT 409, `state` and `xmin` unchanged; with the list ACTIVE again → 200 |
| `ItemChangeLockTest` | 7 | The seven lock tests of the plan |

`WeekListTest` gained 8 unit tests, and `ListLogTest` 1.

## Files changed
| File | Change |
|---|---|
| `list/Item.java` | Package-private `changeQuantity`, `markBought`, `markNeeded`; javadoc |
| `list/WeekList.java` | `changeQuantity(itemId, delta, now)`, `setStatus(itemId, status, callerId, callerName, now)`, private `findItem`; javadoc |
| `list/ItemInput.java` | `validateDelta` and the constants `DELTA_ZERO`, `RESULT_TOO_LARGE`, `RESULT_NOT_POSITIVE`. `TOO_MANY_DECIMALS`, `QUANTITY_MAX` and `QUANTITY_SCALE` are reused |
| `list/ListService.java` | `changeQuantity` and `setStatus` (`@Transactional`); javadoc |
| `list/ListController.java` | `POST …/items/{itemId}/quantity` and `PUT …/items/{itemId}/status`: 200; 400, 401, 404, 409; a null field → `BadRequestException` |
| `backend/CLAUDE.md` | Two lines under "Lists and items" |
| test `list/ListApiTest.java` | Request helpers, `addedItem`, `deltaJson`, `statusJson`, `setQuantity`, `markBoughtInSql`, `xmin`, `quantity` |
| test `list/WeekListTest.java`, `ListApiDocsTest.java`, `ListLogTest.java` | Extended (see above) |
| test `support/LockHolder.java` | `queryString(sql, args)`, so `ItemChangeLockTest` 7 reads the holder's own `xmin` inside its transaction |

## Facts, with sources (checked at the plan)
| Fact | Source |
|---|---|
| `signum()` = `Long.signum(intCompact)` (l.2673). `stripTrailingZeros()` → `createAndStripZerosToMatchScale(intCompact, scale, Long.MIN_VALUE)` (l.3094), whose loop `while (Math.abs(compactVal) >= 10L && …)` (l.5237) never runs for ±1; `valueOf(1, scale)` is a constructor (l.1292). `compareTo` → `compareMagnitude`: `long sdiff`, adjusted exponents `xae`/`yae` compared and returned (l.3158–3166) before `longMultiplyPowerTen`/`bigMultiplyPowerTen`. **Cheap, no throw** for `1e999999999`, `-1e999999999`, `1e-999999999` | JDK 21 (Temurin 21.0.12.1) `lib/src.zip`, `java.base/java/math/BigDecimal.java`; upstream https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/java/math/BigDecimal.java |
| `add`: "whose value is (this + augend), and whose scale is max(this.scale(), augend.scale())" (l.1376). With equal scales, `sdiff == 0` → `add(xs, ys, scale1)` (l.5280), an exact long sum with BigInteger on overflow (l.5271). Both operands have scale 2, so the result is exact with scale 2 | same |
| `BigDecimalDeserializer.logicalType()` = `Float`. `ID_NUMBER_INT` → `_checkIntToFloatCoercion`, then falls through to `getDecimalValue()`. `ID_STRING` → `_checkFromStringCoercion`. A boolean → `default: handleUnexpectedToken` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/jdk/NumberDeserializers.java |
| The scalar gate exempts `targetType == Float && inputShape == Integer`; the default action is `TryConvert`. `StrictJsonTypesConfig` fails only String, EmptyString and Boolean into Float. Confirmed: `{"delta":1}` → 200; `"1"`, `""`, `" "`, `true` → 400 | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/cfg/CoercionConfigs.java ; tests |
| Read Committed, verbatim: "…the would-be updater will wait for the first updating transaction to commit or roll back… If the first updater commits, the second updater will ignore the row if the first updater deleted it, otherwise it will attempt to apply its operation to the updated version of the row. The search condition of the command (the WHERE clause) is re-evaluated to see if the updated version of the row still matches the search condition. If so, the second updater proceeds with its operation using the updated version of the row." Also: "Read Committed mode starts each command with a new snapshot that includes all transactions committed up to that instant" | https://www.postgresql.org/docs/18/transaction-iso.html (13.2.1) |
| xmin: "The identity (transaction ID) of the inserting transaction for this row version. (A row version is an individual state of a row; each update of a row creates a new row version for the same logical row.)" | https://www.postgresql.org/docs/18/ddl-system-columns.html |
| "SELECT FOR UPDATE modifies selected rows to mark them locked". The mark is in `xmax`; the tests show that the list's `xmin` is unchanged after a locking request that writes nothing | https://www.postgresql.org/docs/18/explicit-locking.html (13.3.2); `ItemStatusTest`, `ItemChangeArchivedTest` |
| An update is scheduled only if `isUpdateNecessary(event)`: `!isDirtyCheckPossible() \|\| hasDirtyProperties() \|\| hasDirtyCollections(event)` | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/event/internal/DefaultFlushEntityEventListener.java |
| `@DynamicUpdate`: updates "only include columns which are actually being updated". Without it, the log shows all updatable columns | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/annotations/DynamicUpdate.java ; log below |

**Why a delta is lost without `for update of l`** (the effect M6 shows):
1. The list `select` takes no lock and does not wait.
2. The items load reads `1.00`, because the holder's `+1` is not committed yet.
3. Java computes `2.00`.
4. Hibernate's `update` with the bound constant `2.00` waits on the holder's row lock. After the commit, `WHERE id=?` is re-checked on the new version, still matches, and `2.00` is written. The holder's `+1` is lost.

With the lock, the items are read in a new statement after the commit, so they show `2.00` and the result is `3.00`.

## Emitted SQL
From `.\mvnw.cmd -B test "-Dtest=ChangeQuantityTest#br07*,ItemStatusTest#adr008_boughtAgain*" -Dlogging.level.org.hibernate.SQL=DEBUG`. Each request starts with the `users` lookup of `CurrentUser`.

```
-- delta +2 (ChangeQuantityTest.br07_anotherMember_changesTheAuthorsItem)
10:02:31.502 select l.* from week_lists l
             join memberships m on m.group_id = l.group_id and m.user_id = ?
             where l.id = ? and l.group_id = ?
             for update of l
10:02:31.505 select i1_0.list_id,i1_0.id,…,i1_0.version from items i1_0 where i1_0.list_id=?
10:02:31.508 update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?
10:02:31.510 update items set bought_at=?,bought_by=?,bought_by_name=?,category=?,name=?,name_normalized=?,note=?,
             quantity=?,status=?,unit=?,updated_at=?,version=? where id=?

-- PUT BOUGHT (ItemStatusTest.adr008_boughtAgain_…, the first PUT)
10:02:31.713 select l.* from week_lists l join memberships m … for update of l
10:02:31.716 select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?
10:02:31.717 update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?
10:02:31.720 update items set bought_at=?,bought_by=?,bought_by_name=?,category=?,name=?,name_normalized=?,note=?,
             quantity=?,status=?,unit=?,updated_at=?,version=? where id=?

-- PUT BOUGHT again by another user (same test): lock and items load, no update at all
10:02:31.743 select l.* from week_lists l join memberships m … for update of l
10:02:31.746 select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?
```

- The item update lists every updatable column (no `@DynamicUpdate`) and leaves out the `updatable = false` columns: `list_id`, `added_by`, `added_by_name`, `created_at`.
- Hibernate flushes the `week_lists` update before the `items` update (the list entered the persistence context first).
- A repeated status emits no statement after the items load. The tests prove this with `xmin`.

## SQL that touches list or item data (where membership is checked)
1. **Lock:** `lockForCaller`, unchanged. Membership is checked in the `join memberships m … m.user_id = :caller`, the group in `l.group_id = :groupId`.
2. **Items load:** only for the locked list. The item is found among these rows (`WeekList.findItem`), so an item of another list or group is never seen.
3. **`update week_lists` and `update items`:** only the locked list and that item, and only on a real change.

`list/` still imports nothing from `group/`.

## Mutations (ADR-016)
Method: scratch script `mutate1e2.ps1`.
- Each regex replacement must match exactly once.
- Only the named test classes run.
- The original bytes are restored, `LastWriteTime` is reset, and the SHA-256 is checked. All six checks passed.

| # | Mutation | Failed tests | Effect |
|---|---|---|---|
| M1 | `lockForCaller`: `(m.user_id = :caller or true)` | `ItemChangeAccessTest.br01_nonMember_…`; `ChangeQuantityValidationTest.adr007_nonMember…`; `ItemChangeLockTest.br01_nonMember_doesNotWait…`, `adr008_bought…` | <ul><li>200 instead of 404: the outsider changed the item.</li><li>The outsider's request waited on the holder ("did not complete within 10 s").</li><li>With two members the join returns two rows → 500, so the add itself failed.</li></ul> |
| M2 | Item lookup outside the locked list: `EntityManager.find(Item.class, itemId)` added to `list.getItems()` before the call | `ItemChangeAccessTest.br01_itemOfAnotherGroup_…`, `br01_itemOfAnotherListOfTheGroup_…` | 200 instead of 404: another group's item, and the archived list's item, were changed through the active list |
| M3 | `changeQuantity` status check `&& false` | `ItemChangeArchivedTest.br12_delta…`; `ItemChangeAccessTest.adr007_order_missingItemInArchivedList…` (200) and `…archivedAndOutOfRangeResult…` (400 instead of 409); `ItemChangeLockTest.br12_…` (200); `WeekListTest.br12_…` | The delta was applied to an archived list, and the result check came first |
| M4 | `setStatus` status check `&& false` | `ItemChangeArchivedTest.br12_bought…`, `br12_undo…`; `ItemChangeAccessTest.adr007_order_archivedAndSameStatus…`; `WeekListTest.br12_…` | 200 instead of 409 on an archived list |
| M5 | Same-status case removed | `ItemStatusTest.adr008_boughtAgain…` (`boughtAt` changed: the second user became the buyer), `adr008_neededAgain…` (`updatedAt` changed); `ItemChangeLockTest.adr008_bought…` (`bought_by` was the requester's id 5, not the holder's buyer 6); `WeekListTest.adr008_sameStatus…` (`updatedAt` and revision changed) | A repeated PUT wrote, overwrote the first buyer and raised `revision` |
| M6 | `for update of l` removed | `ItemChangeLockTest`: the five tests that need the lock | <ul><li>**Lost update:** body and row `2.00` instead of `3.00`.</li><li>**Archive race:** 500 on `uq_week_lists_one_active_per_group` (the stale entity wrote `ACTIVE` back).</li><li>**Item deleted, group deleted:** 500 `ObjectOptimisticLockingFailureException` (row count 0).</li><li>**Two BOUGHT:** the request overwrote the holder's buyer.</li></ul> |

M6 confirms that the lock is not only for ordering:
- Without it, a race becomes a 500 or a silently lost change.
- The request still waits, but only at its own `UPDATE` (against the holder's row locks), after it has read the stale items.

## Differences from the plan or prompt, and notes
1. **`setStatus` takes `callerId` and `callerName`.** The prompt said `setStatus(itemId, status, caller, now)`. The entity takes the caller as id and name, as `addItem` does, so `WeekList` does not import `user/`.
2. **The SQL was not shown from a log before the plan.** No item update existed yet, and plan mode allows no scratch run. The plan stated the expected statements; the log above confirms them exactly.
3. **`LockHolder.queryString` added.** `ItemChangeLockTest` 7 compares the item's and the list's `xmin` with the holder's own transaction id, read inside the holder. Existing users of `LockHolder` are unchanged.
4. **Where the order tests are.** "Invalid delta and non-member → 400" is in `ChangeQuantityValidationTest.adr007_nonMemberInvalidDelta_400_validDelta404`, not in `ItemChangeAccessTest`.
5. **Tests added beyond the plan's list:**
   - `0e5`, `-0.001`, `9999.00`, `-1.01`;
   - a blank string, an empty body and a boolean `status`;
   - non-numeric group and list ids on the new paths;
   - undo on an archived list.
6. **Order of the two updates.** Hibernate updates `week_lists` before `items`. Under the list lock this does not matter: no other writer holds either row.
7. **`docs/decisions.md` was not changed.** The status lines still say "Planned" for 1e-2 (ADR-004 step 1e-2 bullet, ADR-007, ADR-008). They are left for your docs commit.
8. Warnings are unchanged from 1e-1 (Mockito self-attaching; springdoc docs on by default).
