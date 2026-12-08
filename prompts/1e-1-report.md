# Step 1e-1 report: active list view and item add

Date: 2026-12-08. Plan revisions:
- **Revision 1:** one open question, Q1. ADR-007 said `GET` on the `Location` is 405, but nothing maps that path in 1e-1. It was answered in ADR-007: the ordinary 404 until step 1e-3, then 405.
- **Revision 2:** the 404 test for the `Location`, plus `quantity` `1e-999999999` → 400 "must have at most 2 decimal places", completing quickly. Approved.

Nothing was committed or pushed. I did not write `prompts/1e-1-plan.md`.

## Result
- **Build:** `.\mvnw.cmd -B clean verify` in `backend/` gives **BUILD SUCCESS: 276 tests, 0 failures, 0 errors.** That is 207 from 1d (all unchanged in behaviour) plus 69 new.
- **Mutations (ADR-016):** **6 of 6 killed**, each by the test that checks its effect (table below).
  - Every restore was checked by SHA-256 against the original bytes, and `LastWriteTime` was reset.
  - The final `clean verify` ran on the restored tree. No `or true`, `&& false` or `|| true` is left in `src/main`.
- **Spring contexts:** 5, the same set as in 1d. `ItemLoadTest` shares the `SchemaConstraintsTest` context.
- **ERROR lines in the test log:** three, the same planned 500s as in 1d (`ProblemDetailsTest`, `CreateInviteTest`, `InviteLogTest`).

## Files created
Main code (`backend/src/main/java/io/github/shtaigen/reshima/list/`):

| File | Purpose |
|---|---|
| `ItemStatus`, `Unit`, `Category`, `OnDuplicate` | Enums. V1 checks l.93–97. `Category` is in requirements section 5 order (= NFR-05). `OnDuplicate` has `ADD_SEPARATE` only |
| `Item` | Entity of `items` (V1 l.73–100). `@ManyToOne(LAZY)` to `WeekList` (`list_id`, not updatable). Users are ids. `version` is a plain column (`@Version` comes with 1e-3). Created only by `WeekList.addItem` |
| `NewItem` | Validated values: stripped name, normalized name, quantity with scale 2, unit, category, note |
| `DuplicateItemException` | Package-private, no message or stack trace. Carries the existing `Item` from the aggregate to the service |
| `ItemName` | `normalize`: the ADR-009 function, its four steps in order |
| `ItemInput` | The ADR-007 validation and messages, in the field order `name` → `quantity` → `note`. Pure Java, before any query. After the checks, `setScale(2, UNNECESSARY)` |
| `ItemOrder` | NFR-05 comparator: category ordinal, explicit NEEDED → BOUGHT rank, `createdAt`, `id` |
| `AddItemRequest`, `ItemResponse`, `ActiveListResponse` | Records. `ItemResponse.from(Item)` is package-private |
| `ListService` | `active` and `addItem`; defaults `DEFAULT_QUANTITY`, `DEFAULT_UNIT`, `DEFAULT_CATEGORY`. `DuplicateItemException` becomes `ConflictException(DUPLICATE, {"duplicate": ItemResponse})`. `weekLists.flush()` gives the new item its id |
| `ListController` | `GET /api/groups/{groupId}/lists/active` (200; 400, 401, 404) and `POST /api/groups/{groupId}/lists/{listId}/items` (201 with `Location`; 400, 401, 404, 409) |

Tests (`backend/src/test/java/io/github/shtaigen/reshima/`):

| File | Covers |
|---|---|
| `support/DataApiTest` | Public base, moved from `GroupApiTest` and `GroupLockTestSupport` (see "Moved"). `state(..)` now includes the group's items |
| `support/LockHolder` | Public holder transaction (moved from `GroupLockTestSupport.Holder`) |
| `list/ListApiTest` | List helpers. Items, archived lists and new ACTIVE lists are inserted in SQL, respecting the V1 checks. `itemJson(id)` builds the ADR-007 `item` from the database row |
| `list/ItemNameTest` (9) | Full-width; tab/newline runs; U+00A0; niqqud; U+FB2A; maqaf kept; Cyrillic; `İ` → `i̇` with `Locale.ROOT`; marks only → `""` |
| `list/WeekListTest` (7) | ARCHIVED before duplicate (also with `ADD_SEPARATE`); the first duplicate by `createdAt, id`; BOUGHT not a duplicate; `ADD_SEPARATE` with and without a duplicate; `revision` +1 only when added; new item fields |
| `list/ItemOrderTest` (3) | Enum order equals section 5; every category × both statuses; tie by `id` |
| `list/ItemLoadTest` (1) | After the lock the session holds one entity and the items are not initialized; `addItem` loads them |
| `list/ActiveListTest` (7) | STRICT body of a new group; order across categories and statuses; BOUGHT fields and `quantity` `1.00`; deleted author (BR-08); archived lists never returned; non-member and missing group give the same 404, a member gets 200; non-numeric id gives 400 |
| `list/AddItemTest` (7) | 201, `Location`, STRICT body equal to the row; every column, with µs truncation; defaults for missing and null fields; blank note → null; `1e2` → `100.00`, `1.500` → `1.50`, `3` → `3.00`; past `closes_at` → 201; `GET` on `Location` → 404 body; the item in the list as returned |
| `list/AddItemValidationTest` (14) | Every message and boundary in the plan, including `1e999999999` and `1e-999999999` (under `assertTimeoutPreemptively(5 s)`); field order; strings, empty, blank and boolean for `quantity`; non-string name/note; unknown, lower-case, numeric-string and numeric enums; a non-member with an invalid body → 400 |
| `list/DuplicateItemTest` (6) | STRICT 409 with `duplicate` equal to the 201 body of the existing item; match after normalization (case, spaces, niqqud); BOUGHT and archived-list items not duplicates; the first of several; `ADD_SEPARATE` gives two rows |
| `list/ListAccessTest` (5) | Non-member, missing list, missing group, another group's list while a member of both, non-numeric ids |
| `list/ListArchivedTest` (2) | STRICT `LIST_ARCHIVED`, nothing written (also with `ADD_SEPARATE`); archived and a duplicate → `LIST_ARCHIVED` |
| `list/ListLockTest` (6) | Add waits then completes; same name committed → 409 with the holder's item, one row; same name rolled back → 201; archived and a new list committed → 409 `LIST_ARCHIVED`, no item in either list; group deleted → 404; a non-member does not wait |
| `list/ListLogTest` (1) | Item name and note not in the output of a 201, two 409s and two 400s; 409 codes not logged |
| `list/ListApiDocsTest` (1) | NFR-08: exactly the planned response codes; each 4xx is `application/problem+json` |

Every negative test asserts all of the following:
- the status and the STRICT Problem Details body;
- an unchanged database (`state(..)` with items and `revision`);
- that the same request with only that cause removed succeeds.

## Files changed
| File | Change |
|---|---|
| `list/WeekList.java` | Aggregate root: lazy `@OneToMany(mappedBy = "list", cascade = PERSIST)` items, `addItem(...)`, package-private getters. `active(..)` unchanged, so `GroupService.create` is unchanged (its tests pass) |
| `list/WeekListRepository.java` | `lockForCaller` and `findActiveForCaller` (native, SQL below) |
| `common/error/ConflictCode.java` | `DUPLICATE`, `LIST_ARCHIVED` |
| `common/error/ProblemTexts.java` | The two ADR-005 texts and the `forConflict` cases |
| `common/error/ConflictException.java` | `members` (immutable map of DTOs) and a second constructor |
| `common/error/Problems.java` | `conflict(code, members)`: `code` first, then the members |
| `common/error/ApiExceptionHandler.java` | Passes `members`; 409 still not logged |
| `common/json/StrictJsonTypesConfig.java` | `LogicalType.Integer` and `LogicalType.Float`: `String`, `EmptyString`, `Boolean` → `Fail`. Javadoc paragraph added |
| `backend/CLAUDE.md` | Section "Lists and items"; the strict JSON line mentions strings for numbers |

## Moved
| From | To |
|---|---|
| `group/GroupApiTest`: Problem Details bodies (`NOT_FOUND`, `FORBIDDEN`, `BAD_REQUEST`, `INTERNAL_ERROR`), `JSON`, `jdbc`, `TestUser`, `newUser`, `createGroup`, `createGroupRequest`, `addMember`, `json`, `body`, `state`, `count`, `instant` | `support/DataApiTest` (public / protected) |
| `group/GroupLockTestSupport` (deleted): pool, `submit`, `result`, `awaitBlockedBy`, `WAIT_SECONDS` | `support/DataApiTest`. The pool is created lazily and shut down `@AfterEach` |
| `GroupLockTestSupport.Holder` | `support/LockHolder` (`pid()` accessor) |

`GroupApiTest` now extends `DataApiTest` and keeps `LAST_ADMIN` and the role, member and invite helpers. `MembershipLockTest` and `InviteLockTest` extend `GroupApiTest`. Their only edit is `new Holder()` → `holder()` (type `LockHolder`) and the imports; the test bodies are unchanged.

## Facts, with sources (checked at the plan)
Quotes are from the files at the named tag or branch.

| Fact | Source |
|---|---|
| Boot 4.2.0 manages Jackson 3.1.8, Hibernate 7.4.15.Final and pgjdbc 42.7.14 | `spring-boot-dependencies-4.2.0.pom` (local `.m2`; https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom) |
| `BigDecimalDeserializer.logicalType()` = `LogicalType.Float`. Int token → `_checkIntToFloatCoercion` (shape `Integer`); float token → `p.getDecimalValue()`; string → `_checkFromStringCoercion(ctxt, text)`; `VALUE_TRUE/FALSE` → `default: handleUnexpectedToken` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/jdk/NumberDeserializers.java |
| `_checkFromStringCoercion`: `value.isEmpty()` → shape `EmptyString` → `_checkCoercionFail` → `reportBadCoercion` (`InvalidFormatException`); blank → `findCoercionFromBlankString`; otherwise `UNTYPED_SCALARS` → TryConvert, else shape `String`, `Fail` → `reportInputMismatch` (`MismatchedInputException`) | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/std/StdDeserializer.java ; `.../DeserializationContext.java` |
| `CoercionConfigs` defaults for a Float or Integer target: String → TryConvert; EmptyString → **AsNull** (scalar); int→Float exempt from the scalar gate; a per-type config wins. `ALLOW_COERCION_OF_SCALARS(true)` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/cfg/CoercionConfigs.java ; `.../MapperFeature.java` |
| `UNTYPED_SCALARS(false)`, "true for many textual formats like CSV, Properties and XML". So JSON consults the String config. Confirmed by `{"quantity":"1.5"}` → 400 | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/StreamReadCapability.java |
| Integer types: `_parseIntPrimitive`/`_parseLongPrimitive` → `_checkFromStringCoercion(ctxt, text, LogicalType.Integer, …)`; booleans → `handleUnexpectedToken` | StdDeserializer.java (same tag) |
| Exact: `ParserBase.convertNumberToBigDecimal` → `NumberInput.parseBigDecimal` → `BigDecimalParser.parse` → `new BigDecimal(valueStr)` (< 500 chars). No `double` | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/base/ParserBase.java ; `.../io/NumberInput.java` ; `.../io/BigDecimalParser.java` |
| `DEFAULT_MAX_NUM_LEN = 1000`; `validateBigIntegerScale` only for BigDecimal→BigInteger; no exponent limit for a BigDecimal target | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/StreamReadConstraints.java |
| `GeneratorBase._asString`: `toPlainString()` only with `WRITE_BIGDECIMAL_AS_PLAIN` (default false), else `toString()`. Scale 2 means no exponent | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/base/GeneratorBase.java ; `.../StreamWriteFeature.java` |
| Hibernate `DecimalJdbcType`: `javaType.wrap( rs.getBigDecimal( paramIndex ), options )`; `BigDecimalJavaType.wrap` returns the value as is. pgjdbc binary `ByteConverter.numeric`: `new BigDecimal(unscaledBI, scale)` with the wire dscale | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/type/descriptor/jdbc/DecimalJdbcType.java ; https://raw.githubusercontent.com/pgjdbc/pgjdbc/REL42.7.14/pgjdbc/src/main/java/org/postgresql/util/ByteConverter.java |
| "numeric columns with a declared scale will coerce input values to that scale". The docs show no output example; `ActiveListTest` confirms that a stored `1` comes back as `1.00` | https://www.postgresql.org/docs/18/datatype-numeric.html |
| Read Committed: "it is the updated version of the row that is locked and returned to the client"; "lock and return the updated row (or no row, if the row was deleted)" | https://www.postgresql.org/docs/18/transaction-iso.html ; https://www.postgresql.org/docs/18/explicit-locking.html |
| `ExecLockRows`: `TUPLE_LOCK_FLAG_FIND_LAST_VERSION` when not snapshot isolation; `tmfd.traversed` → EvalPlanQual recheck; `case TM_Deleted:` "tuple was deleted so don't return it". README: the recheck uses "the same rows from these relations that were joined" | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c ; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| Each Read Committed command takes a new snapshot: "subsequent commands in the same transaction will see the effects of the committed concurrent transaction" | transaction-iso.html |
| "the rows locked are those that contribute to returned join rows"; with `OF`, other tables "are simply read as usual" | https://www.postgresql.org/docs/18/sql-select.html (The Locking Clause) |
| A foreign key check runs `SELECT … FOR KEY SHARE OF x` | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/utils/adt/ri_triggers.c |
| `EntityInitializerImpl`: "The entity is already part of the persistence context, so let's figure out the loaded state…" (the row does not overwrite a managed instance) | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/sql/results/graph/entity/internal/EntityInitializerImpl.java |
| `Hibernate.isInitialized`, `SessionStatistics.getEntityCount()`, `Session.getStatistics()`. The last was seen only in a summary; `ItemLoadTest` compiles and passes with it | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/Hibernate.java ; `.../stat/SessionStatistics.java` |

**Jackson with a `BigDecimal quantity`:**

| Input | Before | Now | Test |
|---|---|---|---|
| `"1.5"` | 1.5 | 400 | `AddItemValidationTest` |
| `""` | null → the default 1 | 400 | same |
| `"  "` | null | 400 | same |
| `true` | already 400 | 400 | same |
| `null` | default 1 | default 1 (ADR-007) | `AddItemTest` |

**Why the persistence context cannot return a stale `WeekList`:**
- The transaction is new per request, and the locking statement is the first in it that touches lists or items.
- Validation touches no repository, and `CurrentUser` loads only the user.
- So no `WeekList` is managed when the native query maps its row, and the "already part of the persistence context" branch cannot happen.
- `ItemLoadTest` proves it: right after the lock, `getEntityCount()` is 1 and `Hibernate.isInitialized(items)` is false.

## Emitted SQL
From `.\mvnw.cmd -B test -Dtest=ListLockTest,ActiveListTest -Dlogging.level.org.hibernate.SQL=DEBUG`.

```
-- add, ListLockTest.adr007_addWaitsForTheListLock_thenCompletes (pool-6)
17:10:00.793 select l.* from week_lists l
             join memberships m on m.group_id = l.group_id and m.user_id = ?
             where l.id = ? and l.group_id = ?
             for update of l
17:10:00.817 select i1_0.list_id,i1_0.id,i1_0.added_by,i1_0.added_by_name,i1_0.bought_at,i1_0.bought_by,
             i1_0.bought_by_name,i1_0.category,i1_0.created_at,i1_0.name,i1_0.name_normalized,i1_0.note,
             i1_0.quantity,i1_0.status,i1_0.unit,i1_0.updated_at,i1_0.version from items i1_0 where i1_0.list_id=?
17:10:00.819 insert into items (added_by,added_by_name,bought_at,bought_by,bought_by_name,category,created_at,
             list_id,name,name_normalized,note,quantity,status,unit,updated_at,version) values (?,?,…,?)
17:10:00.828 update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?

-- duplicate race (pool-4): lock, then the items in a new statement, then 409 with no insert and no update
17:10:00.619 select l.* from week_lists l join memberships m … for update of l
17:10:00.646 select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?

-- archive race (pool-5): lock, then 409 LIST_ARCHIVED; the items are never loaded
17:10:00.708 select l.* from week_lists l join memberships m … for update of l

-- view (ActiveListTest)
17:09:59.918 select l.* from week_lists l
             join memberships m on m.group_id = l.group_id and m.user_id = ?
             where l.group_id = ? and l.status = 'ACTIVE'
17:09:59.932 select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?
```
- Both list statements are the native text, unchanged.
- In every add, the items load is a separate statement after the lock. Nothing list- or item-related runs before it in that transaction; the only earlier statement is the `users` lookup of `CurrentUser`.

## SQL that touches list or item data (where membership is checked)
1. **Add lock:** membership in the `join memberships m … m.user_id = :caller`; the group in `l.group_id = :groupId`.
2. **Items load, insert, revision update:** only for the row that statement 1 returned and locked.
3. **View list:** membership in the join; `status = 'ACTIVE'`.
4. **View items:** only for the list from 3.

`list/` imports nothing from `group/`.

## Mutations (ADR-016)
Method: `scratchpad/mutate1e1.ps1`.
- Each mutation is a literal replacement that must match exactly once.
- Only the named test classes run.
- The original bytes are restored, `LastWriteTime` is reset, and the SHA-256 is checked (every check passed).

| # | Mutation | Failed test | Effect |
|---|---|---|---|
| M1 | Lock query `(m.user_id = :caller or true)` | `ListAccessTest.br01_nonMember_…`, `ListLockTest.br01_nonMemberAdd_doesNotWait…` | 201 instead of 404 (the outsider's item was written); the outsider's add waited on the holder ("did not complete within 10 s") |
| M2 | View query `(m.user_id = :caller or true)` | `ActiveListTest.br01_nonMemberAndMissingGroup_…` | 200 with the group's list instead of 404 |
| M3 | Lock query `(l.group_id = :groupId or true)` | `ListAccessTest.br01_listOfAnotherGroup_memberOfBoth_…`, `br01_missingGroupId_404` | 201 instead of 404: the item landed in group B through group A's path |
| M4 | `addItem` status check `… && false` | `ListArchivedTest` (both), `ListLockTest.br12_listArchivedWhileWaiting_…`, `WeekListTest.br12_…` | 201 into the archived list; with a duplicate, 409 `DUPLICATE` instead of `LIST_ARCHIVED` |
| M5 | Duplicate check `status == NEEDED \|\| true` | `DuplicateItemTest.br06_boughtItem_notADuplicate_201`, `WeekListTest.br06_boughtItem…` | 409 instead of 201: a BOUGHT item counted as a duplicate |
| M6 | `for update of l` removed | `ListLockTest`: the duplicate race, the archive race, the group deleted | **Duplicate race:** 201, two rows. The add was still blocked, but by its foreign key check (`FOR KEY SHARE` against the holder's `FOR UPDATE`), so it read the items before the holder's commit. **Archive race:** 500 `uq_week_lists_one_active_per_group`; the stale entity wrote `ACTIVE` back. **Group deleted:** 500 `items_list_id_fkey`. These are the failures ADR-007 names as the reason for the lock |

## Differences from the plan or prompt, and notes
1. **No `returning id` in the item insert.** The plan expected Hibernate's insert to show `returning id`. The log shows `insert into items (…) values (…)`: Hibernate 7.4 on PostgreSQL gets the IDENTITY id through JDBC generated keys. The effect is the same.
2. **Archive race and the items load.** In the archive race the items are never loaded, because `addItem` checks the status first. That matches BR-12 coming before BR-06.
3. **Tests added beyond the plan's list:**
   - non-numeric ids (GET and POST);
   - `name`/`note` that are not strings;
   - a numeric `0` for each enum;
   - `0.001`;
   - a rolled-back variant of the duplicate race;
   - in the order tests, the next error after fixing the first;
   - 409 codes not logged (`ListLogTest`).
4. **"Only the cause removed" in the order tests.** A request with two causes cannot become a 201 by removing one cause. So `adr007_order_…` shows the first error, then the second error alone, then 201 with both fixed.
5. **`Boolean → Fail` changes no behaviour today.** It is set for Integer and Float as ADR-005 says, but Jackson 3.1.8's number deserializers already reject booleans (see the facts). `true` was 400 before this step too.
6. **Scope of the Float coercion setting.** `LogicalType.Float` also covers `double`/`float`, and `Integer` covers `int`/`long`. No current body has such a field. Path variables are not affected (Spring conversion, not Jackson).
7. **`docs/decisions.md` was not changed.** ADR-004, ADR-005 ("Items", "Strings for numbers"), ADR-007 (lists and items) and ADR-009 still say "Planned until the code of 1e-1". That update is left for your docs commit, as in 1d.
8. Warnings are unchanged from 1d (Mockito self-attaching; springdoc docs on by default).

## Open points for you
- The ADR status updates (note 7).
- Note 1: the IDENTITY insert without `returning`. It is only a log-form difference, but the plan said otherwise.
