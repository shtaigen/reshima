# Step 1g-4 plan: group settings (name and weekly schedule)

Prompt: `prompts/1g-4-settings.md` (its last line: "End of prompt: step 1g-4, group settings.").
Specification: ADR-007 "Group settings" (commit 5b62412), ADR-011, ADR-010, ADR-005, ADR-003, BR-10, BR-16, FR-11.

## Context
FR-11 needs one ADMIN-only `PUT /api/groups/{groupId}` that replaces the name and the weekly schedule. The change applies to the next list only (BR-10, ADR-011). Every group response gets the schedule: `{id, name, role, closeDayOfWeek, closeLocalTime, timeZone}`. There is no schema change, no `@Version`, and no change to the code for lists or items.

Baseline: 594 tests pass (`prompts/1g-3-report.md`).

---

## 1. Files

### Main code (`backend/src/main/java/io/github/shtaigen/reshima/group/`)

| File | Change |
|---|---|
| `UpdateGroupRequest.java` (new) | `public record UpdateGroupRequest(@Nullable String name, @Nullable DayOfWeek closeDayOfWeek, @Nullable String closeLocalTime, @Nullable String timeZone)`. `closeLocalTime` and `timeZone` carry `@Schema(pattern = ScheduleInput.TIME_PATTERN, example = "22:00")` and `@Schema(example = "Asia/Jerusalem")`. |
| `ScheduleInput.java` (new, package-private, `final`) | The field checks of the schedule, like `ItemInput` in `list/`. Constants: `TIME_PATTERN = "^([01][0-9]\|2[0-3]):[0-5][0-9]$"` (ADR-007, also used by `@Schema`), `TIME_FORMAT = "must be a time in HH:mm format"`, `UNKNOWN_ZONE = "must be a known time zone"`, and `AVAILABLE_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds())` held once (F-Z3). Methods: `Optional<LocalTime> closeTime(@Nullable String)` matches the whole string with `Pattern.matcher(..).matches()` and returns `LocalTime.of(h, m)` with seconds 0 (never `LocalTime.parse`); `boolean isAvailableZone(@Nullable String)` returns `AVAILABLE_ZONES.contains(..)` (false for null); `String format(LocalTime)` uses `DateTimeFormatter.ofPattern("HH:mm")`, never `toString()`. |
| `GroupRow.java` (new, package-private record) | `GroupRow(long id, String name, Role role, DayOfWeek closeDayOfWeek, LocalTime closeLocalTime, String timeZone)`, plus `GroupResponse toResponse()`, the only mapping to `GroupResponse`; it formats the time with `ScheduleInput.format`. Both JPQL queries return it. Create and `PUT` build one from the entity. |
| `GroupResponse.java` | Answer to Scope item 1: **yes, `GroupResponse` itself gains the three fields**, so there is one shape for create, list, get, join and `PUT` (ADR-007). It becomes `(long id, String name, Role role, DayOfWeek closeDayOfWeek, @Schema(pattern = ScheduleInput.TIME_PATTERN, example = "22:00") String closeLocalTime, @Schema(example = "Asia/Jerusalem") String timeZone)`. |
| `GroupRepository.java` | `findAllOfCaller` and `findForCaller` select `new ...GroupRow(g.id, g.name, m.role, g.closeDayOfWeek, g.closeLocalTime, g.timeZone)`. Same joins, same order `g.name, g.id`. |
| `Group.java` | Getters for the three schedule fields. `boolean hasSettings(String name, DayOfWeek day, LocalTime time, String zone)` compares all four with `equals`. `void changeSettings(...)` sets only the fields that differ. Javadoc: "`version` is mapped as a plain column and stays unused: no `@Version`, not in the API; two ADMINs saving at once → last write wins (ADR-007 Group settings)". |
| `GroupService.java` | `create` returns `GroupRow.toResponse()` built from the new entity. `listOfCaller` and `get` map the rows. New `@Transactional updateSettings(long caller, long groupId, @Nullable String rawName, DayOfWeek day, @Nullable String rawTime, @Nullable String rawZone)`, described in section 3. |
| `GroupController.java` | `@PutMapping("/{groupId}")` `update(...)`: `@ResponseStatus(OK)`, `@ApiResponse` for 400, 401, 403, 404 with `ProblemResponses`. A null `closeDayOfWeek` → `BadRequestException` (400 without `errors`), as for `role` in `MemberController`. Class javadoc: "create, list mine, get one, change settings". |
| `InviteService.java` | `join` returns `groups.findForCaller(..).orElseThrow().toResponse()`. Nothing else changes. |

No change to `list/` (`GroupSchedule`, `GroupScheduleRepository`, `WeekListCloser`, `WeeklyCloseJob`), to the migrations, to `ProblemResponses` or to the advice. No new log lines.

### Docs
- `backend/CLAUDE.md`, new section "Group settings (ADR-007 "Group settings")", three bullets:
  - `PUT /api/groups/{groupId}` uses `GroupLock` (steps 1 and 2), not ADMIN → 403, `findById`; the same values mean no write; no `@Version`.
  - The schedule applies to the next list only: no code on lists; the close reads it under the group lock (ADR-011).
  - Zones come only from `ScheduleInput.AVAILABLE_ZONES` (never `ZoneId.of` for input); the time is parsed and formatted only by `ScheduleInput` (`HH:mm`).
- The `Group` javadoc, as above.

### Tests
Listed in section 6.

---

## 2. Facts checked in source or live

Versions from `pom.xml`, checked with `mvnw dependency:list`: Spring Boot 4.2.0, Spring Framework 7.1.0, Jackson 3.1.8, Hibernate 7.4.15.Final, springdoc 3.2.1, swagger-core 3.0.0, jspecify 1.0.1. JDK: Temurin 21.0.12.1, tzdata 2026b.

### F-J: Jackson 3.1.8 with `StrictJsonTypesConfig`
Source base `J` = https://github.com/FasterXML/jackson-databind/blob/jackson-databind-3.1.8/src/main/java/tools/jackson/databind/

- `DayOfWeek` gets the generic `EnumDeserializer`. "DayOfWeek" appears nowhere in the source. `JavaTimeInitializer` registers a special deserializer only for `Month` (`ext/javatime/JavaTimeInitializer.java` L105), and `BasicDeserializerFactory.createEnumDeserializer` builds the generic one (L1052-1106).

| `closeDayOfWeek` | Result | Source (`J` + …) |
|---|---|---|
| `"SATURDAY"` | `SATURDAY` | `deser/jdk/EnumDeserializer.java` L194-195, L221-237 |
| `"saturday"`, `"Saturday"` | `InvalidFormatException` → 400 | L334-340, L375. `ACCEPT_CASE_INSENSITIVE_ENUMS` defaults to false (`MapperFeature.java` L413) |
| `"6"` | `InvalidFormatException` → 400 | `FAIL_ON_NUMBERS_FOR_ENUMS` skips the index parse, L341-367, L375 |
| `6` | `InvalidFormatException` → 400 | L199-207, L254-262 (our Enum Integer→Fail) |
| `6.0`, `true`, `{}`, `[]`, `""` | 400 | L218, L379-386; `""` L300-319 with `CoercionConfigs.java` L232-248 |
| `null`, missing | **Java null, no error** | `deser/SettableBeanProperty.java` L562-563; `deser/bean/PropertyValueBuffer.java` L264-305. `FAIL_ON_MISSING_CREATOR_PROPERTIES` and `FAIL_ON_NULL_CREATOR_PROPERTIES` default to false (`DeserializationFeature.java` L248, L259) |
| `" SATURDAY "` | **`SATURDAY`**: the lookup is retried with trimmed text | L231-233. Accepted (ADR-005, commit 0adbbaf) |

| `closeLocalTime` / `timeZone` (`String`) | Result | Source |
|---|---|---|
| `5`, `5.5`, `true` | `InvalidFormatException` → 400 without `errors` (our Textual rules) | `deser/std/StdDeserializer.java` `_parseString` L1430-1494, L1463-1471 |
| `{}`, `[]` | `MismatchedInputException` → 400 | L1454-1461; `deser/jdk/StringDeserializer.java` L44-45 |
| `""`, `"  "` | Passed through as the string | `StringDeserializer.java` L40-41 |
| `null`, missing | Java null | L32-34 and `PropertyValueBuffer` as above |

- Every failure above is a `DatabindException`. Spring turns it into `HttpMessageNotReadableException`, and our advice answers 400 without `errors` (the same path as step 1g-3 F-J).
- Boot 4.2.0 changes Jackson features only with `use-jackson2-defaults` (`JacksonAutoConfiguration` L503-507: https://github.com/spring-projects/spring-boot/blob/v4.2.0/module/spring-boot-jackson/src/main/java/org/springframework/boot/jackson/autoconfigure/JacksonAutoConfiguration.java). We do not set it.
- Unknown properties are ignored (`FAIL_ON_UNKNOWN_PROPERTIES` defaults to false, `DeserializationFeature.java` L150). A misspelled `closeDay` therefore arrives as a missing field → 400.

**Checks of our own:**
- `closeDayOfWeek` null or missing → `BadRequestException` in the controller, exactly like `role` (step 1c).
- `closeLocalTime` and `timeZone`: null, missing, `""` and blanks reach the service and fail its field checks with their `errors` entry.
- A number or boolean for these two needs no check of ours (Jackson).

### F-Z: JDK 21
Checked live on Temurin 21.0.12.1 (`java Zones.java` in the scratchpad), and in the JDK `lib/src.zip`, which is the same as https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/java/time/ZoneId.java.

1. `getAvailableZoneIds()` contains `UTC` (yes), `Etc/GMT-2` (yes), `Asia/Jerusalem` and `America/New_York` (yes), `GMT`, `Etc/UTC`, `GMT0` and `CET` (yes). It does not contain `Z`, `+02:00`, `GMT+02:00`, `UTC+2`, `asia/jerusalem`, `Not/AZone`, `EST` or `""`. `ZoneId.of` accepts `Z`, `+02:00`, `GMT+02:00` and `UTC+2` (→ `UTC+02:00`). It throws `ZoneRulesException` for `asia/jerusalem`, `Not/AZone` and `EST`, and `DateTimeException` for `""`.
   - Only the `Etc/GMT±n` ids in the set contain an offset-like part. They are tz ids (fixed offsets by definition), and ADR-007 accepts them explicitly (`Etc/GMT-2`).
2. 604 ids. The longest is `America/Argentina/ComodRivadavia`, 32 characters. All ids are ASCII, so they fit `varchar(64)`.
3. **Computed per call.** `ZoneId.getAvailableZoneIds()` returns `new HashSet<String>(ZoneRulesProvider.getAvailableZoneIds())` (`ZoneId.java` L290-292): a mutable copy of about 600 strings on every call. `ZoneRulesProvider.getAvailableZoneIds()` returns the cached unmodifiable `ZONE_IDS` (`ZoneRulesProvider.java` L144, L207-209, L330).
   - **Proposal:** hold `Set.copyOf(ZoneId.getAvailableZoneIds())` once in `ScheduleInput.AVAILABLE_ZONES`.
   - The set changes only when a `ZoneRulesProvider` is registered at runtime, and we register none.
   - It is checked with `contains`, which is case-sensitive.
4. `America/New_York`: the next transition after `DEFAULT_NOW` is a gap at 2027-03-14T02:00-05:00 → -04:00. The test takes it from `getRules().nextTransition(..)`, not from a constant.

### F-S: Spring Framework 7.1.0 (local `spring-webmvc-7.1.0-sources.jar` and `spring-web-7.1.0-sources.jar`, which are https://github.com/spring-projects/spring-framework/blob/v7.1.0/…)
- **`PUT /api/groups/{groupId}` today.** Only `GET` maps the path. `RequestMappingInfoHandlerMapping.handleNoMatch` therefore throws `HttpRequestMethodNotSupportedException` with the allowed `{GET}` (L257-270, `getAllowedMethods` L375), and our advice answers 405.
  - After this step, `PUT` maps to the new handler, so `DELETE` and `POST` on the path answer 405. The source suggests `Allow` contains `GET` and `PUT`, but this was not observed. The test pins the set the response actually carries, and the report says whether `HEAD` or `OPTIONS` are in it.
  - No test sends any method other than `GET` to `/api/groups/{groupId}`. I searched `src/test` for `put("/api/groups/"` with only an id, and for 405 or `Allow` in `group/`; only `RevokeInviteTest` has one, on the invite path.
- **A non-numeric `{groupId}`:** `AbstractNamedValueMethodArgumentResolver.convertIfNecessary` L287-294 throws `MethodArgumentTypeMismatchException`. `ResponseEntityExceptionHandler` L133 and L189-190 handle it as `TypeMismatchException` → 400, with the fixed body from our `handleExceptionInternal`. This is the same mechanism as step 1g-2 F2.

### F-D: springdoc 3.2.1 / swagger-core 3.0.0
`MR` = https://github.com/swagger-api/swagger-core/blob/v3.0.0/modules/swagger-core/src/main/java/io/swagger/v3/core/jackson/ModelResolver.java; `SD` = the local `springdoc-openapi-starter-common-3.2.1-sources.jar`.

- **`DayOfWeek` is an inline enum** `type: string, enum: [MONDAY … SUNDAY]`, with no `$ref`.
  - It is not a `PrimitiveType` (`PrimitiveType.java` L218-258, L403-415, L520-545), and springdoc maps no `DayOfWeek` (`SD utils/SpringDocUtils.java` L558-564).
  - So it takes the enum branch (`MR` L351-356, L1385, L1391-1393).
  - It becomes a `$ref` only with `enumAsRef`, which we do not set (`MR` L428-434).
- **`@Schema(pattern, example)` on a record component** reaches the Jackson property's annotations (`@Target` FIELD, METHOD, PARAMETER) and is applied (`MR` L722, L737, L756-757, `resolvePattern` L2633-2636, `example` L3267-3269).
- **The output is OpenAPI 3.1.0** (`SD properties/SpringDocConfigProperties.java` L1630, L1751). The example key is still `example` (`Schema31Serializer` L40).
- **jspecify `@Nullable` is `TYPE_USE` only**, so neither library sees it, and it has no effect on the schema.
- **Planned JsonPaths:**
  - `$.components.schemas.GroupResponse.properties.closeDayOfWeek.enum` equals the 7 names in order, with no `$ref`.
  - `…closeLocalTime.pattern` equals `TIME_PATTERN`, and `…closeLocalTime.example` equals `"22:00"`.
  - `…timeZone.example` equals `"Asia/Jerusalem"`.
  - The same for `UpdateGroupRequest`.
  - The `PUT`'s 200 is `content['*/*'].schema.$ref` ending in `/GroupResponse` (`@ResponseStatus`, as in `ListApiDocsTest` L77-93).
- **Two points are not read in source:** the Jackson 3 merge of record-component annotations, and the enum order. The test pins both.

### F-H: Hibernate 7.4.15.Final and Spring Data JPA 4.2.0
`H` = https://github.com/hibernate/hibernate-orm/blob/7.4.15/hibernate-core/src/main/java/org/hibernate/, `S` = https://github.com/spring-projects/spring-data-jpa/blob/4.2.0/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/.
The build has no bytecode enhancement, no `dynamic-update`, no batching, no `order_updates` and no second-level cache (`pom.xml`, `application.yml` L9-12).

1. **The group is read by a new statement after the lock.**
   - The two native queries return `Optional<String>`, so Hibernate registers no entity (`S query/NativeJpaQuery.java` L104-126; `H query/sql/internal/NativeQueryImpl.java` L808-823).
   - `findById` → `em.find(Group.class, id, emptyHints)` with no lock (`S support/SimpleJpaRepository.java` L329-344) → `SessionImpl.find` L2150-2182 → `DefaultLoadEventListener`: `loadFromSessionCache` misses (L507-509), there is no second-level cache (L550-554), so `loadFromDatasource` runs the SELECT (L574-586).
   - Each native query first runs an auto-flush (`NativeQueryImpl` L718-752). Nothing is dirty at that point.
2. **No change → no `update`.**
   - `DefaultFlushEntityEventListener.dirtyCheck` L211-231 → `persister.findDirty` (L475-493) → `DirtyHelper.findDirty` returns null (`persister/entity/DirtyHelper.java` L90-108).
   - `isUpdateNecessary` is then false (L422-426), so no `EntityUpdateAction` is queued.
   - Values are compared with `equals` for `String`, the enum and `LocalTime` (`type/AbstractStandardBasicType.java` L176-188, L219-228; `useObjectEqualsHashCode` in `StringJavaType` L34, `EnumJavaType` L84, `LocalTimeJavaType` L75).
   - So calling a setter with an equal value does not dirty the entity (M4a).
   - `created_at` is never dirty (`checkable` = updatable, `AbstractEntityPersister` L3860-3868).
3. **A change → exactly one `update groups`**, static (no `@DynamicUpdate`).
   - The code path: `persister/entity/mutation/UpdateCoordinatorStandard.java` L225-256, L342-345, L1461-1475, L1752-1808.
   - It sets **every updatable column** in alphabetical attribute order (`boot/model/internal/PropertyContainer.java` L127-139), whatever changed: `update groups set close_day_of_week=?,close_local_time=?,name=?,time_zone=?,version=? where id=?`.
   - `version` is bound from the in-memory value (L941-951), so it writes the unchanged 0.
   - There is no `and version=?` and no increment, because the entity is not versioned (`DefaultFlushEntityEventListener` L380-399; `UpdateCoordinatorStandard` L1761-1769).
   - `created_at` is not in the statement.
4. **`select new` with the package-private record `GroupRow` works.**
   - `InstantiationHelper.findMatchingConstructor` iterates `getDeclaredConstructors()` (`sql/results/graph/instantiation/internal/InstantiationHelper.java` L61-104), and `DynamicInstantiationResultImpl` L159-170 calls `setAccessible(true)`.
   - Arguments match by assignability, with wrappers allowed for primitives (`query/sqm/tree/expression/Compatibility.java` L53-110): `Long` → `long`, `DayOfWeek`, `LocalTime`, `Role`.
   - Not traced: any SQM check of visibility. The first test run shows it (the fallback would be a public record).
5. **`22:00` and `time 22:00:00` are equal** `LocalTime`s (`LocalTimeJavaType.wrap` L138-152).
   - Not read: which JDBC extractor pgjdbc uses. The "same values" tests (`xmin` unchanged) prove it live.

### F-T: existing tests whose expected result this step changes
They assert the old `{id, name, role}` in STRICT mode. Each expected body gains `"closeDayOfWeek":"SATURDAY","closeLocalTime":"22:00","timeZone":"Asia/Jerusalem"`:
- `CreateGroupTest.fr04_create_201_locationAndBody_groupMembershipAndActiveList` (L36-37, `JSONAssert` strict)
- `ListGroupsTest.fr05_onlyTheCallersGroups_withTheCallersRole_orderedByNameThenId` (L25-30, STRICT)
- `GroupAccessTest.br01_getGroup_nonMember404_sameAsMissing_memberOk` (L33-34, STRICT)
- `JoinTest.groupJson` (L41-43), which four tests use (L55, L106, L108, L157)
- `InviteLockTest.adr007_doubleTap_secondJoinSeesTheFirst_200_exactlyOneMembership` (L115, strict)

`CreateGroupTest` L80 and L147 are LENIENT and keep passing unchanged. No test uses `PUT` (or any other method) on `/api/groups/{groupId}`. `GroupApiDocsTest` is extended (section 6).

---

## 3. The `PUT`, in the ADR order

Controller:
- Jackson (400 without `errors`).
- Non-numeric `groupId` (400).
- `closeDayOfWeek == null` → `BadRequestException`.
- Then `groupService.updateSettings(...)`.

`GroupService.updateSettings`, `@Transactional`:
1. Field checks, before any query, one `errors` entry, in the order:
   - `name`: `GroupName.normalize` / `violation` (BR-16);
   - `closeLocalTime`: `ScheduleInput.closeTime(raw)` is empty → `InvalidFieldException("closeLocalTime", TIME_FORMAT)`;
   - `timeZone`: not `isAvailableZone(raw)` → `InvalidFieldException("timeZone", UNKNOWN_ZONE)`.
2. `groupLock.lockAndReadCallerRole(groupId, caller)` (404).
3. Not ADMIN → `ForbiddenException` (403, logged at INFO by the existing handler).
4. `groups.findById(groupId).orElseThrow()`. The row exists under our lock.
5. `group.hasSettings(name, day, time, zone)` → no setter is called.
6. Otherwise `group.changeSettings(...)`, which sets only the differing fields.
7. Return `new GroupRow(id, name, Role.ADMIN, day, time, zone).toResponse()` from the entity's values after step 5 or 6.

The `ADMIN` in the response is the role read again in step 2, and it can only be `ADMIN` there.

---

## 4. SQL of the `PUT`, in order (as the SQL-log test sees it)
Before these, `select … from users u1_0 where u1_0.firebase_uid=?` runs (`CurrentUser`, in its own transaction). The test filters it out.

A field error (400) runs none of the statements below. A non-member stops after statement 1, which returns no row and waits for nothing. A MEMBER stops after statement 2.

**A change** (4 statements):
1. `select m.role from memberships m join groups g on g.id = m.group_id where m.group_id = ? and m.user_id = ? for update of g` (the lock; its role is not used)
2. `select m.role from memberships m where m.group_id = ? and m.user_id = ?` (the role read again)
3. `select g1_0.id,g1_0.close_day_of_week,g1_0.close_local_time,g1_0.created_at,g1_0.name,g1_0.time_zone,g1_0.version from groups g1_0 where g1_0.id=?` (`findById`)
4. `update groups set close_day_of_week=?,close_local_time=?,name=?,time_zone=?,version=? where id=?` (at commit; all updatable columns, `version` = 0 unchanged)

**The same values:** statements 1-3 only, with no `update` (`xmin` unchanged).

The test asserts the parts that matter (`for update of g`, `from memberships m where`, `from groups g1_0`, `update groups set`, no `version=version`) rather than the exact spacing, which the source does not fix.

---

## 5. Open questions
None left.

- **Q1** was answered in commit 0adbbaf, which updated ADR-005 "Wrong JSON types" and ADR-007 "Group settings". `" SATURDAY "` is read as `SATURDAY` → 200, as for every enum. A test pins it.
- **Review note on `Allow`:** the 405 `Allow` set on `/api/groups/{groupId}` was derived from source, not observed. The test pins the exact set the response carries, observed in the first run. The report says whether `HEAD` or `OPTIONS` appear in it.

---

## 6. Tests (ADR-016)

All API tests extend `DataApiTest` through `GroupApiTest`, with tokens from `TestJwt` and time from `ApiTest.CLOCK`. Assertions cover only the test's own groups. Expected bodies are compared STRICT.

New helpers in `GroupApiTest`:
- `settingsRequest(user, groupId, json)` and `putSettings(...)`.
- `settings(name, day, time, zone)`: a `LinkedHashMap`, where a null value is written as JSON `null` and a removed key is missing.
- `groupJson(id, name, role, day, time, zone)`.
- `groupRow(id)`: `select xmin::text as xmin, * from groups where id = ?`, for "nothing written": `xmin` and every column.
- `WeeklyCloseJob closeJob` (public bean, public `run()`), `runCloseAt(Instant)`, `activeListId`, `closesAt`, `listRow`.

For every negative case:
- the status;
- the full body;
- `groupRow` unchanged;
- the same request without that one cause → 200.

SQL is used only for the two lock holders (below) and for memberships with a chosen role (`addMember`, existing). Lists come only from `POST /api/groups` and the real close job after moving `CLOCK`.

### `ScheduleInputTest` (unit, BR-10)
- **Time accepted:** `00:00`, `23:59`, `07:05` → `LocalTime` with seconds 0.
- **Time rejected:** `22:00:00`, `7:00`, `24:00`, `22:60`, `""`, `" 22:00"`, `"22:00\n"` (the `$` trap: `matches()` is used, not `find()`), `"٢٢:٠٠"` (Arabic-Indic digits: `[0-9]`, not `\d` with `Integer.parseInt`), and null.
- **Format:** `format(07:05)` = `"07:05"`, and `format(22:00:30)` = `"22:00"`.
- **Zones:** `isAvailableZone` for each zone value of section 6.3, and the constants.

### `GroupSettingsTest` (happy paths, FR-11, BR-10, BR-16, NFR-05)
- **Each field changed alone, and all four together** (5 tests) → 200 with the exact body.
  - The `groups` row after each: `name`, `close_day_of_week`, `close_local_time::text` = `HH:mm:00`, `time_zone`, `created_at` unchanged, `version` = 0, `xmin` changed.
  - The name is stored stripped (`"  New  "` → `New`).
- **Same values → 200, `xmin` unchanged.**
  - The defaults sent back exactly.
  - Again with the name `"  Home "` while `Home` is stored.
  - After a change, the new values sent again.
- **The new shape in reads:**
  - `GET /api/groups/{id}` after a change shows the stored schedule;
  - `GET /api/groups` gives the new shape for every element, and orders by the new name (rename `Zeta` → `Alpha`: it moves first);
  - create returns the defaults;
  - join returns the stored schedule (a group changed before the join).
- **A MEMBER** reads the schedule with `GET` → 200 with `role: MEMBER`.
- **A MEMBER's `PUT`** → 403 `FORBIDDEN`, `groupRow` unchanged. The same body from the ADMIN → 200.

### `GroupSettingsNextListTest` (BR-10, ADR-010, ADR-011, LS-02)
- **The active list is untouched by a change** of all four fields:
  - the same `GET .../lists/active` body before and after;
  - `listRow` (`started_at`, `closes_at`, `revision`, `xmin`) unchanged;
  - polling with the old ETag → 304 with the same `ETag`.
- **The real close job at the old `closes_at`** creates the next list from the new schedule.
  - Group created at `DEFAULT_NOW`. `PUT` `SUNDAY` `09:15` `America/New_York`.
  - `runCloseAt(FIRST_CLOSE)` (2026-12-12T20:00Z, the old Saturday 22:00 Jerusalem).
  - Expect the old list ARCHIVED, and the new list's `closes_at` = Sunday 2026-12-13 09:15 EST = `2026-12-13T14:15Z`, computed in the test from `ZonedDateTime`.
- **New York across its next daylight saving change.**
  - The same group. Transition `t` = `America/New_York` rules `nextTransition(DEFAULT_NOW)`, a gap.
  - `now` = the last Sunday 09:15 local before `t`.
  - `runCloseAt(now)`. The list created above is overdue, so this is the "missed closes" path of ADR-011: one archive and one new list, with no SQL.
  - Expect the new `closes_at` local date = that Sunday + 1 week at 09:15, after `t`.
  - Expect `Duration.between(now, closes_at)` = 7 days − (offsetAfter − offsetBefore), which is not 7 days.

### `GroupSettingsValidationTest` (BR-16, BR-10, ADR-005, ADR-007)
Each case: 400, full body, `groupRow` unchanged, and the request without the cause → 200.

- **Field errors:**
  - `name` (`errors[{field:"name"}]`): blank `"  "`, 51 code points, NUL;
  - `closeLocalTime`: `"22:00:00"`, `"7:00"`, `"24:00"`, `"22:60"`, `""`, missing, null;
  - `timeZone`: `"+02:00"`, `"Z"`, `"UTC+2"`, `"GMT+02:00"`, `"asia/jerusalem"`, `"Not/AZone"`, `""`, missing, null.
- **Zones accepted:** `"UTC"`, `"Etc/GMT-2"` and `"America/New_York"` → 200, stored exactly.
- **Order of fields, with two causes:**
  - blank name + bad time → only the `name` error;
  - bad time + bad zone → only the `closeLocalTime` error;
  - blank name + bad zone → only `name`.
- **400 without `errors`** (`BAD_REQUEST`):
  - `closeDayOfWeek` missing, null, `"saturday"`, `"6"`, `6`;
  - `closeLocalTime` as `2200` or `true`;
  - `timeZone` as `2` or `false`;
  - non-numeric `groupId` (`/api/groups/abc`).
- **Order Jackson → field checks:** a null day with a blank name → 400 without `errors`.
- **Q1 pin:** `" SATURDAY "` → 200, stored `SATURDAY` (ADR-005, ADR-007, commit 0adbbaf).
- **No token** → 401 with the fixed body and `WWW-Authenticate: Bearer`, `groupRow` unchanged.

### `GroupSettingsAccessTest` (BR-01, BR-02, order of errors)
- A non-member and a missing group (`Long.MAX_VALUE`) → the same 404 body, `groupRow` unchanged. The ADMIN's same request → 200.
- A MEMBER → 403 (also in `GroupSettingsTest`, here with the order cases).
- **Field checks before 404:** a non-member with a bad time → 400 with the `errors` entry.
- **Field checks before 403:** a MEMBER with a bad zone → 400.
- **404 before 403:** a MEMBER of another group addressing this group → 404, not 403.
- **The removed member:** after `DELETE .../members/{id}` the former MEMBER's `PUT` → 404.

### `GroupSettingsLockTest` (ADR-007 steps 1-2, ADR-011 races; `LockHolder`, `pg_blocking_pids`, bounded waits)
1. **Waits for the group lock.** The holder runs `select id from groups where id = ? for update`; the `PUT` is submitted; `awaitBlockedBy(holder)`; the request is not done and `groupRow` is unchanged. Rollback → 200, change stored.
2. **Demoted while waiting → 403.** Two ADMINs A and B. The holder locks the group and runs `update memberships set role = 'MEMBER'` for B. B's `PUT` waits; commit → 403 `FORBIDDEN`, `groupRow` unchanged (`xmin`), exactly as in `MembershipLockTest`. The same race with rollback → 200, change stored.
3. **The close first.**
   - `CLOSE_PROBE.pauseAt(group)`. The close runs in the background at `FIRST_CLOSE`. `awaitPaused()` gives the close's pid, while it holds the group and the list.
   - The `PUT` (`MONDAY 07:30 America/New_York`) is submitted. `awaitBlockedBy(closePid)`; it is not done.
   - Release → the close finishes, then the `PUT` → 200.
   - The list the close created has `closes_at` = `SECOND_CLOSE` (old schedule, `2026-12-19T20:00Z`), and the group has the new schedule.
   - Then `runCloseAt(SECOND_CLOSE)` creates a list with `closes_at` = Monday 2026-12-21 07:30 EST = `2026-12-21T12:30Z` (the new schedule).
4. **The settings first.**
   - The holder runs `select id from groups where id = ? for update`, then `update groups set close_day_of_week = 'MONDAY', close_local_time = '07:30', time_zone = 'America/New_York' where id = ?`, not yet committed.
   - The close runs in the background at `FIRST_CLOSE`; `awaitBlockedBy(holder)`; it is not done. Commit → the close's new list has `closes_at` = `2026-12-14T12:30Z` (new schedule).
   - A second case with rollback → `SECOND_CLOSE` (old schedule).
   - **Why a holder in SQL:** an API request cannot be paused inside its transaction (only the close has a probe), and adding a production probe to `GroupService` for a test is not justified. The holder still proves ADR-007 "the settings first".
     - The claim is about the close's side: its step 1 is a locking read, so after waiting it returns the latest committed version of the row.
     - What wrote that version does not matter. The holder takes the same `for update` on the same row, then writes the same columns the `PUT` writes. Section 4 shows the `PUT` is exactly a `for update of g` lock followed by one `update groups`.
5. **A non-member does not wait.** The holder locks the group; a non-member's `PUT` → 404 at once, the holder still open, `groupRow` unchanged.

### `GroupSettingsHttpTest`
- **SQL log of a change** (the approach of step 1f, `CopyItemsHttpTest.statements`): exactly the 4 statements of section 4, in order.
- **SQL log of the same values:** exactly the first 3 statements, with no `update`.
- `DELETE` and `POST` on `/api/groups/{groupId}` → 405 with the fixed body. The `Allow` header, parsed as a set, equals the set observed in the first run. From source it is expected to be `{GET, PUT}`, possibly with `HEAD` or `OPTIONS`; the report states what appeared.
- The 200 has `Content-Type: application/json`.

### `GroupApiDocsTest` (NFR-08)
- `assertResponses(docs, "/api/groups/{groupId}", "put", "200", "400", "401", "403", "404")`.
- A new test with the JsonPaths of F-D: the `GroupResponse` and `UpdateGroupRequest` properties (enum in order with no `$ref`, `pattern`, examples), and the `PUT` 200 `$ref` ending in `/GroupResponse`.
- The other group operations' 200 schemas (create, list items, get, join) are also `GroupResponse` (`$ref`), so they show the new fields.

### Existing tests changed
The five of F-T; only their expected bodies change.

**Expected count:** 594 + about 95 new.

---

## 7. Mutations (ADR-016; only the lines ADR-007 "Group settings" lists)

Each mutation is run alone in a scratch run, then the file is restored by editing it back, never by copying. Run `.\mvnw.cmd clean` before the next mutation run and before the final `verify`. A kill counts only when the test that checks the effect fails.

| # | Mutation | Expected killing test and effect |
|---|---|---|
| M1 | `ScheduleInput.isAvailableZone` = `ZoneId.of(raw)` succeeds (catch `DateTimeException` → false) | `GroupSettingsValidationTest` `timeZone "+02:00"`: 200 instead of 400. `Z`, `UTC+2` and `GMT+02:00` fail too |
| M2 | `isAvailableZone` always true (no zone check) | `timeZone "Not/AZone"`: 200 instead of 400. The mutation run also calls `runCloseAt` once more by hand to show the group's close fails (ERROR log). That observation goes in the report, not in a test |
| M3 | `updateSettings` decides on the role returned by `memberships.lockGroupThroughMembership` (step 1) instead of `GroupLock` step 2 | `GroupSettingsLockTest` "demoted while waiting": 200 and the row written instead of 403 |
| M4a | Remove the equality check: `changeSettings` always sets all four fields | **Expected to survive:** Hibernate's dirty check sees equal values and writes nothing (F-H). Reported as the live proof of F-H, not as a kill |
| M4b | The same values written anyway by an explicit write: `updateSettings` always runs a temporary `@Modifying` native `update groups set name = ?, close_day_of_week = ?, close_local_time = ?, time_zone = ? where id = ?` (scratch only) | `GroupSettingsTest` "same values": `xmin` changes. The SQL-log test of the same values fails too |

No mutation is left in the files. Each result goes in the report.

---

## 8. Verification
1. `.\mvnw.cmd -B clean verify` in `backend/` (Docker Desktop running): every test passes, about 690.
2. Mutation runs M1-M4b as above, each followed by an edit back and `.\mvnw.cmd clean`. Then the final `.\mvnw.cmd -B clean verify`.
3. Write `prompts/1g-4-report.md`: files, facts with sources, the SQL of the `PUT` as logged, test counts, mutation results, and differences from the prompt.
4. No commit or push.
