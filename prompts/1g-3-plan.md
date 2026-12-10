# Step 1g-3 plan: copy items from an archived week (ADR-007 "Copy API")

## Context
FR-19 is the last backend piece of the history screen. The user selects items of an ARCHIVED week, or the client sends all its NEEDED items. They are copied into the ACTIVE list, and each one goes through BR-06: a matching NEEDED item with the same unit is raised, otherwise the copy is a new NEEDED item.

ADR-007 "Copy API" (commit 82b8727) specifies the endpoint, the order of errors, the transaction and the mutations, together with ADR-008 (one `revision + 1` per copy) and ADR-010 (the ETag covers the copy).

This plan implements exactly that. There is no schema change, no "not bought" mode on the server and no group settings (those are step 1g-4).

The plan review questions are answered in commit 5cf7367 (ADR-007 Copy API):
- **Q1:** the unit is part of the match.
- **Q2:** the M5 form is accepted.

No open questions remain.

## Files

### Main (`backend/src/main/java/io/github/shtaigen/reshima/list/`)

| File | Change |
|---|---|
| `CopyItemsRequest.java` (new) | `public record CopyItemsRequest(@Nullable Long sourceListId, long @Nullable [] itemIds)`. Javadoc: why `long[]` (F-J). |
| `CopyItemsResponse.java` (new) | `public record CopyItemsResponse(List<ItemResponse> created, List<ItemResponse> increased)`. |
| `CopiedItems.java` (new, package-private) | `record CopiedItems(List<Item> created, List<Item> increased)`. Returned by the aggregate; entities never leave the service. |
| `ItemInput.java` | `validateItemIds(long[] ids)`: the three checks in ADR order, one `InvalidFieldException("itemIds", …)`. Constants `ITEM_IDS_MAX = 500`, `ITEM_IDS_EMPTY = "must not be empty"`, `ITEM_IDS_TOO_MANY = "must contain at most 500 ids"`, `ITEM_IDS_REPEATED = "must not repeat an id"`. Returns a `Set<Long>` (the repeat check builds it anyway). |
| `NewItem.java` | New factory `static NewItem copiedFrom(Item stored)` (see "How a new item is built"). |
| `WeekList.java` | New `CopiedItems copyItems(WeekList source, Set<Long> itemIds, long callerId, String callerName, Instant now)`; `FIRST_ADDED` gets `nullsLast` on the id (see below); javadoc. |
| `ListService.java` | New `@Transactional copyItems(CurrentUser caller, long groupId, long listId, long sourceListId, long[] itemIds)`. |
| `ListController.java` | New `@PostMapping("/api/groups/{groupId}/lists/{listId}/copy")` with `@ResponseStatus(OK)` and `@ApiResponse` 400/401/404/409 from `ProblemResponses`. A null `sourceListId` or `itemIds` → `BadRequestException` (400 without `errors`, like `delta`). |

### Docs
`backend/CLAUDE.md`: a new section "Copy (ADR-007 "Copy API")" with three bullets.
- `POST .../lists/{listId}/copy` is `lockForCaller` on the target, then `findArchivedForCaller` on the source without a lock, then `WeekList.copyItems`. Never `addItem` in a loop.
- One `revision + 1` per copy (ADR-008).
- The source items are copied into a snapshot before the loop.

### Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`)
`CopyApiTest` (abstract base), `CopyItemsTest`, `CopyItemsValidationTest`, `CopyItemsAccessTest`, `CopyItemsLockTest`, `CopyItemsHttpTest`, `WeekListCopyTest` (unit tests) and an extension of `ListApiDocsTest`. Details are under "Tests".

No other file changes. No existing test changes except `ListApiDocsTest` (F-T).

## Design

### Controller
```java
@PostMapping("/api/groups/{groupId}/lists/{listId}/copy")
@ResponseStatus(HttpStatus.OK)
@ApiResponse 400, 401, 404, 409 (ProblemResponses, as the add)
CopyItemsResponse copyItems(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                            @PathVariable long listId, @RequestBody CopyItemsRequest request) {
    Long sourceListId = request.sourceListId();
    long[] itemIds = request.itemIds();
    if (sourceListId == null || itemIds == null) throw new BadRequestException();
    return listService.copyItems(user, groupId, listId, sourceListId, itemIds);
}
```
Arguments resolve in parameter order. So a non-numeric `groupId` or `listId` is a 400 before the body is read, and a body Jackson cannot read is a 400 before any service code runs (ADR order: Jackson and ids, then the field checks).

### Service, one transaction (ADR-007 Copy API steps)
```java
Set<Long> ids = ItemInput.validateItemIds(itemIds);                                    // 400 errors itemIds
WeekList target = weekLists.lockForCaller(listId, groupId, caller.id()).orElseThrow(NotFoundException::new);   // step 1
WeekList source = weekLists.findArchivedForCaller(sourceListId, groupId, caller.id()).orElseThrow(NotFoundException::new); // step 2
CopiedItems copied = target.copyItems(source, ids, caller.id(), caller.displayName(), now());                  // step 3
weekLists.flush();                                                                       // step 4: ids of new items, writes
return new CopyItemsResponse(map(copied.created()), map(copied.increased()));
```
No logs. Errors come only from `NotFoundException`, `ConflictException(LIST_ARCHIVED)`, `InvalidFieldException` and `BadRequestException` through the existing advice.

### `WeekList.copyItems` (the aggregate, plain unit tests)
In this order. Nothing changes in memory before every check has passed.
1. **Select from the source.** Build a map `id → Item` of `source.getItems()` (lazy load, a new statement). Each id of `itemIds` must be in it, else `NotFoundException`. The selected items go into a new `ArrayList`, sorted by `created_at, id`.
   - The loop runs over this snapshot, never over `source.items` (F-H5): if source and target were one instance, iterating `items` while adding would throw `ConcurrentModificationException`.
   - Correct code never has one instance, because the ACTIVE list's id is no row in `findArchivedForCaller`. Under the mutation `(… or true)` it does, and the snapshot makes that mutation answer 200, as the prompt expects. Without the snapshot it would be a 500.
2. **Target status.** Not ACTIVE → `ConflictException(LIST_ARCHIVED)`. The target items are not read before this, so a 409 reads no `items` of the target.
3. **For each selected item, in order.**
   - `String normalized = ItemName.normalize(src.getName())`.
   - `Optional<Item> dup = findSameNameAndUnit(normalized, src.getUnit())`: a new private method that filters NEEDED items with the same `name_normalized` **and** the same `unit`, then takes `min(FIRST_ADDED)` (ADR-007 Copy API, 5cf7367, Q1). The add keeps its own `findDuplicate` unchanged; its 409 `duplicate` stays as it is.
   - Raise when `dup` is present and `sum = dup.getQuantity().add(src.getQuantity())` is `<= ItemInput.QUANTITY_MAX`. Above 9999 no further candidate is tried: the copy is a new item.
     - Then `dup.changeQuantity(sum, now)` (existing method: `quantity`, `updated_at`; `version` unchanged).
     - The item goes to `increased` unless it is already in `created`.
   - Otherwise `new Item(this, NewItem.copiedFrom(src), callerId, callerName, now)`, `items.add(item)`, and the item goes to `created`.
   - Both values have scale 2, so the sum is exact with scale 2.
4. `revision++` once. The selection is never empty, so a copy always changes something.
5. Return `new CopiedItems(List.copyOf(created), List.copyOf(increased))`.
   - `created` and `increased` are `LinkedHashSet<Item>`. `Item` has no `equals`, so the sets compare identity.
   - Insertion order is processing order. Each active item is in the response at most once, in its final state, and `created` wins.

**New items have no id until the flush.** Duplicates inside the selection (the second "Milk" finds the first copy) compare items whose ids are null, and an existing item may share `created_at = now` (tests run on a fixed clock). So `FIRST_ADDED` becomes:
```java
Comparator.comparing(Item::getCreatedAt).thenComparing(Item::getId, Comparator.nullsLast(Comparator.naturalOrder()))
```
- New items sort after existing ones with the same `created_at`. Their ids, assigned later at the flush, are higher, and they are inserted in list order (F-H1), so this order matches the stored order.
- Two new items tie. `Stream.min` keeps the first element it meets on a tie (`BinaryOperator.minBy`), which is the first one created.
- `addItem` and the other paths only ever see loaded items with ids, so nothing changes for them.

### How a new item is built (prompt scope 4)
`NewItem.copiedFrom(Item stored)` returns `new NewItem(stored.getName(), ItemName.normalize(stored.getName()), stored.getQuantity(), stored.getUnit(), stored.getCategory(), stored.getNote())`.
- Then the existing constructor `Item(WeekList, NewItem, addedBy, addedByName, now)` does the rest: NEEDED, `bought_*` null, author = the caller, `created_at` = `updated_at` = now, `version` 0.
- So one constructor sets IT-01's invariants for both paths.
- `ItemInput.validate` stays the only path for input from a request. `copiedFrom` takes only a stored `Item`, whose values passed BR-04 and BR-05 when they were written and still satisfy the V1 checks.
- `NewItem`'s javadoc says so: "after validation, or copied from a stored item (ADR-007 Copy API: not validated again)".

## Facts checked in source (versions from `pom.xml`: Boot 4.2.0 → Spring Framework 7.1.0, Jackson 3.1.8, Hibernate 7.4.15.Final, pgjdbc 42.7.14, PostgreSQL 18)

### F-J: Jackson 3.1.8, `List<Long>` versus `long[]`, with `StrictJsonTypesConfig` and `accept-float-as-int: false`
Source base: `https://github.com/FasterXML/jackson-databind/blob/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/`

| Input | `List<Long>` | `long[]` |
|---|---|---|
| `[null]` | **a Java null element, no error** | 400: `FAIL_ON_NULL_FOR_PRIMITIVES` is on by default in Jackson 3 |
| `[1.5]`, `[1e2]`, `[1.0]` | 400 | 400 |
| `["1"]` | 400 (our `Integer`/`String` = Fail) | 400 (same rule) |
| `[true]` | 400 (an unexpected token) | 400 |
| `1` (no array) | 400 (`ACCEPT_SINGLE_VALUE_AS_ARRAY` off) | 400 |
| `{}` | 400 | 400 |
| `[]` | an empty list | `long[0]` |
| `null`, missing | null component | null component |
| `[9223372036854775808]` | 400 (`InputCoercionException` from jackson-core) | 400 |

Where each row comes from:
- `[null]` with `long[]`: `deser/jdk/PrimitiveArrayDeserializers.java` `LongDeser.deserialize` L724-759 calls `StdDeserializer._verifyNullForPrimitive` L1739-1750. The default is `DeserializationFeature.java` L161; Boot changes it only with `spring.jackson.use-jackson2-defaults` (`JacksonAutoConfiguration` v4.2.0 L502-508), which we do not set.
- `[null]` with `List<Long>`: `deser/jdk/CollectionDeserializer.java` `_deserializeFromArray` L373-424, and `NumberDeserializers.java` L164-173 (a wrapper's null value is null).
- Floats: `StdDeserializer._parseLong` and `_parseLongPrimitive` (L986-1039, L908-970) call `_checkFloatToIntCoercion` (L1581-1592). `cfg/CoercionConfigs.java` L200-206 gives `ACCEPT_FLOAT_AS_INT ? TryConvert : Fail`, and our `application.yml` sets it false.
- Strings: `_checkFromStringCoercion` L1545-1579.
- A scalar instead of an array: `handleNonArray`, `PrimitiveArrayDeserializers` L207-226 and `CollectionDeserializer` L432-441. `ACCEPT_SINGLE_VALUE_AS_ARRAY` is false by default (`DeserializationFeature` L385).
- `null` and a missing property: `SettableBeanProperty` L560-564, `PropertyValueBuffer._findMissing` L264-314.
- Every one of these exceptions becomes `HttpMessageNotReadableException` (spring-framework v7.1.0 `AbstractJacksonHttpMessageConverter` L367-368), which is a 400 without `errors` through our advice.

**Decision: `long[]`.** Jackson rejects every bad element. The only checks of our own are a null `sourceListId` or `itemIds`, in the controller. With `List<Long>` a null element would get through and unbox into an NPE (a 500), and would need a check of its own. The test `[null]` → 400 pins `FAIL_ON_NULL_FOR_PRIMITIVES`: if `use-jackson2-defaults` were ever turned on, `[null]` would become 0 and that test would fail.

`sourceListId` is a `Long` like `version` in the edit, so floats, strings and booleans are a 400 from Jackson.

### F-S: Spring Framework 7.1.0 routing
Sources are in the local `spring-webmvc-7.1.0-sources.jar`, the same as `https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/RequestMappingInfoHandlerMapping.java`.
- **No clash.** `/api/groups/{groupId}/lists/{listId}/copy` has a literal fourth segment after `lists/{listId}`. The existing patterns are `/lists/active`, `/lists/archived`, `/lists/{listId}`, `/lists/{listId}/items` and `/lists/{listId}/items/{itemId}…`, and none matches a path ending in `/copy`.
- **405 and `Allow`.** For `GET`, `PUT` and `DELETE` only the copy mapping matches the URL, so `handleNoMatch` (L245-271) builds `PartialMatchHelper.getAllowedMethods()` (L375-383) from the declared methods only. That is `{POST}`, so it throws `HttpRequestMethodNotSupportedException`, and our advice answers 405 with `Allow: POST` exactly and the fixed body.
  - `OPTIONS` is handled separately (L259-263) and is not tested.
  - Same mechanism as step 1g-2 F3 (`Allow: GET`).
- **Non-numeric ids.** A non-numeric `{groupId}` or `{listId}` gives `MethodArgumentTypeMismatchException` → 400 (step 1g-2 F2, same advice).

### F-H: Hibernate 7.4.15.Final
Source base: `https://github.com/hibernate/hibernate-orm/blob/7.4.15/hibernate-core/src/main/java/org/hibernate/`

1. **Inserts first, in list order.** Inside a transaction, `IDENTITY` inserts are not delayed (`event/internal/AbstractSaveEventListener.java` L140-144). The flush's `prepareEntityFlushes` cascades `PERSIST_ON_FLUSH` over `T.items` in list order (`event/internal/AbstractFlushingEventListener.java` L81-91 and L120-133; `engine/internal/Cascade.java` L574-611), and each insert runs at once (`engine/spi/ActionQueue.java` L260-266). So every new item is inserted in processing order before any `UPDATE`.
2. **Then the updates, in the order the entities entered the persistence context.** That order comes from `EntityEntryContext` L132-147. `order_updates` is off (`ActionQueue.sortActions` L775-783), so there is no sorting. Executed per `ActionQueue` L110-225. T was loaded first, so `update week_lists` comes before `update items`, as observed at step 1e-2.
3. **The unchanged source writes nothing.** No changed property means no action (`event/internal/DefaultFlushEntityEventListener.java` L211-231, L422-426). Adding to the inverse `items` does not dirty an unversioned `WeekList` (L449-453).
4. **Two `WeekList` instances, and the same-row case.** The locked target and the unlocked source are separate managed instances; their items load lazily, each in its own statement. If the source statement returned the target's row, Hibernate would return the already managed instance without re-reading it (`sql/results/graph/entity/internal/EntityInitializerImpl.java` L1350-1364). Then `S.items` and `T.items` are one `PersistentBag`, whose iterator is fail-fast (`collection/spi/AbstractPersistentCollection.java` L932-953, `PersistentBag.java` L436-444). Hence the snapshot.
5. **`numeric(6,2)` overflow.** "If the number of digits to the left of the decimal point exceeds the declared precision minus the declared scale, an error is raised" (https://www.postgresql.org/docs/18/datatype-numeric.html), with SQLSTATE 22003 (https://www.postgresql.org/docs/18/errcodes-appendix.html). Hibernate maps class 22 to `DataException` (`exception/internal/SQLStateConversionDelegate.java` L81-84). Spring maps that to `DataIntegrityViolationException` (`HibernateExceptionTranslator` v7.1.0 L101-111, L169-171). Our catch-all answers 500 "An unexpected error occurred."
   - It happens at the raised item's `UPDATE` inside `weekLists.flush()`.
   - The mutation test uses 9999 + 1 = 10000.00, the overflow the prompt names. 9999 + 0.5 would instead break `ck_items_quantity_range` (SQLSTATE 23514), also a 500.
   - Not read in source: whether the repository proxy translates the exception, or whether Hibernate's raw `DataException` arrives. Either way the result is the catch-all 500, and the mutation run will show the class in the log.

### F-T: existing tests
- No test in `backend/src` mentions `copy` (searched case-insensitively for `/copy` and `copy`).
- No `revision` expectation involves a copy.
- No test requests any method on `.../lists/{listId}/copy`.
- **Result:** no existing test changes its expected result. `ListApiDocsTest` gets one more `assertResponses` line and a schema test (planned).

## SQL of the copy, in order (as the SQL log test will see it)
Before these: `select u1_0.… from users u1_0 where u1_0.firebase_uid=?` (`CurrentUser`).
1. `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = ? where l.id = ? and l.group_id = ? for update of l` (target)
2. `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = ? where l.id = ? and l.group_id = ? and l.status = 'ARCHIVED'` (source)
3. `select i1_0.… from items i1_0 where i1_0.list_id=?` (source items)
4. `select i1_0.… from items i1_0 where i1_0.list_id=?` (target items; only after the status check, so not on 409)
5. `insert into items (…) values (…)`, once per created item, in processing order
6. `update week_lists set … revision=? … where id=?` (once)
7. `update items set … where id=?`, once per raised item, in persistence-context order (loaded order)

On errors: a 404 for the target stops after 1; a 404 for the source after 2; a 404 for an item after 3; a 409 after 3. Statements 4 and later never run on an error. A test in `CopyItemsHttpTest` pins 1 to 6 for a copy with one created item and one raised item, filtered as in step 1g-2 (every statement except the `users` lookup).

## Tests (ADR-016)
- All API tests extend `DataApiTest`, through `ListApiTest` and `HistoryApiTest`.
- Tokens come from `TestJwt`. Time comes only from `CLOCK`.
- Source weeks come from the real close (`closeAt(group, FIRST_CLOSE)`). Items, quantities, units and statuses are set through the API before the close.
- The archived week of another group is made the same way.
- **SQL only in the lock tests**: the holder's lock, an add done by the holder, and a group delete. An API request cannot be paused inside its transaction (the same reason as in `WeeklyCloseLockTest`).
- No other state needs SQL. Equal `created_at` comes from a fixed clock; `created_at` against id order comes from moving `CLOCK` back between adds; several NEEDED duplicates come from `onDuplicate: ADD_SEPARATE`.
- Every negative case asserts four things: the status; the full body (STRICT); the target list unchanged (`revision`, `xmin` of the list row and of each item row); and a passing counter-request that differs only by the cause.

**`CopyApiTest` (base).** Provides:
- `copyPath`, `copyRequest(user, group, list, json)`, `copyJson(Object sourceListId, Object itemIds)` (raw JSON values allowed);
- `responseJson(List<Long> created, List<Long> increased)`, built from the stored rows with `itemJson`;
- `snapshot(listId)` (revision, list `xmin`, item rows with `xmin`) for "nothing written";
- `archivedWith(Owner, items…)`.

**`WeekListCopyTest` (unit, `ReflectionTestUtils` as in `WeekListTest`)**
- The order of checks: an unknown id → `NotFoundException` before `LIST_ARCHIVED`; an archived target with valid ids → `LIST_ARCHIVED`; nothing changed in either case.
- The duplicate rule: same unit raises; another unit creates; an earlier item in another unit does not hide a later one in the same unit; a sum of exactly 9999 raises; a sum above 9999 creates, and no second candidate is tried; BOUGHT is not a duplicate; the first NEEDED with the same name and unit by `created_at, id` is the candidate.
- Duplicates inside the selection, with null ids (the `nullsLast` comparator, no NPE).
- `created` wins over `increased`; `increased` holds an item once.
- `revision + 1` once.
- The same instance as source and target: no `ConcurrentModificationException` (snapshot).

**`CopyItemsTest` (happy paths, BR-06, BR-13, BR-05, IT-01, FR-19)**
- `fr19_neededAndBought_intoEmptyList_allCreated_everyColumn_revisionPlusOneOnce`
  - Three source items with notes, categories, units, and one BOUGHT.
  - Every column of the new rows: author = caller, `added_by_name` = the caller's name, NEEDED, `bought_*` null, `version` 0, `created_at` = `updated_at` = now, `name_normalized` = `ItemName.normalize(name)`, `note`, `category`, `unit`, `quantity`.
  - `revision` +1 for three items. The copier is a second member, so the author is visibly not the source's author.
- `fr19_sourceWeekUnchanged`: `state` of the source rows (with `xmin`) is equal before and after.
- `fr19_processingOrderBySourceCreatedAtId_notRequestOrder`: the `created_at` order differs from the id order, `itemIds` is reversed, and the response arrays come in source order.
- `br06_sameNameSameUnit_raised_updatedAtNow_versionUnchanged_inIncreased`.
- `br13_normalizationOnlyMatch_raised`: case, niqqud and spaces.
- `br06_anotherUnit_newItem`.
- `br06_milkLThenMilkPcs_copyMilkPcs_pcsItemRaised` (Q1, 5cf7367): the active list has "Milk" L and then "Milk" PCS, added with `ADD_SEPARATE`. Copying "Milk" PCS raises the PCS item; the L item is unchanged (`xmin`).
- `br06_boughtActiveItem_notDuplicate_newItem`.
- `br06_severalNeededDuplicates_firstByCreatedAtId_raised`: both in the same unit, added with `ADD_SEPARATE`, the clock moved back for the second.
- `br05_sumExactly9999_raised` and `br05_sumAbove9999_newItem_existingQuantityUnchanged`.
- `br05_firstSameUnitItemOverflows_newItem_secondNotTried` (5cf7367): two PCS items; the first by `created_at, id` holds 9999, the second holds 1. The copy is a new item and both existing items are unchanged.
- `fr19_duplicatesInSelection_sameUnit_oneCreatedWithFinalQuantity` (two archived weeks are not needed: one week can have "Milk" twice through `ADD_SEPARATE`) and `fr19_duplicatesInSelection_anotherUnit_twoItems`.
- `fr19_activeItemRaisedByTwoSourceItems_onceInIncreased_finalQuantity`.

**`CopyItemsValidationTest` (400 and 401)**
- `itemIds` empty, 501 ids and a repeated id → `invalid("itemIds", …)`. Counter-requests: 500 distinct unknown ids → 404 (the field check passed), and the same ids without the repeat → 200.
- Two causes for the order of checks:
  - empty + a non-member → 400;
  - 501 ids including a repeat → "at most 500";
  - a repeat + a missing source → 400.
- 400 without `errors` (`BAD_REQUEST`):
  - `sourceListId` missing or null; `itemIds` missing or null;
  - `[null]`, `[1.5]`, `[1e2]`, `["1"]`, `[true]`, `1`, `{}`;
  - `sourceListId` `"5"` and `1.5`;
  - `[9223372036854775808]`.
  Each with a valid counter-request → 200.
- Non-numeric `groupId` and `listId` → 400.
- No token → 401 (`ApiTest` 401 body).
- Each asserts that the target is unchanged.

**`CopyItemsAccessTest` (404 and 409, BR-01, BR-12)**
- **Target:** a non-member, a missing group, and a target list of another group (the caller is a member of both) → 404. Counter-case: a member → 200.
- **Stale target:** the target is an archived week (the id from before the close) → 409 `LIST_ARCHIVED`; the counter-case is the new active id → 200.
- **Source:** the active list's id, a missing id, and an archived week of another group (member of both) → 404.
- **Items:** an item of another week of the same group, an item of another group, and a missing id → 404. In each case the other ids are valid and nothing is written in any list.
- **Order with two causes:**
  - field check + non-member → 400;
  - a missing source + an archived target → 404;
  - a foreign item + an archived target → 404;
  - a missing target + a missing source → 404.
  The 404 bodies are identical; the SQL log test proves which statement ended the request.

**`CopyItemsLockTest` (ADR-007 concurrency; `LockHolder`, `pg_blocking_pids`, `CLOSE_PROBE`, every wait bounded)**
- `adr007_copyWaitsForTheListLock_thenCompletes`.
- `br12_copyWaitedForWeeklyClose_409_nothingWrittenInEitherList`.
  - The group has week 1 archived at `FIRST_CLOSE`. The close of week 2 at `SECOND_CLOSE` runs in the background and is paused by `CLOSE_PROBE` after step 2.
  - The copy into week 2 waits for the close's backend → 409.
  - Week 2, the new week 3 and week 1 have no new items; week 1 is unchanged.
- `br06_twoCopiesOfSameSelection_oneRowPerItem_quantitiesDoubled_revisionPlusTwo`.
  - The holder locks the target. Copy A runs on `submit`; copy B runs on `runInBackground`, because `submit`'s pool has one thread.
  - Both are awaited as blocked by the holder: a local bounded helper polls until `pg_blocking_pids` shows 2 sessions.
  - The holder rolls back. They then run one after the other on the list lock.
  - Result: one row per item, quantities doubled, `revision` +2. One response is all `created`, the other all `increased`; which is which is not asserted.
- `br06_copyWaitedForAddOfSameNameAndUnit_raisesThatItem`. The holder locks the list and inserts NEEDED "Milk" PCS with `revision + 1`, as `ListLockTest` does.
- `br01_nonMemberCopy_doesNotWait_404`: the holder stays open.
- `br03_groupDeletedWhileCopyWaits_404`.

**`CopyItemsHttpTest`**
- `GET`, `PUT` and `DELETE` on `.../copy` → 405, `Allow: POST`, `METHOD_NOT_ALLOWED` body.
- The 200 headers are pinned (Spring Security's defaults, no `ETag`).
- `adr010_afterCopy_pollWithPreviousEtag_200NewBodyNewEtag`: the ETag `W/"<id>-<rev+1>"`.
- The SQL log of a copy (statements 1 to 6 above).
- The SQL log of a 409, which shows no target-items statement.

**`ListApiDocsTest`**
- `assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/copy", "post", "200", "400", "401", "404", "409")`.
- `nfr08_copy_200Schema`: `content['*/*'].schema.$ref` ends with `/CopyItemsResponse` (as for the history's 200s).

## Mutations (ADR-016; only the lines ADR-007 "Copy API" lists)
- Each mutation is run alone, with the named test class.
- Each mutated file is restored **by editing it back**.
- `./mvnw clean` runs before the next mutation run and before the final `verify`.
- A mutation is killed only by the test that checks its effect.

| # | Mutation | Expected kill |
|---|---|---|
| M1 | `lockForCaller` without `for update of l` | `CopyItemsLockTest.br06_twoCopies…`: two rows per item, not one. Both read empty target items, then wait only at the insert's foreign key check. |
| M2 | `findArchivedForCaller`: `(l.status = 'ARCHIVED' or true)` | `CopyItemsAccessTest` "the active list's id as the source → 404" gets 200: the snapshot copies the list into itself and raises each item. |
| M3 | `findSameNameAndUnit`: the unit filter removed | `CopyItemsTest.br06_anotherUnit_newItem`: the `KG` item raises the `PCS` item. |
| M4 | `copyItems`: 9999 check removed | `CopyItemsTest.br05_sumAbove9999…`: 500 from the `numeric(6,2)` overflow (F-H5), instead of 200. |
| M5 | `copyItems`: the item lookup over the target's items, not the source's | `CopyItemsAccessTest` "item of another week of the same group → 404" gets 200 (an item of the active list is "copied"). |

M2 also runs the history test of step 1g-2 (`ArchivedWeekTest.br01_activeList_404…`), which it kills too. The copy test is the one named for the kill.

**M5's exact form** (accepted as Q2, 5cf7367). The lookup map is built from `this.getItems()` instead of `source.getItems()`. The test selects an item of the active list as a source item and expects 404; under M5 it gets 200.

## Answered questions (ADR-007 Copy API, commit 5cf7367)
- **Q1, answer (B).** The candidate is the first NEEDED item by `created_at, id` with the same `name_normalized` **and** the same `unit`. If the sum with it is above 9999, the copy is a new item; no further candidate is tried. The add's 409 `duplicate` is unchanged.
  - Implemented by `WeekList.findSameNameAndUnit`.
  - Pinned by `br06_milkLThenMilkPcs_copyMilkPcs_pcsItemRaised` and `br05_firstSameUnitItemOverflows_newItem_secondNotTried`, and by the matching unit tests.
- **Q2, answer:** M5 is the lookup over the target's items, as above.

## After approval
I implement the plan and run `.\mvnw.cmd -B clean verify` in `backend/`. Then I do the mutations as above and write `prompts/1g-3-report.md`: files, facts with sources, the SQL, test and mutation results, and differences. Nothing is committed or pushed.
