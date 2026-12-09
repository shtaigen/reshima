# Step 1e-3 plan: item edit with version and delete, author or ADMIN

Prompt: `prompts/1e-3-edit-delete.md`. Its last line: "End of prompt: step 1e-3, item edit with version and delete, author or ADMIN."

## Context
FR-14 (edit) and FR-16 (delete) are the last item changes of the active list. The specification is fixed in
ADR-007 "Edit and delete (step 1e-3)", ADR-005 "Item edit" and ADR-008 (commit 048771d). This step implements
them as `WeekList` methods under the existing list lock. The service reads the caller's role again in a new
statement after the lock, so a demotion or removal that commits while the request waits is not missed. BR-07
(author or ADMIN) lives in the aggregate and has plain unit tests. Out of scope: `@Version`, the group lock,
ETag (1f), the weekly close job (1g). The delta and status behaviour of 1e-2 does not change.

## Plan revisions
- **Revision 2 (your review):**
  1. Mutation M3b added: the role comes from the locking statement itself. M3 stays.
  2. `ItemEditLockTest` 5 and 6 now demote and remove through the API, called by a second ADMIN. Each call must
     finish within a bounded time while the item change waits, and `pg_blocking_pids` must show only the holder. The
     holder also updates the list row, so the EvalPlanQual path really runs.
  3. Fact F11 added, with sources: unknown properties are ignored. This also corrects revision 1, which gave
     Spring Boot as the reason; the reason is Jackson 3's default.

## Open questions
None. Every status, text, order, field and lock this step needs is decided in ADR-004, ADR-005, ADR-007 or
ADR-008. The plan does not depend on any choice outside them.

## Files to change (main code, `backend/src/main/java/io/github/shtaigen/reshima/`)

| File | Change |
|---|---|
| `common/error/ConflictCode.java` | Add `STALE_VERSION` (BR-14), with javadoc "checked after `LIST_ARCHIVED`". |
| `common/error/ProblemTexts.java` | Add `STALE_VERSION = "The item has changed since it was loaded."` (ADR-005) and a `forConflict` case for it. |
| `list/WeekList.java` | **Mapping:** `@OneToMany(mappedBy = "list", cascade = CascadeType.PERSIST, orphanRemoval = true)` (see F5).<br>**`Item editItem(long itemId, ItemEdit values, long version, long callerId, boolean callerIsAdmin, Instant now)`**, checks in this order:<br>1. `findItem` → 404.<br>2. Neither author (`addedBy != null && addedBy == callerId`) nor `callerIsAdmin` → `ForbiddenException`.<br>3. Status not ACTIVE → 409 `LIST_ARCHIVED`.<br>4. `version != item.getVersion()` → 409 `STALE_VERSION`.<br>5. `item.hasEditableValues(values)` → return the item unchanged.<br>6. Otherwise `item.edit(values, now)` and `revision++`.<br>**`void deleteItem(long itemId, long callerId, boolean callerIsAdmin)`:** the same checks 1–3, then `items.remove(item)` and `revision++`.<br>Steps 1 and 2 go in one private helper, `findItemFor(itemId, callerId, callerIsAdmin)`, used by both methods. `WeekList` runs no queries. |
| `list/Item.java` | **Package-private, no public setters:**<br>• `boolean hasEditableValues(ItemEdit v)`: `name.equals`, `unit ==`, `category ==`, `Objects.equals(note, v.note())`. It compares the stored values; the name is already stripped and is compared exactly, so a case change counts as a change.<br>• `void edit(ItemEdit v, Instant now)`: sets name, `nameNormalized`, unit, category, note, `updatedAt = now`, `version++`. Quantity, status and `bought_*` are not touched. |
| `list/ItemEdit.java` (new) | `record ItemEdit(String name, String nameNormalized, Unit unit, Category category, @Nullable String note)`: the edit's values after validation. |
| `list/EditItemRequest.java` (new) | `record EditItemRequest(@Nullable String name, @Nullable Unit unit, @Nullable Category category, @Nullable String note, @Nullable Long version)`. Unknown properties such as `quantity` are ignored: Jackson 3 turns `FAIL_ON_UNKNOWN_PROPERTIES` off by default, and nothing in Boot, Spring or our configuration turns it on (F11). A test checks it as well. |
| `list/ItemInput.java` | Move the existing name and note checks, unchanged, into private `validName(rawName)` and `validNote(rawNote)`. `validate(...)` calls them in the same order: name, quantity, note.<br>New `static ItemEdit validateEdit(rawName, Unit, Category, rawNote)` calls `validName`, then `validNote`, then `ItemName.normalize`. The rules exist only once. |
| `list/WeekListRepository.java` | New native query `Optional<String> findCallerRole(groupId, caller)`: `select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller`. It returns `String` because `list/` must not import `group.Role` (backend/CLAUDE.md, ADR-004). Same shape as `MembershipRepository.findCallerRole`. Javadoc gives the reason for step 2 (F1–F3). |
| `list/ListService.java` | Constant `ADMIN_ROLE = "ADMIN"` (V1 `ck_memberships_role`).<br>**`editItem(CurrentUser, groupId, listId, itemId, EditItemRequest)`**, `@Transactional`:<br>1. `ItemInput.validateEdit` (400).<br>2. `lockForCaller` (404).<br>3. `findCallerRole` (404).<br>4. `list.editItem(..., ADMIN_ROLE.equals(role), now())`.<br>5. `weekLists.flush()`, so the write's SQL is inside the method, as in the add.<br>Returns `ItemResponse`.<br>**`deleteItem(CurrentUser, groupId, listId, itemId)`:** steps 2 and 3, then `list.deleteItem(...)`, then flush.<br>The role is always read again, also when the caller is the author (ADR-007). |
| `list/ListController.java` | **`PUT /api/groups/{groupId}/lists/{listId}/items/{itemId}`:** `@ResponseStatus(OK)`. Throws `BadRequestException` if `unit`, `category` or `version` is null (400 without `errors`, like `delta`). Calls the service. Returns `ItemResponse` with no `Location`.<br>**`DELETE`, same path:** `@ResponseStatus(NO_CONTENT)`, `void`.<br>Both list `@ApiResponse` 400, 401, 403, 404 and 409 with the `ProblemResponses` constants. |
| `backend/CLAUDE.md` | "Lists and items":<br>• BR-07 lives in `WeekList`. The service passes the caller's id and whether the role is ADMIN.<br>• After `lockForCaller`, the role is read again in a new statement (`WeekListRepository.findCallerRole`). Never use the role from the lock statement or a read before it.<br>• No group lock for item changes (ADR-007 edit and delete).<br>• Item delete goes through `WeekList.deleteItem` (orphan removal). Never `deleteById`. |

`ApiExceptionHandler`, `ProblemResponses` and `StrictJsonTypesConfig` do not change. 403 uses the existing
`ForbiddenException` path: `handleApi` logs the fixed line `403: group role does not allow the operation` at INFO,
with no ids or input values, and returns the fixed 403 body. 409 is not logged.

### `version` type and strict JSON (scope 3)
`version` is `java.lang.Long`:
- **Why a wrapper:** a missing or null field must be detectable, so that it is 400 (ADR-007). For the wrapper,
  `ID_NULL` returns `getNullValue` = null (F8).
- **Why `Long`:** the column is `bigint`.

How each wrong input fails:
- **`"1"`, `""`, `true`:** `LongDeserializer` is `LogicalType.Integer` (F8). `StrictJsonTypesConfig` sets String,
  EmptyString and Boolean → `Fail` for `LogicalType.Integer`, and `findCoercion` checks the per-type configuration
  first (F9). So all three are 400 without `errors`.
- **`1.5` (and `1.0`):** `_checkFloatToIntCoercion` asks for `(Integer, Float)`. The configuration sets no Float
  entry for Integer, so the legacy branch applies: `ACCEPT_FLOAT_AS_INT` disabled (`application.yml`
  `accept-float-as-int: false`) → `Fail` (F9).

Tests confirm each case.

## SQL that touches list, item or membership data

| # | Statement | Where membership is checked |
|---|---|---|
| 1 | `select ... from users where firebase_uid = ?` (`CurrentUser`, existing) | — |
| 2 | `lockForCaller`: `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = :caller where l.id = :listId and l.group_id = :groupId for update of l`. Unchanged. | In the join. No row → 404. A non-member locks nothing and does not wait. |
| 3 | **New:** `select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller` | Step 2. A new statement with a new snapshot, after the lock. No row → 404. The decision uses this role. |
| 4 | `select ... from items i1_0 where i1_0.list_id = ?` (lazy load) | Only the locked list. The item is found among these rows, so an item of another list or group gives 404. |
| 5 | Edit: `update week_lists set closed_at=?,closes_at=?,revision=? ,status=? where id=?` and `update items set bought_at=?,…,version=? where id=?` (all updatable columns, no `@DynamicUpdate`) | Only the locked list and that item. Only on a real change: the same values emit no `update` (F6). |
| 6 | Delete: `update week_lists set … where id=?` then `delete from items where id=?` | The same. The order follows `performExecutions`: deletes run last (F5). |

All in one transaction. `list/` still imports nothing from `group/`.

## Facts checked (sources)

| # | Fact | Source |
|---|---|---|
| F1 | Read Committed, quoted: "In the case of `SELECT FOR UPDATE` … it is the updated version of the row that is locked and returned to the client." And: "it can see the effects of concurrent updating commands on the same rows it is trying to update, but it does not see effects of those commands on other rows in the database." | https://www.postgresql.org/docs/18/transaction-iso.html (13.2.1) |
| F2 | EvalPlanQual: relations "not to be locked (they are neither the UPDATE/DELETE/MERGE target nor specified to be locked in SELECT FOR UPDATE/SHARE)" — "When re-running the test query … we want to use the same rows from these relations that were joined to the locked rows." So the joined `memberships` row is the one read at the statement's start. | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| F3 | `ExecLockRows`:<br>• `if (!IsolationUsesXactSnapshot()) lockflags \|= TUPLE_LOCK_FLAG_FIND_LAST_VERSION;`<br>• the recheck runs only `if (tmfd.traversed)` (the locked row itself changed);<br>• non-locking row marks "are passed off to the EvalPlanQual machinery … we don't want to bother fetching non-locked rows unless we actually have to do an EPQ recheck";<br>• `case TM_Deleted:` "tuple was deleted so don't return it".<br>So a `memberships` row that was demoted or deleted during the wait is never read again by statement 2. Statement 3 is needed. | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c |
| F3a | This is the same fact as before:<br>• Step 1c's plan relied on transaction-iso.html, "does not see effects of those commands on other rows" (`prompts/1c-plan.md` l.19).<br>• Step 1d added the README and `nodeLockRows.c` (`prompts/1d-report.md` l.64–65).<br>• Step 1e-1 cited them again (`prompts/1e-1-report.md` l.97–98).<br>The only difference: here the locked row is `l` and the unlocked joined row is `m`. In 1c it was `g` and `m`. | the prompts files named |
| F4 | `orphanRemoval`: "Whether to apply the remove operation to entities that have been removed from the relationship". `mappedBy` side: "The persistence provider is permitted to ignore any modification made only to the inverse side". So without orphan removal, `items.remove(item)` alone deletes nothing. | https://raw.githubusercontent.com/jakartaee/persistence/main/api/src/main/java/jakarta/persistence/OneToMany.java |
| F5 | Hibernate 7.4.15 (the resolved version), step by step:<br>1. `BinderHelper.aggregateCascadeTypes`: `if ( orphanRemoval ) { cascades.add( CascadeType.DELETE_ORPHAN ); cascades.add( CascadeType.REMOVE ); }`.<br>2. `CascadeStyles.DELETE_ORPHAN.hasOrphanDelete()` = true, and its `doCascade` includes `PERSIST_ON_FLUSH`.<br>3. At flush, `AbstractFlushingEventListener.prepareEntityFlushes` runs `Cascade.cascade( CascadingActions.PERSIST_ON_FLUSH, … )` ("and also apply orphan delete"). `PERSIST_ON_FLUSH.deleteOrphans()` = true.<br>4. `Cascade.cascadeCollectionElements`: `style.hasOrphanDelete() && action.deleteOrphans() && elemType instanceof EntityType && … !persistentCollection.isNewlyInstantiated()` → `deleteOrphans(...)` → `eventSource.delete( entityName, orphan, … )` for each of `getOrphans`.<br>5. `performExecutions` runs "Deletes" after updates.<br>**Decision:** `orphanRemoval = true` on `WeekList.items`. The delete stays inside the aggregate, in the same transaction, under the list lock. `REMOVE` cascade comes with it; it is harmless, because a `WeekList` is never removed through JPA (group delete is a database cascade, ADR-003). | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/boot/model/internal/BinderHelper.java ; …/engine/spi/CascadeStyles.java ; …/engine/spi/CascadingActions.java ; …/engine/internal/Cascade.java ; …/event/internal/AbstractFlushingEventListener.java (same prefix) |
| F6 | An update is scheduled only if `isUpdateNecessary` (dirty properties). The same-values edit sets nothing on `Item` or `WeekList`, so it emits no `update` (1e-2 found the same for a repeated status). | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/event/internal/DefaultFlushEntityEventListener.java (cited in 1e-2) |
| F7 | 405: `handleNoMatch` → `throw new HttpRequestMethodNotSupportedException(request.getMethod(), methods)`, where `methods` = `PartialMatchHelper.getAllowedMethods()` (a `LinkedHashSet` of the declared methods of the path-matching mappings; no OPTIONS or HEAD is added). `getHeaders()` → `Allow: <methods joined by ", ">`. Expected `Allow`: PUT and DELETE in some order. The order is not guaranteed by the source I read; the report states the observed header, and the test compares it as a set. `ApiExceptionHandler.handleHttpRequestMethodNotSupported` passes the `headers` through. | https://raw.githubusercontent.com/spring-projects/spring-framework/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/RequestMappingInfoHandlerMapping.java ; https://raw.githubusercontent.com/spring-projects/spring-framework/v7.1.0/spring-web/src/main/java/org/springframework/web/HttpRequestMethodNotSupportedException.java |
| F8 | Jackson 3.1.8:<br>• `LongDeserializer` constructor `super(cls, LogicalType.Integer, nvl, 0L)`.<br>• Wrapper `_parseLong`: `ID_NULL` "null fine for non-primitive" → `getNullValue` (null); FLOAT → `_checkFloatToIntCoercion`; STRING → `_checkFromStringCoercion` (EmptyString shape for `""`); a boolean → `default: handleUnexpectedToken`. | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/jdk/NumberDeserializers.java ; …/deser/std/StdDeserializer.java |
| F9 | `CoercionConfigs.findCoercion`: per-class, then per-logical-type, then the defaults, then the legacy `case Float: if (targetType == LogicalType.Integer) return ACCEPT_FLOAT_AS_INT ? TryConvert : Fail`. `_checkFloatToIntCoercion` looks up `(LogicalType.Integer, Float)` and fails on `Fail`. | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/cfg/CoercionConfigs.java |
| F11 | Unknown properties are ignored for request bodies.<br>1. **Jackson 3.1.8:** `FAIL_ON_UNKNOWN_PROPERTIES(false),` with the javadoc "Feature is disabled by default as of Jackson 3.0 (in 2.x it was enabled)."<br>2. **Spring Boot 4.2.0 `JacksonAutoConfiguration`:** builds the mapper with `JsonMapper.builder(jsonFactory)`. The only place it touches the feature is `if (this.jacksonProperties.isUseJackson2Defaults()) { … .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)`, which turns it off as well. `spring.jackson.deserialization.*` is applied through `configureFeatures(…)`.<br>3. **Boot `JacksonHttpMessageConvertersConfiguration`:** `builder.withJsonConverter(new JacksonJsonHttpMessageConverter(this.jsonMapper))`, with the autoconfigured mapper as it is.<br>4. **Spring 7.1.0 `AbstractJacksonHttpMessageConverter`:** `this.defaultMapper = mapper;` with no reconfiguration, and reads with `mapper.readerFor(javaType)`.<br>5. **Our configuration**, checked in the repository: `application.yml` sets only `spring.jackson.deserialization.accept-float-as-int: false`. `StrictJsonTypesConfig` sets only coercions and `FAIL_ON_NUMBERS_FOR_ENUMS`. `src/main` has no `@JsonIgnoreProperties` or `@JsonAnySetter`.<br>Not verified from source: that Spring MVC's request-body converter is the one Boot builds. The test with a `quantity` in the body confirms the behaviour. | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/DeserializationFeature.java ; https://raw.githubusercontent.com/spring-projects/spring-boot/v4.2.0/module/spring-boot-jackson/src/main/java/org/springframework/boot/jackson/autoconfigure/JacksonAutoConfiguration.java ; https://raw.githubusercontent.com/spring-projects/spring-boot/v4.2.0/module/spring-boot-http-converter/src/main/java/org/springframework/boot/http/converter/autoconfigure/JacksonHttpMessageConvertersConfiguration.java ; https://raw.githubusercontent.com/spring-projects/spring-framework/v7.1.0/spring-web/src/main/java/org/springframework/http/converter/AbstractJacksonHttpMessageConverter.java ; …/json/JacksonJsonHttpMessageConverter.java |
| F10 | Resolved versions: Spring Boot 4.2.0 (`pom.xml`), hibernate-core 7.4.15.Final, jackson-databind 3.1.8, spring-webmvc 7.1.0 (`~/.m2`). Run `mvnw dependency:tree` at implementation to confirm. | `backend/pom.xml`; local Maven repository |

Not verified at the plan: `CollectionEntry.getOrphans` was not read, so whether the removed element is returned
as an orphan is not proven from source. The test log (scope 5) shows the emitted `delete from items`. If it is
missing, I stop and report; I do not switch silently to an explicit `EntityManager.remove`.

## Tests (all API tests extend `ListApiTest`; tokens from `TestJwt`, a different `sub` per user; time from `ApiTest.CLOCK`)

### Helpers to add to `ListApiTest`
- `editRequest(user, g, l, item, json)`, `edit(...)`, `edit(Owner, item, json)`
- `deleteRequest(...)`, `delete(...)`
- `editJson(name, unit, category, note, version)`, built with a `LinkedHashMap` so that nulls can be written
- constants `STALE_VERSION` (body with `code`), `METHOD_NOT_ALLOWED`
- `version(itemId)`, `updatedAt(itemId)`, `insertItem` overloads for `added_by` null and archived lists, reusing
  the existing ones

### `WeekListEditDeleteTest` (new, unit; reuses the `WeekListTest` helpers)
- **Who may edit:**
  - author → changed, `version + 1`, `updatedAt`, `revision + 1`;
  - ADMIN non-author → passes;
  - MEMBER non-author → `ForbiddenException`, nothing changed (every field, `version`, `revision`);
  - `added_by` null: MEMBER → 403, ADMIN → passes.
- **Stale version:** lower and higher → `STALE_VERSION`, nothing changed.
- **Same values:**
  - same values → the same instance, `version`, `updatedAt` and `revision` unchanged;
  - a case-only change → a change.
- **Order:** 404 before 403; 403 before `LIST_ARCHIVED` (archived and non-author); `LIST_ARCHIVED` before
  `STALE_VERSION` (archived and author with a stale version).
- **BOUGHT item:** an edit keeps the status and `bought_*`, and keeps the quantity.
- **Delete:**
  - author, ADMIN → removed from `getItems()`, `revision + 1`;
  - MEMBER non-author → 403, still present;
  - `added_by` null → MEMBER 403, ADMIN passes;
  - missing → 404;
  - the same order of checks: 404 → 403 → `LIST_ARCHIVED`.

### `EditItemTest` (new)
- **Success, all four fields changed:**
  - the clock is moved between the add and the edit;
  - 200, the body STRICT-equal to `itemJson(item)`, no `Location`;
  - `name_normalized` recomputed (SQL);
  - `version` 1, `updated_at` = the moved clock, `created_at` unchanged, `revision + 1`;
  - quantity unchanged.
- **Each field changed on its own** (name, unit, category, note) → 200 and the change.
- **Note cleared** by `null`, by a missing field and by `"   "` → `note` null in the row.
- **A `quantity` in the body** is ignored: the row keeps `1.00`.
- **BOUGHT item edited** → status and `bought_*` unchanged.
- **Rename to another NEEDED item's name** → 200, both rows NEEDED with the same `name_normalized` (BR-06 not
  applied).
- **Same values:**
  - 200 with the item, nothing written: `xmin` of the item and the list, `version`, `updated_at` and `revision`
    unchanged;
  - the same with a name that differs only in leading and trailing whitespace (it is stripped).
- **`STALE_VERSION`:**
  - lower and higher, each → 409 STRICT body, nothing written (`xmin` ×2, row, revision);
  - the same request with the current version → 200.
  - Stale version with the same values → 409.
- A second edit with version 1 after the first → 200, version 2.

### `EditItemValidationTest` (new)
Each case: 400 STRICT, `state(group)` and both `xmin` unchanged, and the request with only that cause fixed → 200.
- **`name`:** blank, missing, null, 101 code points, NUL → the add's messages.
- **`note`:** 201 code points, NUL → the add's messages. A name error comes before a note error.
- **Missing or null:** `unit`, `category`, `version` → 400 without `errors`.
- **Unknown values:** unknown or lower-case `unit` and `category`; `unit` 0 → 400 without `errors`.
- **`version` with the wrong type:** `1.5`, `1.0`, `"1"`, `""`, `true` → 400 without `errors`.
- **Order:** a non-member with an invalid body → 400; with a valid body → 404.

### `DeleteItemTest` (new)
- **Author deletes:** 204, empty body, no `Content-Type` body; the row is gone; `revision + 1`; the other items
  are unchanged.
- **A BOUGHT item** (IT-04) → 204.
- **Repeated delete** → 404 STRICT, `revision` unchanged, `xmin` of the list unchanged.
- **GET on the add's `Location`:** the moved `AddItemTest` test, see below.

### `ItemEditAccessTest` (new)
Each case runs for both the edit and the delete. Each negative case checks STRICT, `state(group)` and `xmin`, and
then the passing variant.
- **MEMBER non-author** → 403 `FORBIDDEN`, the row unchanged; the same request by the author → 200/204, and by an
  ADMIN → 200/204.
- **`added_by` null:** MEMBER → 403; ADMIN → passes.
- **Non-member** → 404; after being added as a member (and author) → passes.
- **An item of another list of the same group** (the archived one), addressed through the active list → 404.
- **While the caller is a member of both groups:** an item of another group → 404; a list of another group → 404.
- **Non-numeric ids** → 400.
- **Order:**
  - invalid body and non-member → 400 (edit);
  - a missing item in an ARCHIVED list → 404;
  - MEMBER non-author on an ARCHIVED list → 403;
  - author on an ARCHIVED list with a stale version → 409 `LIST_ARCHIVED`;
  - author on an ARCHIVED list, delete → 409 `LIST_ARCHIVED`, nothing written; with the list ACTIVE again → passes.

### `ItemEditLockTest` (new)
Uses `LockHolder`, `awaitBlockedBy` and bounded waits, as `ItemChangeLockTest` does. The holder runs `LOCK_LIST`
first in every case.
1. **Edit after a delta:** the holder runs `+1` (`1.00` → `2.00`) and `revision + 1`, then commits. The edit → 200,
   with body and row `2.00`, `version` 1.
2. **Edit after an edit:** the holder sets a new name and `version + 1`, then commits. The edit with version 0 → 409
   `STALE_VERSION`; the holder's name stays; the item `xmin` is the holder's.
3. **After a delete:** the holder deletes the item and commits. Edit → 404 and delete → 404, two runs, not a 500.
4. **Delete after an edit:** the holder edits the item and commits. The delete → 204, the row is gone.
5. **Demotion through the API.**
   - **Setup:**
     - Mom created the group and is ADMIN.
     - Dad is a second ADMIN (`addMember`) and is not the author.
     - The item is added by Kid, a MEMBER.
   - **Holder:** runs `LOCK_LIST`, then `update week_lists set revision = revision + 1`. Because the locked row
     changes, the waiting lock statement takes the EvalPlanQual path (`tmfd.traversed`, F3). That makes this test
     the live proof of F2.
   - **While Dad's edit waits:**
     - `awaitBlockedBy(holder)`.
     - Mom sends `PUT /api/groups/{g}/members/{dad}/role {"role":"MEMBER"}`. It runs on a second executor local to
       this test, because the `DataApiTest` pool is single-threaded and busy with the waiting edit. The test waits
       for it with `get(5, SECONDS)` and asserts 200. A timeout fails the test: that would mean the role change waits
       for the list lock.
     - Then: Dad's edit is still not done. Its session (`select pid from pg_stat_activity where ? = any(pg_blocking_pids(pid))`)
       has `pg_blocking_pids` equal to exactly `{holder.pid()}`. Dad's role in SQL is MEMBER.
   - **Holder commits:** the edit → 403 `FORBIDDEN`. The item row and `xmin` are unchanged. `revision` is the
     holder's.
   - **Delete:** the same setup and steps → 403, and the row is still there.
   - **What this proves (ADR-007 "Why no group lock"):** a role change takes only the group lock, not the list
     lock. It completes while an item change waits for the list, so there is no lock cycle.
6. **Removal through the API:** the same as 5, but Mom sends `DELETE /api/groups/{g}/members/{dad}`. It must
   return 204 without waiting, with the same bounded check and the same `pg_blocking_pids` check. After the holder
   commits → 404 `NOT_FOUND` for the edit and for the delete. Nothing is written.
7. **Archived:** the holder archives the list and inserts a new ACTIVE list, then commits → 409 `LIST_ARCHIVED`
   for the edit and the delete, nothing written.
8. **Group deleted:** the holder deletes the group and commits → 404 for the edit and the delete.

### Changed tests
- **`AddItemTest.adr007_getOnTheLocation_404`** becomes `adr007_getOnTheLocation_405`: 405, `application/problem+json`,
  the full STRICT body `{"title":"Method Not Allowed","status":405,"detail":"Method not allowed."}`, and `Allow`
  = {PUT, DELETE} compared as a set.
- **`ListApiDocsTest`:** PUT `…/items/{itemId}` with 200, 400, 401, 403, 404, 409; DELETE with 204, 400, 401, 403,
  404, 409.
- **`ListLogTest`:** new test `nfr02_editAndDeleteNotLogged`. It runs a 200 edit with a UUID name and note, a 400
  (long note), a 409 `STALE_VERSION` with version `7654321`, a 403 by a MEMBER non-author, and a 204 delete.
  - The output contains none of: the names, the notes, `7654321`, `STALE_VERSION`.
  - It contains `403: group role does not allow the operation` exactly once.

All 323 existing tests must keep passing. Only the 405 test changes.

### SQL from a test log (scopes 5 and 6)
Command: `.\mvnw.cmd -B test "-Dtest=EditItemTest#…,DeleteItemTest#…" -Dlogging.level.org.hibernate.SQL=DEBUG`.
The report quotes:
- an edit: the lock, the role, the items load, `update week_lists`, `update items` with all columns;
- a same-values edit: no `update`;
- a delete: `update week_lists` and `delete from items where id=?`.

## Mutations (ADR-016)
Run in a scratch script in the scratchpad. Each mutation is one exact regex replacement; only the named test
classes run. The original bytes are restored and checked by SHA-256.

| # | Mutation | Must fail (by effect) |
|---|---|---|
| M1 | `WeekList` author check always true | `ItemEditAccessTest` MEMBER non-author (200/204, changed or deleted row); `WeekListEditDeleteTest` 403 cases |
| M2 | `ListService` ADMIN flag always `true` | The same MEMBER non-author API tests; the demotion test in `ItemEditLockTest` (5) |
| M3 | Role read moved before `lockForCaller` (a read before the lock) | `ItemEditLockTest` 5: 200 and a changed row; 6: 200 instead of 404 |
| M3b | The role taken from the locking statement itself. Steps 1 and 3 are replaced by one native query added for the run: `select m.role from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = :caller where l.id = :listId and l.group_id = :groupId for update of l`, with no separate role read. The list entity is then taken with `findById(listId)`: the row is already locked, so this is a new statement after the lock. | `ItemEditLockTest` 5: 200 and a changed row (the edit), the row deleted (the delete). This is the live proof of F2/F3: the holder updated `l`, so EvalPlanQual ran and still returned the `memberships` row as of the statement's start (ADMIN). 6: 200/204 instead of 404 |
| M4 | Version check removed | `EditItemTest` stale lower and higher; `ItemEditLockTest` 2 (200, the holder's name overwritten); unit stale tests |
| M5 | Same-values case removed | `EditItemTest` same-values `xmin`, `version`, `updated_at` and `revision` assertions; unit same-values test |
| M6 | `for update of l` removed | `ItemEditLockTest` 1 (`1.00` written back, delta lost) and 2 (the stale edit overwrites, 200) |
| M7 | Status check in `editItem` removed | archived edit tests (`ItemEditAccessTest` order and archived; `ItemEditLockTest` 7; unit) |
| M8 | Status check in `deleteItem` removed | archived delete tests (the same classes) |

Each result is reported. No mutation is left in the files.

## Verification
1. `.\mvnw.cmd -B verify` in `backend/` (Docker running). The expectation is BUILD SUCCESS with 323 + new tests.
2. The SQL log run above. The emitted statements are compared with the SQL table.
3. The mutation script; then `verify` again on the restored tree.
4. Write `prompts/1e-3-report.md`:
   - files created and changed;
   - the facts with sources (the table above, plus anything found at implementation);
   - the SQL from the log;
   - the observed `Allow` header;
   - test counts;
   - the mutation results;
   - differences from the prompt.

   `docs/decisions.md` status lines stay for the developer's docs commit. No commit or push.
