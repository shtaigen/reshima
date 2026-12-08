# Step 1e-1 plan: active list view and item add

Last line of the prompt: "End of prompt: step 1e-1, active list view and item add."

## Context
This step builds `GET /api/groups/{groupId}/lists/active` and `POST /api/groups/{groupId}/lists/{listId}/items` exactly as ADR-007 "Lists and items API" specifies (FR-12, FR-13, BR-04..06, BR-12, BR-13).
- `WeekList` becomes the aggregate root (ADR-004).
- Duplicates use the ADR-009 normalization.
- Two new 409 codes (ADR-005).
- Strict JSON numbers (ADR-005 "Strings for numbers").
- The add takes a literal `for update of l` lock on the list row (ADR-007).

Out of scope: quantity delta and bought (1e-2), edit and delete (1e-3), ETag (1f), the close job (1g).

## Open questions
None. Q1 of the first revision (`GET` on the `Location`) is answered in ADR-007 (lists and items): it is the ordinary 404 until step 1e-3 maps that path, and 405 from then on.

## Facts checked (sources)
| # | Fact | Source |
|---|---|---|
| F1 | Boot 4.2.0 manages Jackson 3.1.8, Hibernate 7.4.15.Final and pgjdbc 42.7.14 | local `spring-boot-dependencies-4.2.0.pom` (`jackson-bom.version`, `hibernate.version`, `postgresql.version`); https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom |
| F2 | `BigDecimalDeserializer.logicalType()` is `LogicalType.Float`. The int token goes through `_checkIntToFloatCoercion` (shape `Integer`, default TryConvert). The float token is `p.getDecimalValue()` with no config check. The string token goes through `_checkFromStringCoercion(ctxt, text)` and then `parseBigDecimal`. `VALUE_TRUE`/`VALUE_FALSE` fall to `default: handleUnexpectedToken` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/jdk/NumberDeserializers.java |
| F3 | `_checkFromStringCoercion` checks the empty string first (shape `EmptyString` → `_checkCoercionFail` → `reportBadCoercion` → `InvalidFormatException`). Blank strings go through `findCoercionFromBlankString`. Other strings: `UNTYPED_SCALARS` → TryConvert, else shape `String`; `Fail` → `reportInputMismatch` → `MismatchedInputException` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/deser/std/StdDeserializer.java ; `.../DeserializationContext.java` (same tag) |
| F4 | `CoercionConfigs` defaults for Float/Integer targets: String → TryConvert, EmptyString → **AsNull** (scalar type), int→Float → TryConvert (exempt from the scalar gate). A per-`LogicalType` config wins over the defaults. `ALLOW_COERCION_OF_SCALARS(true)` | https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/cfg/CoercionConfigs.java ; `.../MapperFeature.java` |
| F5 | `UNTYPED_SCALARS(false)`. Javadoc: "true for many textual formats like CSV, Properties and XML", so it is off for JSON and the String config is consulted. The API test `{"quantity":"1.5"}` → 400 confirms it | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/StreamReadCapability.java |
| F6 | Integer types: `_parseIntPrimitive`/`_parseLongPrimitive` call `_checkFromStringCoercion(ctxt, text, LogicalType.Integer, …)`, and the boxed types use the 2-argument form. Booleans fall to `handleUnexpectedToken` (no coercion is consulted) | StdDeserializer.java (same tag) |
| F7 | Float token → BigDecimal exactly: `ParserBase.convertNumberToBigDecimal` → `NumberInput.parseBigDecimal(numStr, USE_FAST_BIG_NUMBER_PARSER)` → `BigDecimalParser.parse`: `new BigDecimal(valueStr)` below 500 chars. No `double` on the way. `USE_BIG_DECIMAL_FOR_FLOATS` applies only to untyped `Number` | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/base/ParserBase.java ; `.../io/NumberInput.java` ; `.../io/BigDecimalParser.java` |
| F8 | `StreamReadConstraints.DEFAULT_MAX_NUM_LEN = 1000` chars (`validateFPLength` in `ParserBase.resetFloat`). `validateBigIntegerScale` (100 000) applies only to BigDecimal→BigInteger. **No exponent limit applies for a BigDecimal target**, so `1e999999999` is read as BigDecimal scale −999999999. Our checks cover it: `compareTo` and `stripTrailingZeros` are cheap on a ≤1000-digit unscaled value; `>9999` fails before `setScale` | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/StreamReadConstraints.java |
| F9 | Serialization: `NumberSerializer` → `writeNumber(BigDecimal)` → `GeneratorBase._asString`: `toPlainString()` only with `WRITE_BIGDECIMAL_AS_PLAIN` (default `false`), else `toString()`. `toString()` of a scale-2 value ≥ 0.01 never uses an exponent (JDK rule: exponent notation only when scale < 0 or adjusted exponent < −6). So we always write scale 2: `1.00`, `100.00`, never `1E+2` | https://raw.githubusercontent.com/FasterXML/jackson-core/jackson-core-3.1.8/src/main/java/tools/jackson/core/base/GeneratorBase.java ; `.../StreamWriteFeature.java` ; `jackson-databind .../ser/jdk/NumberSerializer.java` |
| F10 | Hibernate reads `numeric` with `rs.getBigDecimal(i)` (`DecimalJdbcType`), and `BigDecimalJavaType.wrap` returns it as is. pgjdbc binary: `ByteConverter.numeric` builds `new BigDecimal(unscaled, dscale)` → scale 2. Text: `new BigDecimal("1.00")` → scale 2. PostgreSQL: "numeric columns with a declared scale will coerce input values to that scale". The docs show no output example; the test (stored 1 → GET `1.00`) confirms it | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/type/descriptor/jdbc/DecimalJdbcType.java ; `.../java/BigDecimalJavaType.java` ; https://raw.githubusercontent.com/pgjdbc/pgjdbc/REL42.7.14/pgjdbc/src/main/java/org/postgresql/util/ByteConverter.java ; https://www.postgresql.org/docs/18/datatype-numeric.html |
| F11 | Read Committed, `SELECT FOR UPDATE`: "it will attempt to apply its operation to the updated version of the row. The search condition … is re-evaluated … In the case of SELECT FOR UPDATE … it is the updated version of the row that is locked and returned to the client." Also: "will then lock and return the updated row (or no row, if the row was deleted)" | https://www.postgresql.org/docs/18/transaction-iso.html ; https://www.postgresql.org/docs/18/explicit-locking.html |
| F12 | Source: `ExecLockRows` sets `TUPLE_LOCK_FLAG_FIND_LAST_VERSION` when `!IsolationUsesXactSnapshot()`. `table_tuple_lock` gives `TM_Ok` with `tmfd.traversed` → `epq_needed` → `EvalPlanQualNext` rechecks the quals on the latest version. `case TM_Deleted:` "/* tuple was deleted so don't return it */ goto lnext;". README: the recheck uses "the same rows from these relations that were joined" (here the `m` row), and for SELECT FOR UPDATE it "lock[s] the modified tuple and return[s] results based on that version" | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c ; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| F13 | Each Read Committed statement takes a new snapshot: "two successive SELECT commands can see different data…"; "subsequent commands in the same transaction will see the effects of the committed concurrent transaction" | transaction-iso.html |
| F14 | Locking in a join: "the rows locked are those that contribute to returned join rows"; "only rows coming from those tables are locked; any other tables … are simply read as usual". `ExecLockRows` pulls rows with `ExecProcNode(outerPlan)`, so a non-member (no join row) locks nothing and does not wait | https://www.postgresql.org/docs/18/sql-select.html (The Locking Clause); nodeLockRows.c |
| F15 | A foreign key check takes `FOR KEY SHARE OF x` (`RI_FKey_check`), which conflicts with `FOR UPDATE` (Table 13.3) | https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/utils/adt/ri_triggers.c ; explicit-locking.html |
| F16 | Persistence context: `EntityInitializerImpl`: "The entity is already part of the persistence context, so let's figure out the loaded state and only run sub-initializers if necessary". The row's columns do not overwrite a managed instance | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/sql/results/graph/entity/internal/EntityInitializerImpl.java |
| F17 | `Hibernate.isInitialized(Object)` ("Determines if the given proxy or persistent collection is initialized"); `SessionStatistics.getEntityCount()/getEntityKeys()/getCollectionCount()`; `Session.getStatistics()` (seen in a summary only; the compile in `ItemLoadTest` confirms it) | https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/Hibernate.java ; `.../stat/SessionStatistics.java` ; `.../Session.java` |

**What Jackson does with a `BigDecimal quantity`** (F2–F5):

| Input | Today | After the change |
|---|---|---|
| `"1.5"` | 1.5 | 400 (`MismatchedInputException`) |
| `""` | **null, so the default 1** | 400 (`InvalidFormatException`) |
| `"  "` | null | 400 (the blank string takes the EmptyString action) |
| `true` | 400 already (`handleUnexpectedToken`) | 400 unchanged |
| `null` | null → default 1 (ADR-007) | unchanged |
| `1`, `1.5`, `1e2` | accepted | accepted (int→Float shape `Integer` left as is) |

Boolean→Fail is still set for Float and Integer, as ADR-005 says. It changes nothing today (F2, F6), and it guards against a future deserializer that would consult it. The setting on `LogicalType.Float` also covers `double`/`float`, and on `Integer` it covers `int`/`long`/`BigInteger`. No body has such a field today; `delta` comes in 1e-2. Path variables use Spring's conversion, not Jackson, so they are unaffected.

**Why the persistence context cannot return a stale `WeekList`.**
- The add transaction is new per request (`open-in-view: false`, `@Transactional` on the service method).
- The locking query is the first statement in it that touches `week_lists` or `items`.
- Validation runs earlier but touches no repository. `CurrentUser` is resolved before the transaction, in its own repository call, and loads no list.
- So no `WeekList` or `Item` is managed when the native query maps its row, and F16's "already managed" branch cannot happen.
- The items collection is lazy and is loaded by a new statement on first access in `addItem`, which runs after the lock (F13).
- `ItemLoadTest` proves this: right after the lock, `SessionStatistics.getEntityKeys()` holds exactly the one `WeekList`, and `Hibernate.isInitialized(list.items)` is false.

## Files: main code (`backend/src/main/java/io/github/shtaigen/reshima/`)
| File | Change |
|---|---|
| `list/ItemStatus.java` (new) | `NEEDED, BOUGHT` (V1 `ck_items_status`, l.97) |
| `list/Unit.java` (new) | `PCS, PACK, KG, G, L, ML` (BR-05, V1 l.93) |
| `list/Category.java` (new) | `PRODUCE, DAIRY_EGGS, MEAT_FISH, BAKERY, DRY_GOODS, FROZEN, DRINKS, HOUSEHOLD, HYGIENE, OTHER`, in requirements section 5 order (= NFR-05 order; V1 l.94–96) |
| `list/OnDuplicate.java` (new) | `ADD_SEPARATE` only (ADR-007, ADR-009) |
| `list/Item.java` (new) | Entity, field table below. Package-private getters; created only by `WeekList.addItem` |
| `list/WeekList.java` | + `@OneToMany(mappedBy = "list", cascade = CascadeType.PERSIST) private List<Item> items = new ArrayList<>()` (lazy by default for `@OneToMany`). + `addItem(NewItem, @Nullable OnDuplicate, long callerId, String callerName, Instant now)` returning the new `Item`; it throws `ConflictException(LIST_ARCHIVED)`, or `DuplicateItemException(existing)`. + package-private getters. `active(..)` unchanged, so `GroupService.create` is unchanged |
| `list/NewItem.java` (new) | Record of validated values: `name` (stripped), `nameNormalized`, `quantity` (scale 2), `unit`, `category`, `note` (nullable) |
| `list/DuplicateItemException.java` (new) | A package-private `RuntimeException` (no message, no stack trace) carrying the existing `Item`. The domain signal for BR-06; the service turns it into the 409 |
| `list/ItemName.java` (new) | `normalize(String)`: ADR-009, the four steps in order. The one place this is done (BR-13) |
| `list/ItemInput.java` (new) | The ADR-007 validation: messages as constants, order `name` → `quantity` → `note`, within each field as in the ADR. Throws `InvalidFieldException(field, message)` (one `errors` entry). Pure Java, no DB |
| `list/ItemOrder.java` (new) | `Comparator<Item>`: `category.ordinal()`, then NEEDED before BOUGHT (explicit rank, not alphabetical), then `createdAt`, then `id` (NFR-05) |
| `list/AddItemRequest.java` (new) | `record(@Nullable String name, @Nullable BigDecimal quantity, @Nullable Unit unit, @Nullable Category category, @Nullable String note, @Nullable OnDuplicate onDuplicate)` |
| `list/ItemResponse.java` (new) | `record(id, name, quantity, unit, category, note, status, addedById, addedByName, createdAt, boughtById, boughtByName, boughtAt, updatedAt, version)` + package-private `static from(Item)` |
| `list/ActiveListResponse.java` (new) | `record(id, startedAt, closesAt, revision, List<ItemResponse> items)` |
| `list/WeekListRepository.java` | + `lockForCaller(listId, groupId, caller)` and `findActiveForCaller(groupId, caller)`, both native (SQL below) |
| `list/ListService.java` (new) | `active(caller, groupId)` and `addItem(CurrentUser, groupId, listId, AddItemRequest)`. Constants `DEFAULT_QUANTITY = BigDecimal.ONE`, `DEFAULT_UNIT = PCS`, `DEFAULT_CATEGORY = OTHER` (ADR-007, ADR-003). Time is `clock.instant().truncatedTo(MICROS)` |
| `list/ListController.java` (new) | Both endpoints. `@ResponseStatus`, and `@ApiResponse` with `ProblemResponses` (GET: 400, 401, 404; POST: 400, 401, 404, 409). `Location` is `/api/groups/{g}/lists/{l}/items/{id}` |
| `common/error/ConflictCode.java` | + `DUPLICATE` (BR-06), `LIST_ARCHIVED` (BR-12) |
| `common/error/ProblemTexts.java` | + `DUPLICATE = "An item with this name is already on the list."`, `LIST_ARCHIVED = "This week's list is closed."`; `forConflict` switch |
| `common/error/ConflictException.java` | + `Map<String, Object> members` (immutable, default empty) and a constructor `ConflictException(ConflictCode, Map<String, Object>)` |
| `common/error/Problems.java` | `conflict(code, members)`: `code` first, then each member as a property. `conflict(code)` delegates with an empty map |
| `common/error/ApiExceptionHandler.java` | `Problems.conflict(conflict.code(), conflict.members())`. Still not logged |
| `common/json/StrictJsonTypesConfig.java` | + `withCoercionConfig(LogicalType.Integer, …)` and `(LogicalType.Float, …)`: `String`, `EmptyString`, `Boolean` → `Fail`. Javadoc gains the strings-for-numbers paragraph (ADR-005) |
| `backend/CLAUDE.md` | A short "Lists and items" section (below) and one line in Security and errors on strict numbers |

**How the payload travels without exposing entities (prompt item 6).**
1. `WeekList.addItem` throws `DuplicateItemException(existing)`, a `list/` type.
2. `ListService` catches it and throws `new ConflictException(DUPLICATE, Map.of("duplicate", ItemResponse.from(e.existing())))`.
3. `ConflictException` carries only the DTO record, and `Problems.conflict` puts it into the `ProblemDetail` properties.
4. Spring's ProblemDetail Jackson mixin writes the properties with the same `JsonMapper` as the list response, so `duplicate` is serialized exactly like an `item`.

`LIST_ARCHIVED` uses the existing constructor and so has no extra members. `common/` does not depend on `list/`, and the entity never leaves `ListService`.

### `Item` fields (V1 `items`, lines 73–100)
| Field | Column (V1 line) | Null | Mapping / source |
|---|---|---|---|
| `Long id` | `id` (74) | no | `@Id @GeneratedValue(IDENTITY)` (ADR-003) |
| `WeekList list` | `list_id` (75) | no | `@ManyToOne(fetch = LAZY, optional = false) @JoinColumn(name = "list_id", nullable = false, updatable = false)` (ADR-004) |
| `String name` | `name varchar(100)` (76) | no | stripped, as typed (BR-04) |
| `String nameNormalized` | `name_normalized text` (77) | no | ADR-009; may be `""` |
| `BigDecimal quantity` | `numeric(6,2)` (78) | no | `precision = 6, scale = 2`; stored with `setScale(2, UNNECESSARY)` after validation, so the 201 body is like the stored value (ADR-007 "as stored", F9) |
| `Unit unit` | `varchar(4)` (79) | no | `@Enumerated(STRING)` (ADR-003) |
| `Category category` | `varchar(10)` (80) | no | `@Enumerated(STRING)` |
| `String note` | `varchar(200)` (81) | yes | null when empty after strip (BR-04) |
| `ItemStatus status` | `varchar(6)` (82) | no | `@Enumerated(STRING)`; NEEDED on add (IT-01) |
| `Long addedBy` | `added_by` (83) | yes | id, not an association (project pattern); `updatable = false`; SET NULL in the DB (BR-08) |
| `String addedByName` | `varchar(100)` (84) | no | `CurrentUser.displayName()`; `updatable = false` (BR-08) |
| `Instant createdAt` | `timestamptz` (85) | no | `updatable = false`; clock, µs (ADR-003) |
| `Long boughtBy` | `bought_by` (86) | yes | null on add (1e-2 sets it) |
| `String boughtByName` | `varchar(100)` (87) | yes | null on add |
| `Instant boughtAt` | `timestamptz` (88) | yes | null on add |
| `Instant updatedAt` | `timestamptz` (89) | no | = `createdAt` on insert (ADR-003) |
| `long version` | `bigint default 0` (90) | no | plain column, 0. `@Version` belongs to the edit step (1e-3, ADR-008), as with `Group.version` |

### `addItem` (unit-testable, ADR-004 / ADR-007 step 2)
1. `status != ACTIVE` → `ConflictException(LIST_ARCHIVED)` (BR-12, checked before the duplicate).
2. If `onDuplicate == null`: the first of `items` with `status == NEEDED && nameNormalized.equals(new)`, ordered by `createdAt, id` → `DuplicateItemException` (BR-06).
3. A new `Item` (NEEDED, `createdAt = updatedAt = now`, `version` 0, `addedBy`, `addedByName`), `items.add(item)`, `revision++` (ADR-008). Return the item.

`ListService.addItem`:
- `ItemInput.validate(...)` (400s, no DB);
- `lockForCaller` (404);
- `list.addItem(...)`;
- `weekLists.flush()` (cascade PERSIST inserts the item and the IDENTITY gives its id; the revision update);
- `ItemResponse.from(item)`.

### `ItemName.normalize` (ADR-009, in this order)
1. `Normalizer.normalize(s, NFKC)`.
2. Remove each code point in U+0591..U+05C7 with `Character.getType(cp) == NON_SPACING_MARK`.
3. `strip()`, then replace runs of `Character.isWhitespace` with one U+0020 (a code-point loop, no regex ambiguity).
4. `toLowerCase(Locale.ROOT)`.

### `ItemInput` (ADR-007 validation, before any query)
- `name`: null → `""`; `strip()`; then in order:
  - empty → `must not be blank`;
  - more than 100 code points → `must be at most 100 characters`;
  - contains `\0` → `must not contain NUL characters`.
- `quantity`: null → `DEFAULT_QUANTITY`; then in order:
  - `<= 0` → `must be greater than 0`;
  - `> 9999` → `must be at most 9999`;
  - `stripTrailingZeros().scale() > 2` → `must have at most 2 decimal places`.
  - Then `setScale(2, UNNECESSARY)`.
- `note`: null stays null; `strip()`; empty → null; then in order:
  - more than 200 code points → `must be at most 200 characters`;
  - contains `\0` → `must not contain NUL characters`.
- Unit and category default to `PCS` and `OTHER`.

NUL never reaches PostgreSQL, and no CHECK can fail on our data. So a "Failing row contains (…)" message with the item name can never land in a 500 log.

## SQL touching list or item data (where membership is checked)
1. **Add, step 1 (lock):** ADR-007 literal, native, mapped to `WeekList`. **Membership: the `join memberships m … and m.user_id = :caller`**; the group in `l.group_id = :groupId`.
   ```sql
   select l.* from week_lists l
   join memberships m on m.group_id = l.group_id and m.user_id = :caller
   where l.id = :listId and l.group_id = :groupId
   for update of l
   ```
2. **Add, items load:** Hibernate's lazy load of `WeekList.items`, a new statement after the lock. Expected form: `select i1_0.list_id,i1_0.id,… from items i1_0 where i1_0.list_id=?`. The exact text is copied from the test log into the report. Runs only for a list returned by 1, which already checked membership.
3. **Add, insert:** Hibernate `insert into items (…) values (…) returning id` (IDENTITY), for the locked list.
4. **Add, revision:** Hibernate `update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?` on the locked row.
5. **View, list:** native. **Membership in the join**; `no row → 404`.
   ```sql
   select l.* from week_lists l
   join memberships m on m.group_id = l.group_id and m.user_id = :caller
   where l.group_id = :groupId and l.status = 'ACTIVE'
   ```
6. **View, items:** the same lazy load as 2, a second statement after 5. Sorted in Java by `ItemOrder`.

Every query is native SQL on `memberships`, so `list/` imports nothing from `group/` (ADR-004).

## Tests: helper split (ADR-016)
| File | Change |
|---|---|
| `support/DataApiTest.java` (new, public abstract, extends `ApiTest`) | Moved from `GroupApiTest`: `NOT_FOUND`, `FORBIDDEN`, `BAD_REQUEST`, `INTERNAL_ERROR`, `JSON`, `jdbc`, `TestUser` (public record), `newUser`, `createGroup`, `createGroupRequest`, `addMember(…, Role, …)` (`Role` is public), `json`, `body`, `count`, `instant`, and `state(groupId)` extended with `select i.* from items i join week_lists l on l.id = i.list_id where l.group_id = ? order by i.id`. Moved from `GroupLockTestSupport`: `WAIT_SECONDS`, `dataSource`, lazy single-thread pool (shut down `@AfterEach`), `submit`, `result`, `awaitBlockedBy(LockHolder)`, `holder()` |
| `support/LockHolder.java` (new, public) | The holder transaction moved from `GroupLockTestSupport.Holder` (own connection, `lock_timeout` 15 s, `pid`, `execute`, `commit`, `rollback`, `isOpen`, `close`) |
| `group/GroupApiTest.java` | Extends `DataApiTest`. Keeps `LAST_ADMIN`, role, member and invite helpers, `roleOf`, `membershipsOf` |
| `group/GroupLockTestSupport.java` | Deleted (its content moved) |
| `group/MembershipLockTest.java`, `group/InviteLockTest.java` | `extends GroupApiTest`; `new Holder()` → `holder()`, type `LockHolder`. Test bodies are otherwise unchanged |

The other group tests stay unchanged; they still see the same members through inheritance. The context set is unchanged: same annotations, no new `@TestBean`.

## Tests: new (`backend/src/test/java/.../list/`)
- **`ListApiTest`** (abstract, extends `DataApiTest`): `activeListId(group)`, `getActive`, `addItem(user, group, list, json)`, `insertItem(list, name, normalized, status, createdAt, addedBy…)` via SQL (BOUGHT with `bought_*` set), `archive(listId, closedAt)` + `insertActiveList(group)` via SQL respecting the V1 checks, `itemRows(list)`, `revision(list)`, and `DUPLICATE_BODY(itemJson)` / `LIST_ARCHIVED` constants.
- **`ItemNameTest`** (unit, BR-13/ADR-009):
  - `ＭＩＬＫ` → `milk`;
  - `"  Milk \t\n Bread  "` → `milk bread`;
  - U+00A0 between words → a space;
  - `חָלָב` = `חלב`;
  - U+FB2A → `ש`;
  - maqaf U+05BE kept;
  - `МОЛОКО` → `молоко`;
  - `İ` → `i̇` (`Locale.ROOT`, documented);
  - marks only → `""`.
- **`WeekListTest`** (unit, BR-12/BR-06/ADR-008):
  - ARCHIVED + duplicate → `LIST_ARCHIVED`;
  - NEEDED duplicate → `DuplicateItemException` with the first by `createdAt, id` (ids set with `ReflectionTestUtils`);
  - BOUGHT same name → added;
  - `ADD_SEPARATE` with and without a duplicate → added;
  - `revision` +1 only when added, unchanged on both 409s;
  - new item fields (NEEDED, times, version 0).
- **`ItemOrderTest`** (unit, NFR-05): enum order equals the section 5 list; every category; NEEDED before BOUGHT within a category; equal `createdAt` ordered by `id`.
- **`ItemLoadTest`** (`@SpringBootTest @Transactional`, same config as `SchemaConstraintsTest`): after `lockForCaller` the session has exactly one entity (the `WeekList`) and `Hibernate.isInitialized(items)` is false. After `addItem` the items are loaded.
- **`ActiveListTest`** (GET, FR-12):
  - STRICT fields for a fresh group (`items: []`);
  - order across categories and statuses (inserted directly);
  - a BOUGHT item shows `boughtById/Name/At`;
  - a deleted author → `addedById` null, `addedByName` kept;
  - `quantity` 1 stored → `1.00`;
  - ARCHIVED lists of the group (with items) are never returned;
  - a non-member and a missing group get the same 404 body, and a member gets 200.
- **`AddItemTest`** (POST success, FR-13):
  - 201, `Location`, STRICT body;
  - DB row: every column (stripped `name`, `name_normalized`, `quantity` 2.50, defaults PCS/OTHER/1.00 for missing and for null fields, `note` `"   "` → null, NEEDED, `added_by`, `added_by_name`, `created_at` = `updated_at` = `CLOCK` truncated to µs, `version` 0, `bought_*` null);
  - `revision` +1;
  - `1e2` → `100.00`; `1.500` → `1.50`;
  - an ACTIVE list past `closes_at` → 201 (ADR-007);
  - `GET` on the `Location` → 404 with the ordinary STRICT body `{"title":"Not Found","status":404,"detail":"Not found."}` (ADR-007: 404 until 1e-3).
- **`AddItemValidationTest`** (BR-04, BR-05, ADR-005). Each case: STRICT body, no item, `revision` unchanged, and the request with the cause removed → 201.
  - name: blank, null, missing; 100 / 101 code points (also with surrogate pairs); NUL;
  - quantity: 0, −1, 0.01 ok, 9999 ok, 9999.01, 1.001, `1.500` ok, `1e2` ok, `1e999999999` → `must be at most 9999`, `1e-999999999` → `must have at most 2 decimal places` and completes quickly (`assertTimeoutPreemptively`, a few seconds; F8: `stripTrailingZeros` on a one-digit unscaled value);
  - note: 200 / 201 code points; NUL;
  - order: blank name + quantity 0 → only `name`; bad quantity + long note → only `quantity`;
  - `{"quantity":"1.5"}`, `""`, `"  "`, `true` → 400 without `errors`;
  - unknown, lower-case and numeric-string `unit`/`category`/`onDuplicate` → 400 without `errors`;
  - a non-member with an invalid body → 400.
- **`DuplicateItemTest`** (BR-06, ADR-009):
  - 409 STRICT body with `duplicate`; nothing written; `revision` unchanged;
  - `"  MILK "` vs `milk`, and niqqud;
  - BOUGHT is not a duplicate;
  - an item of an ARCHIVED list is not a duplicate;
  - several NEEDED → the first by `created_at, id` (equal `created_at`);
  - `ADD_SEPARATE` → two rows.
- **`ListAccessTest`** (BR-01): add by a non-member; a missing list id; another group's list while a member of both → 404, no item in either list, the same request on its own group → 201.
- **`ListArchivedTest`** (BR-12): 409 `LIST_ARCHIVED` STRICT body, nothing written; archived and with a duplicate → `LIST_ARCHIVED`.
- **`ListLockTest`** (ADR-007, holder plus `pg_blocking_pids`, bounded waits):
  - the add waits on `select … from week_lists … for update`, then completes;
  - the holder locks the list and inserts a NEEDED same-name item, then commits → 409 `DUPLICATE` with the holder's item, one row (plus a rollback variant → 201);
  - the holder locks, archives (status, `closed_at`) and inserts a new ACTIVE list, then commits → 409 `LIST_ARCHIVED`, no item in either list;
  - the holder deletes the group, then commits → 404 (not 500);
  - a non-member's add does not wait → 404 while the holder is open.
- **`ListLogTest`** (NFR-02, `OutputCaptureExtension`): no item name or note in the output of a 201, a 409, or a 400.
- **`ListApiDocsTest`** (NFR-08): GET 200/400/401/404, POST 201/400/401/404/409, each 4xx `application/problem+json`.

## Mutations (scratch run, one at a time, restored with a SHA-256 check, as in 1d)
| # | Mutation | Expected to fail |
|---|---|---|
| M1 | lock query `(m.user_id = :caller or true)` | `ListAccessTest` non-member add (201 + row instead of 404); `ListLockTest` non-member does not wait |
| M2 | view query `(m.user_id = :caller or true)` | `ActiveListTest` non-member 404 (200 with items) |
| M3 | lock query `(l.group_id = :groupId or true)` | `ListAccessTest` another group's list (201, item lands in group B) |
| M4 | `addItem` status check removed (`… && false`) | `ListArchivedTest` (201, or 409 DUPLICATE) and `WeekListTest` |
| M5 | duplicate check `(status == NEEDED \|\| true)` | `DuplicateItemTest` BOUGHT not a duplicate (409 instead of 201) and `WeekListTest` |
| M6 | `for update of l` removed | `ListLockTest` duplicate race (201, two rows) and archive race (item in the archived list or 500) |

## `backend/CLAUDE.md` additions (brief, references only)
- Lists and items (ADR-004, ADR-007, ADR-009):
  - `WeekList` is the aggregate root; item changes go through it and load it with the list lock first.
  - The list lock is a native literal `for update of l` joined with the caller's membership; no re-read is needed (ADR-007).
  - Name normalization only in `ItemName.normalize`.
  - `list/` checks membership in its own SQL, with no `group/` imports.
- Security and errors: strings, empty strings and booleans into numbers are 400 (ADR-005, `StrictJsonTypesConfig`).

## Verification
- `.\mvnw.cmd -B verify` in `backend/`. Expect 207 existing tests plus the new ones, all green, and an unchanged context count.
- One run with `-Dlogging.level.org.hibernate.SQL=DEBUG` on `ListLockTest` and `ActiveListTest`, to copy the emitted locking SQL and the items load into the report.
- Mutations M1–M6 as above; then a final `clean verify` on the restored tree.
- Report to `prompts/1e-1-report.md`. No commit. `docs/decisions.md` status updates (ADR-004/005/007/009 "Planned until 1e-1") are left for your docs commit, as in 1d.
