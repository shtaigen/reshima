# Step 1d plan: invites (revision 2)

Prompt: `prompts/1d-invites.md`. Its last line reads "End of prompt: step 1d, invites."

## Context
Step 1d implements invites as ADR-007 "Invites API" sets them out (FR-06, FR-07, BR-15), with errors per ADR-005:
- create, list and revoke, ADMIN only;
- join by code, any user.

There is no share link, no settings and no items. V1 already has `invites`, so there is no migration.

Create and revoke reuse the 1c group lock (steps 1 and 2). Join locks the group through the invite, then reads the invite again.

Revision 2: Q1 (non-string `code`) was decided in commit 52f4042. ADR-005 "Wrong JSON types" says coercion from integer, float and boolean into textual and enum types is off globally. ADR-007 adds that a non-string `code` is 400.

Revision 3: Q2 (a numeric string into an enum) was decided in ADR-005 "Wrong JSON types", last sentence, as option (a). `EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS` is enabled in the same customizer. No open questions remain.

## Facts checked (with sources)
| Fact | Source |
|---|---|
| Boot 4.2.0 manages: Jackson 3.1.8, Hibernate 7.4.15.Final, Spring Framework 7.1.0, Spring Data 2026.1.0 (spring-data-jpa 4.2.0), logback 1.6.6 | `spring-boot-dependencies-4.2.0.pom` (local `.m2`, lines 71/82/83; https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom); spring-data-bom-2026.1.0.pom |
| Read Committed, deleted row: "If the first updater commits, the second updater will ignore the row if the first updater deleted it". Executor: `case TM_Deleted:` → "/* tuple was deleted so don't return it */ goto lnext;". So a join that waited on a deleted group gets no row → 404 | https://www.postgresql.org/docs/18/transaction-iso.html ; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c |
| Joined rows that are not locked are stale. The docs say the command "does not see effects of those commands on other rows in the database". In `ExecLockRows` (Read Committed, `TUPLE_LOCK_FLAG_FIND_LAST_VERSION`), EvalPlanQual runs only `if (tmfd.traversed)`, that is, only if the locked `groups` row itself was updated. A holder that only locked `g` causes no EPQ, so the `invites` row is the one read at statement start. Even with EPQ, the README says: "use the same rows from these relations that were joined to the locked rows … re-fetching that TID". This is why join step 2 exists | same docs page; nodeLockRows.c; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| FOR UPDATE conflicts with FOR KEY SHARE. The FK check takes `FOR KEY SHARE OF x` | https://www.postgresql.org/docs/18/explicit-locking.html ; `ri_triggers.c` REL_18_STABLE |
| `ON CONFLICT DO NOTHING` "simply avoids inserting a row", and "Only rows that were successfully inserted or updated will be returned". An error aborts the transaction ("ROLLBACK TO is the only way to regain control …") | https://www.postgresql.org/docs/18/sql-insert.html ; https://www.postgresql.org/docs/18/tutorial-transactions.html |
| A Spring Data native `@Query` without `@Modifying` runs `SingleEntityExecution` → `getSingleResultOrNull()`, and null becomes `Optional.empty()`. `@Modifying` allows only void/int/long. Hibernate `NativeQueryImpl.doList` runs `executeQuery()` with no SQL-type check, so `INSERT … RETURNING` works. **No Hibernate doc states this; it is source only**, and the tests prove it. Hibernate auto-flushes the whole session before a native query without query spaces | spring-data-jpa 4.2.0 `AbstractJpaQuery`, `JpaQueryExecution`; spring-data-commons 4.2.0 `null-handling.adoc`; hibernate-orm 7.4.15 `NativeQueryImpl.java`, `DeferredResultSetAccess` |
| **String fields** (Jackson 3.1.8). `_parseString` asks `findCoercionAction(LogicalType.Textual, …)` for `ID_NUMBER_INT`, `ID_NUMBER_FLOAT` and `ID_TRUE`/`ID_FALSE`. With `Fail` it calls `_checkCoercionFail` → `reportBadCoercion` → `InvalidFormatException`. The default in `CoercionConfigs` is `_defaultAction = TryConvert`, and `ALLOW_COERCION_OF_SCALARS` gates only `_isScalarType` (Float, Integer, Boolean, DateTime), not Textual. **So today 1234567890, 1.5 and true are read as text.** An object or array → `MismatchedInputException` → 400 already | base URL `https://raw.githubusercontent.com/FasterXML/jackson-databind/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/`, files `deser/jdk/StringDeserializer.java`, `deser/std/StdDeserializer.java`, `cfg/CoercionConfigs.java`, `MapperFeature.java` |
| **Enum fields, integer.** `EnumDeserializer.deserialize`: `VALUE_NUMBER_INT` → `_fromInteger`. There, `act = ctxt.findCoercionAction(logicalType(), handledType(), CoercionInputShape.Integer)`; with `Fail` it falls through to `_checkCoercionFail(… "Integer value (" + index + ")")` → `InvalidFormatException`. `FAIL_ON_NUMBERS_FOR_ENUMS` is in `cfg/EnumFeature.java`: "Feature is disabled by default". `CoercionConfigs.findCoercion` checks it only after the per-type config. `Enum` is not in `_isScalarType`, so its default is `TryConvert`. **So today `{"role":0}` → index 0 = `ADMIN`** | `deser/jdk/EnumDeserializer.java`, `cfg/EnumFeature.java`, `cfg/CoercionConfigs.java` (same base URL) |
| **Enum fields, float and boolean.** `deserialize` has no branch for them. They go to `_deserializeOther` → `ctxt.handleUnexpectedToken(...)`, so they already fail today (400) and no coercion config is consulted. The setting is still made explicit for them, as ADR-005 asks | `deser/jdk/EnumDeserializer.java` |
| **Per-type configuration.** `MapperBuilder.withCoercionConfig(LogicalType forType, Consumer<MutableCoercionConfig> handler)` and `MutableCoercionConfig.setCoercion(CoercionInputShape, CoercionAction)` exist. The per-type config is looked up before the global defaults, before `ALLOW_COERCION_OF_SCALARS` and before `FAIL_ON_NUMBERS_FOR_ENUMS` | `cfg/MapperBuilder.java`, `cfg/MutableCoercionConfig.java`, `cfg/CoercionConfigs.java` |
| Boot 4.2.0: `org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer`, with `void customize(JsonMapper.Builder jsonMapperBuilder)`. `JacksonAutoConfiguration.jsonMapperBuilder(ObjectProvider<JsonMapperBuilderCustomizer> customizers, …)` applies `customizers.orderedStream()`. MVC's converter is `new JacksonJsonHttpMessageConverter(this.jsonMapper)` with the auto-configured `JsonMapper` bean, so the customizer reaches request bodies | local sources jars: `spring-boot-jackson-4.2.0-sources.jar` (`JsonMapperBuilderCustomizer.java` l.18/24, `JacksonAutoConfiguration.java` l.113–116); `spring-boot-http-converter-4.2.0-sources.jar` (`JacksonHttpMessageConvertersConfiguration.java` l.33/43/74) |
| **Numeric string into an enum.** `_fromString` misses the name, then `_deserializeAltString` runs: `if (!ctxt.isEnabled(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS) && !_isFromIntValue)`, then `ALLOW_COERCION_OF_SCALARS`, then `_enumsByIndex[index]`. **No coercion config is consulted. So by default `{"role":"0"}` → `ADMIN` and `{"role":"1"}` → `MEMBER`.**<br>**With `FAIL_ON_NUMBERS_FOR_ENUMS` on**, the index block is skipped. `useDefaultValueForUnknownEnum` is false (no `@JsonEnumDefaultValue`) and `useNullForUnknownEnum` is false (`EnumFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL(false)`, `READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE(false)`: "Feature is disabled by default"). It ends at `return ctxt.handleWeirdStringValue(_enumClass(), name, "not one of the values accepted for Enum class: %s", lookup.keys());`. `DeserializationContext.handleWeirdStringValue` runs the problem handlers (we have none), then `throw weirdStringException(value, targetClass, msg);`.<br>That is **the same final line an unknown name like `"OWNER"` or `"admin"` reaches.** 1c's `MemberChangesTest` already shows that path is 400 without `errors`. The source of `weirdStringException` (said to return `InvalidFormatException`) was only summarised by the fetch; the new test confirms the 400 | `deser/jdk/EnumDeserializer.java`, `DeserializationContext.java`, `cfg/EnumFeature.java` (same base URL) |
| `OutputCaptureExtension` / `CapturedOutput` live in `org.springframework.boot.test.system` and capture System.out/err globally. The logback `ConsoleTarget` writes through `System.out` on each write (from source, no doc note) | spring-boot v4.2.0 `OutputCaptureExtension.java`; logback v_1.6.6 `ConsoleTarget` |
| `@TestBean`: the factory is static with no arguments, and its return type must be compatible with the field type (a subclass is allowed). Fields in a superclass are found. The same name and type give one shared context | https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-testbean.html ; Framework v7.1.0 `TestBeanOverrideProcessor`, `BeanOverrideUtils` |

## Design

### Strict JSON types: `common/json/StrictJsonTypesConfig.java` (new; ADR-005 "Wrong JSON types")
`@Configuration` with one `@Bean JsonMapperBuilderCustomizer strictJsonTypes()`:
```java
builder -> builder
    .withCoercionConfig(LogicalType.Textual, c -> c
        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
    .withCoercionConfig(LogicalType.Enum, c -> c /* same three shapes → Fail */)
    .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)   // "0", "1" are unknown values, not indexes
```
`FAIL_ON_NUMBERS_FOR_ENUMS` is a separate line, so a mutation can remove only it.
- Effect: an `InvalidFormatException` becomes `HttpMessageNotReadableException`, which the existing advice turns into 400 without `errors`. No new handler is needed.
- Scope: deserialization only. Response serialization, the token checks (Nimbus) and springdoc's own mapper are unaffected.

### Entity `group/Invite.java` (ADR-003, V1 lines 40–52; `ddl-auto: validate`)
| Field | Column | Nullability | Source |
|---|---|---|---|
| `Long id` | `id`, IDENTITY | not null (PK) | V1 l.41 |
| `Long groupId` | `group_id`, `updatable=false` | not null | V1 l.42 |
| `String code` | `code`, length 16, `updatable=false` | not null | V1 l.43; ADR-003 |
| `Long createdBy` | `created_by`, `updatable=false` | nullable (`on delete set null`) | V1 l.44 |
| `Instant createdAt` | `created_at`, `updatable=false` | not null | V1 l.45 |
| `Instant expiresAt` | `expires_at`, `updatable=false` | not null | V1 l.46; ADR-007 |
| `Instant revokedAt` | `revoked_at` | nullable | V1 l.47 |

The entity has ids, no associations, and only a protected no-arg constructor; it is never inserted through JPA. It is used only by revoke, which loads it and sets `revokedAt` (dirty check). It never leaves the service.

### Shared group lock (reuse, not a copy)
The private `GroupService.lockGroupAndReadCallerRole` moves into a new package-private `@Component group/GroupLock` with one method, `Role lockAndReadCallerRole(long groupId, long caller)` (steps 1 and 2, unchanged queries). `GroupService` and `InviteService` both call it. Its behaviour is unchanged, and `MembershipLockTest` checks that.

### Code: `group/InviteCode.java` and `group/InviteCodeGenerator.java`
- `InviteCode` is public, final and static:
  - `ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"` and `LENGTH = 10`;
  - `Optional<String> normalize(@Nullable String raw)`: remove U+0020 and `-`, then `toUpperCase(Locale.ROOT)`, then `I`,`L` → `1` and `O` → `0`;
  - the result is present only if it is exactly 10 chars, all in `ALPHABET`.
- `InviteCodeGenerator` is a public `@Component("inviteCodeGenerator")`, non-final:
  - `private final SecureRandom random = new SecureRandom()`;
  - `public String next()`: 10 × `ALPHABET.charAt(random.nextInt(32))`.
- Reading notes:
  - "spaces" is literally U+0020. A tab or NBSP fails the alphabet check → 404.
  - With `Locale.ROOT`, `ı` (U+0131) upper-cases to `I` and then maps to `1`, and `ſ` becomes `S`. That follows the ADR's order and is harmless (it gives no extra guessing power). I will document it in a unit test.

### Service `group/InviteService.java` (`Clock`; `now = clock.instant().truncatedTo(MICROS)`; `static final Duration LIFETIME = Duration.ofDays(7)`, `MAX_ATTEMPTS = 3`)
- **create(caller, groupId)** `@Transactional`:
  1. `groupLock.lockAndReadCallerRole` (no row → 404); not ADMIN → 403.
  2. Up to 3 times: `code = generator.next()`, then `invites.insertIfCodeFree(groupId, code, caller, now, now+7d)`. The first id returned → `InviteResponse(id, code, now, expiresAt)`.
  3. After 3 empty results → `throw new IllegalStateException("No free invite code after 3 attempts")`. The text is fixed, with no code; the catch-all gives a 500.
- **list(caller, groupId)** `readOnly`:
  1. `memberships.findCallerRole` (1c, native, no lock). Empty → 404; MEMBER → 403.
  2. Then `invites.findUsable(groupId, now)`.
- **revoke(caller, groupId, inviteId)** `@Transactional`:
  1. Lock and role; not ADMIN → 403.
  2. `invites.findInGroup(inviteId, groupId)` → 404.
  3. `revokedAt == null` → set `now`; otherwise do nothing (204 either way).
- **join(caller, rawCode)** `@Transactional`:
  1. `InviteCode.normalize` empty → 404, with no query.
  2. Step 1: `invites.lockGroupThroughInvite(code)` → groupId, or 404.
  3. Step 2: `invites.findUsableByCode(code, now)` empty → 404.
  4. Step 3: `memberships.findCallerRole(groupId, caller)` present → `groups.findForCaller(groupId, caller)` (200, no write).
  5. Step 4: `memberships.save(new Membership(groupId, caller, MEMBER, now))`, then `groups.findForCaller` (the JPQL query auto-flushes the insert first).

Nothing logs the code, and no exception carries it. `NotFoundException` and `IllegalStateException` have fixed or no messages.

### Controller `group/InviteController.java` (full paths per method; `CurrentUser` with `@Parameter(hidden = true)`; `@ResponseStatus` + `@ApiResponse` per 1c)
- `POST /api/groups/{groupId}/invites`: no `@RequestBody`, so a body is ignored. Returns 201 with `Location: /api/groups/{groupId}/invites/{id}`. 4xx: 400, 401, 403, 404.
- `GET /api/groups/{groupId}/invites`: 200. 4xx: 400, 401, 403, 404.
- `DELETE /api/groups/{groupId}/invites/{inviteId}`: 204. 4xx: 400, 401, 403, 404. A `GET` on this path gives 405 from Spring, because only DELETE is mapped.
- `POST /api/invites/join`: `@RequestBody JoinRequest`. A null `code` → `BadRequestException`. A number, boolean, object or array → 400 from Jackson, through the strict config. Returns 200 with `GroupResponse`. 4xx: 400, 401, 404.
- Records: `InviteResponse(long id, String code, Instant createdAt, Instant expiresAt)` and `JoinRequest(@Nullable String code)`.

### Every SQL query on group or invite data
| Operation | SQL | Where membership or the invite is checked |
|---|---|---|
| create, revoke, step 1 (1c, reused) | `select m.role from memberships m join groups g on g.id = m.group_id where m.group_id = :groupId and m.user_id = :caller for update of g` | the caller's membership is in the locking query; a non-member locks nothing |
| create, revoke, step 2; list role; join step 3 (1c, reused) | `select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller` | the caller's membership |
| create insert (native, new) | `insert into invites (group_id, code, created_by, created_at, expires_at) values (:groupId, :code, :caller, :now, :expiresAt) on conflict (code) do nothing returning id` | runs only after steps 1–2 and the ADMIN check |
| list (JPQL, new) | `select new …InviteResponse(i.id, i.code, i.createdAt, i.expiresAt) from Invite i where i.groupId = :groupId and i.revokedAt is null and i.expiresAt > :now order by i.createdAt desc, i.id desc` | runs only after the role query found an ADMIN row |
| revoke lookup (JPQL, new) | `select i from Invite i where i.id = :inviteId and i.groupId = :groupId` → `update invites set … where id=?` (Hibernate flush) | after lock, role and ADMIN; scoped to the group |
| join step 1 (native, new) | `select i.group_id from invites i join groups g on g.id = i.group_id where i.code = :code for update of g` | the invite is the only source of the group |
| join step 2 (native, new) | `select i.id from invites i where i.code = :code and i.revoked_at is null and i.expires_at > :now` | the invite read again after the lock |
| join step 4 | `insert into memberships …` (JPA save) | after steps 1–3 |
| join response (1c, reused) | `GroupRepository.findForCaller`: `groups` join the caller's membership | the caller's membership |

## Files
Main (`backend/src/main/java/io/github/shtaigen/reshima/group/`):
- **New:**
  - `Invite.java`
  - `InviteRepository.java` (the 5 new queries above)
  - `InviteCode.java`, `InviteCodeGenerator.java`
  - `InviteService.java`, `InviteController.java`
  - `InviteResponse.java`, `JoinRequest.java`
  - `GroupLock.java`
- **Changed:** `GroupService.java` uses `GroupLock`; the private method is removed.

Also new in main: `common/json/StrictJsonTypesConfig.java` (above).

`backend/CLAUDE.md`, "Security and errors", gets one line: "JSON types are strict (ADR-005): a number or boolean where a body has a string or an enum is 400, and enums accept only their constant names (no index, not even `"0"`). This is set once in `StrictJsonTypesConfig`; never turn coercion back on for one field."

It also gets a short "Invites (ADR-007, ADR-005)" bullet group:
- join locks the group through the invite with a literal `for update of g`, then reads the invite again (step 2);
- the code is never logged, never in `detail` and never in an exception message;
- codes come only from `InviteCodeGenerator`, replaced in API tests by `ApiTest.CODES`.

Tests (`backend/src/test/java/io/github/shtaigen/reshima/`):
- `support/ForcedInviteCodes.java` (new): `extends InviteCodeGenerator`.
  - A `ConcurrentLinkedQueue<String>`. `force(String...)` adds codes; `next()` polls the queue, otherwise `super.next()`. `reset()` clears it.
- `support/ApiTest.java` (changed):
  - `public static final ForcedInviteCodes CODES`;
  - `@TestBean(name = "inviteCodeGenerator", methodName = "testCodes") InviteCodeGenerator codes;` The field has the bean's declared type, as the doc advises. One shared context, like `JWKS` and `CLOCK`.
  - `@BeforeEach` also calls `CODES.reset()`.
- `group/GroupApiTest.java` (changed):
  - `state(..)` adds `select * from invites where group_id = ? order by id`;
  - helpers `createInvite`, `listInvites`, `revokeInvite`, `join(user, jsonBody)`, `insertInvite(group, code, createdAt, expiresAt, revokedAt)` (SQL), `membershipsOf(user)`;
  - `INTERNAL_ERROR` body constant.
- `group/GroupLockTestSupport.java` (new, abstract, extends `GroupApiTest`): `Holder`, `pool`, `submit`, `result`, `awaitBlockedBy`, moved unchanged from `MembershipLockTest`.
- `group/MembershipLockTest.java` (changed): extends `GroupLockTestSupport`. The tests themselves are unchanged.
- **New test classes:** `group/InviteCodeTest`, `CreateInviteTest`, `ListInvitesTest`, `RevokeInviteTest`, `InviteAccessTest`, `JoinTest`, `InviteLogTest`, `InviteLockTest`.
- `group/GroupApiDocsTest.java` (changed): the four new operations.

## Tests (each names its ID; negative tests: status, the STRICT full body, `state(..)` unchanged, then the request with only that cause removed succeeds)
- **InviteCodeTest (unit, BR-15)**
  - Generator: 10 000 codes, each 10 chars from the alphabet, all 32 chars seen.
  - Normalize accepts lower case, `abcde-fghjk`, spaces, `I`/`L`→`1` and `O`→`0` (and documents `ı`).
  - Normalize rejects `U`, 9 and 11 chars, NUL, Cyrillic `А`, a tab, null and empty.
- **CreateInviteTest (FR-06)**
  - 201, `Location`, body exactly `{id, code, createdAt, expiresAt}` (STRICT, with the forced code).
  - Database: `created_by` = caller, `created_at` = `CLOCK`, `expires_at` = +7 d, `revoked_at` null.
  - A JSON body is ignored.
  - Collision: an existing code then a fresh one is forced → the second is used, exactly one new row.
  - Three collisions → 500 with the fixed body and no new row.
  - Only member leaves → the group's invites are gone (cascade, BR-03).
- **ListInvitesTest**
  - Order is `created_at desc, id desc`, including two rows with the same `created_at`.
  - `expires_at = CLOCK` is not listed; `CLOCK + 1 µs` is listed.
  - Revoked invites and other groups' invites are not listed.
  - A MEMBER sees no codes (403).
- **RevokeInviteTest**
  - 204 → `revoked_at` = `CLOCK`.
  - Again at a later `CLOCK` → 204, and the first `revoked_at` stays.
  - An expired invite → 204, and it is set.
  - Another group's invite id (the caller is ADMIN in both) → 404, that invite unchanged, own invite → 204.
  - `GET` on the `Location` → 405.
  - Non-numeric ids → 400 without `errors`.
- **InviteAccessTest (BR-01, BR-02)**
  - Create, list, revoke: a non-member's body equals the body for a missing group; the member succeeds or reaches the next step.
  - A MEMBER on create, list and revoke → 403; a MEMBER on a missing invite id → 403 (before 404); an ADMIN with the same requests succeeds (or 404 for the missing id).
- **JoinTest (FR-07)**
  - New user → 200 `{id, name, role:"MEMBER"}`, `joined_at` = `CLOCK`.
  - The code works typed as `abcde-fghjk` and with `O`/`I`/`L` (forced codes containing `0`/`1`).
  - Two users join with one code.
  - An ADMIN and a MEMBER join again → 200 with their own role; `state` unchanged.
  - 404 for an unknown, a revoked and an expired code (`CLOCK = expires_at`; at `expires_at − 1 µs` it succeeds), and for a member using an expired code. All bodies are byte-identical and no membership is written.
  - A NUL code → 404.
  - `{}` and `{"code":null}` → 400 without `errors`.
  - `{"code":1234567890}` and `{"code":true}` → 400 without `errors` (ADR-005, ADR-007).
    - The forced code `1234567890` exists and is usable, so the number would join if it were coerced.
    - `state` unchanged and no membership.
    - Then `{"code":"1234567890"}` → 200.
  - `{"code":1.5}`, `{"code":{}}`, `{"code":["A"]}` → 400.
- **Strict JSON types, 1c regressions (ADR-005)**
  - `CreateGroupTest.adr005_numericName_400`: `{"name":123}` → 400 without `errors`; the row counts of `groups`, `memberships` and `week_lists` are unchanged. Then `{"name":"123"}` → 201 with name `"123"`. Also `{"name":true}` → 400.
  - `MemberChangesTest.adr005_numericOrBooleanRole_400`: `{"role":0}` and `{"role":true}` → 400 without `errors`, `state` unchanged (the target stays MEMBER). Then `{"role":"ADMIN"}` → 200. Index 0 is `ADMIN`, so without the config `{"role":0}` would promote the target.
  - `MemberChangesTest.adr005_numericStringRole_400`: `{"role":"0"}` and `{"role":"1"}` → 400 without `errors`. The ADMIN targets a MEMBER, and `state` is unchanged, so `"0"` read as `ADMIN` would show as a promotion. Then `{"role":"ADMIN"}` → 200.
- **InviteLogTest** (`@ExtendWith(OutputCaptureExtension.class)`): the code does not appear in the output of create, of join success, of join 404, or of the 3-collision 500.
- **InviteLockTest** (holder style of 1c; every wait bounded)
  - Join waits on a `for update` group, then completes → 200.
  - Holder locks and deletes the group, commits → join 404, fixed body, no membership.
  - Holder locks and revokes the invite, commits → join 404. With a rollback instead → 200.
  - Holder locks and inserts the joiner's membership, commits → 200, exactly one membership.
  - Holder inserts a membership (FK `FOR KEY SHARE`); the only ADMIN and only member leaves, waits; holder commits → 409 `LAST_ADMIN`, group still exists. With a rollback instead → 204 and the group is deleted.
  - Create and revoke wait on the held group.
  - A non-member's create gets 404 while the holder is still open.
- **GroupApiDocsTest (NFR-08)**
  - Create: 201, 400, 401, 403, 404.
  - List: 200, 400, 401, 403, 404.
  - Revoke: 204, 400, 401, 403, 404.
  - Join: 200, 400, 401, 404.

## Mutations (scratch run, one at a time, restored and checked with SHA-256 like 1c)
| # | Mutation | Expected killing test (by effect) |
|---|---|---|
| M1 | Lock query (shared): `m.user_id = :caller` → `true … limit 1` | `InviteLockTest` non-member create waits; `MembershipLockTest.br01_…` |
| M2 | List role query: caller condition replaced by the group's ADMIN row | `InviteAccessTest` list non-member → 200 with codes |
| M3–M5 | ADMIN check removed in create / list / revoke, separately | `InviteAccessTest` 403 tests: a new row, a 200 list, `revoked_at` set |
| M6 | `and i.groupId = :groupId` removed from the revoke lookup | `RevokeInviteTest` other group: that invite revoked |
| M7 | Join step 2 without `revoked_at is null` | `JoinTest` revoked: a membership written |
| M8 | Join step 2 without `expires_at > :now` | `JoinTest` expired: a membership written |
| M9 | Join step 2 removed | `InviteLockTest` revoke race: 200 instead of 404 |
| M10 | `for update of g` removed from join step 1 | `InviteLockTest` deleted group (FK failure → 500) and double tap (unique violation → 500) |
| M11 | `@Bean strictJsonTypes()` removed (`@Configuration` kept) | `MemberChangesTest.adr005_numericOrBooleanRole_400`: 200, and the target's role becomes ADMIN in the database. `CreateGroupTest.adr005_numericName_400`: 201 and a group named "123". `JoinTest` numeric code: 200 and a membership written |
| M12 | Only the `.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)` line removed | `MemberChangesTest.adr005_numericStringRole_400`: 200, and the target is ADMIN in the database (`"0"` → index 0) |

## Verification
- `.\mvnw.cmd -B verify` in `backend/`.
- Emitted SQL of the locking queries from one lock test with `-Dlogging.level.org.hibernate.SQL=DEBUG`.
- Mutation script as in 1c.
- Report to `prompts/1d-report.md`. No commit and no push.

## Open questions
None.
- Q1 (a non-string `code`) was decided in commit 52f4042 and is applied globally, extended to enums.
- Q2 (a numeric string into an enum) was decided in ADR-005, last sentence: `FAIL_ON_NUMBERS_FOR_ENUMS` is enabled.
