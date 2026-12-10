# Step 1g-2 plan: the history of archived weeks (ADR-007 "History API")

## Context
FR-18: a member sees the group's archived weeks, newest first, with the not-bought count of each, and opens one read-only week. ADR-007 "History API" (step 1g-2 review, 2026-12-10, commit 3db7e60) specifies both endpoints, their SQL, the order of errors, no ETag, no paging and no filter parameter. This step implements exactly that. There is no schema change, no copying (1g-3) and no group settings (1g-4).

## Versions (from `spring-boot-dependencies-4.2.0.pom` and `spring-data-bom-2026.1.0.pom` in `~/.m2`)
Spring Boot 4.2.0, Spring Framework 7.1.0, Spring Security 7.2.0, Spring Data JPA 4.2.0 (BOM 2026.1.0), Hibernate ORM 7.4.15.Final, pgjdbc 42.7.14, Tomcat 11.0.27, springdoc 3.2.1 (`pom.xml`).

## Facts checked in source
Framework and Security facts come from the `-sources.jar` files in `~/.m2`. Spring Data, Hibernate and pgjdbc come from GitHub at the exact tags.

- **F1 A literal segment beats `{listId}`.**
  - `AbstractHandlerMethodMapping.lookupHandlerMethod` sorts all matches with `RequestMappingInfo.compareTo`.
  - That compares `PathPatternsRequestCondition.compareTo`, which uses `PathPattern.SPECIFICITY_COMPARATOR`: catch-all, then `getScore()` (the sum of the element scores; a capture variable scores, a literal does not), then normalized length.
  - So `/api/groups/{groupId}/lists/archived` (one capture) and `/lists/active` (one capture) sort before `/lists/{listId}` (two captures).
  - URLs: https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/web/util/pattern/PathPattern.java (lines 97–104, 164), https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/condition/PathPatternsRequestCondition.java (`compareTo`), https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/RequestMappingInfo.java (`compareTo`).
  - Proven live by the routing tests (`/lists/active` keeps its ETag; `/lists/archived` returns the array).
- **F2 A non-numeric `{listId}` is 400.** `GET /lists/x` matches `{listId}`. The `long` conversion fails with `MethodArgumentTypeMismatchException`, and our advice answers 400, as for a non-numeric `groupId` today (`ActiveListTest`, `ListAccessTest.adr005_nonNumericIds_400`). The literal `archived` is never converted (F1).
- **F3 405 and its `Allow` header.**
  - `RequestMappingInfoHandlerMapping.handleNoMatch` throws `HttpRequestMethodNotSupportedException(method, helper.getAllowedMethods())`.
  - `getAllowedMethods()` returns only the declared methods of the partial matches. HEAD and OPTIONS are added only for an OPTIONS request, in `HttpOptionsHandler`.
  - The exception's `getHeaders()` writes `Allow` joined by `", "`.
  - So `PUT` and `DELETE` on `/lists/{listId}` (and on `/lists/archived`, where both GET mappings match) answer 405 with **`Allow: GET`** exactly.
  - Consistent with `AddItemTest.adr007_getOnTheLocation_405`, which gets exactly `PUT, DELETE`.
  - URLs: https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/RequestMappingInfoHandlerMapping.java (lines 257–270, 375–383, 546–552), https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/web/HttpRequestMethodNotSupportedException.java (`getHeaders`).
- **F4 HEAD maps to the GET handler.** `RequestMethodsRequestCondition.matchRequestMethod`: `if (requestMethod.equals(RequestMethod.HEAD) && getMethods().contains(RequestMethod.GET))` returns the GET condition. URL: https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/condition/RequestMethodsRequestCondition.java (lines 156–165).
- **F5 Security's cache headers on a 200 without `Cache-Control`.**
  - `CacheControlHeadersWriter.writeHeaders` writes only when the response has no `Cache-Control`, `Expires` or `Pragma` and the status is not 304.
  - It then writes `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`, `Pragma: no-cache` and `Expires: 0`.
  - URL: https://github.com/spring-projects/spring-security/blob/7.2.0/web/src/main/java/org/springframework/security/web/header/writers/CacheControlHeadersWriter.java (lines 58–77).
  - Expected 200 header set (MockMvc): `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`, `Content-Type: application/json`, `Expires: 0`, `Pragma: no-cache`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`. No `ETag`. This is the set `ListETagTest.problemHeaders()` already pins, with `application/json` instead of `application/problem+json`.
- **F6 Mapping the native weeks statement (prompt item 1).**
  - Spring Data JPA 4.2.0 without a mapping (rejected):
    - For a record return type, `NativeJpaQuery.getTypeToQueryFor` passes the class itself.
    - `AbstractJpaQuery.TupleConverter.instantiateDto` fills the constructor by position.
    - It does **no type conversion** and fails with "Cannot find compatible constructor for DTO projection" when a value's class does not fit.
    - An interface projection looks values up by alias (exact name, then snake_case) and converts with `DefaultConversionService` plus `Jsr310Converters`. That set has no `OffsetDateTime→Instant` converter, and unquoted camelCase aliases are folded to lower case by PostgreSQL.
    - URLs: https://github.com/spring-projects/spring-data-jpa/blob/4.2.0/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/query/NativeJpaQuery.java , https://github.com/spring-projects/spring-data-jpa/blob/4.2.0/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/query/AbstractJpaQuery.java , https://github.com/spring-projects/spring-data-jpa/blob/4.2.0/spring-data-jpa/src/main/java/org/springframework/data/jpa/util/TupleBackedMap.java , https://github.com/spring-projects/spring-data-commons/blob/4.2.0/src/main/java/org/springframework/data/projection/ProxyProjectionFactory.java , https://github.com/spring-projects/spring-data-commons/blob/4.2.0/src/main/java/org/springframework/data/convert/Jsr310Converters.java
  - pgjdbc 42.7.14 `TypeInfoCache`:
    - `timestamptz` is reported as `Types.TIMESTAMP` / `java.sql.Timestamp`; `int8` (`count(*)`) as `Types.BIGINT` / `java.lang.Long`.
    - URL: https://github.com/pgjdbc/pgjdbc/blob/REL42.7.14/pgjdbc/src/main/java/org/postgresql/jdbc/TypeInfoCache.java
  - Hibernate 7.4.15:
    - `PostgreSQLDialect.resolveSqlTypeDescriptor` remaps it: `if ( "timestamptz".equals( columnTypeName ) ) { jdbcTypeCode = TIMESTAMP_UTC; }`, commented "we use it only for mapping Instant".
    - `QuerySettings` `hibernate.query.native.prefer_jdbc_datetime_types` defaults to `false`.
    - URLs: https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/dialect/PostgreSQLDialect.java , https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/cfg/QuerySettings.java
  - **Chosen mapping:** a JPA `@SqlResultSetMapping` with `@ConstructorResult(targetClass = ArchivedListRow.class)` and typed columns: `@ColumnResult(name = "id", type = Long.class)`, `started_at`/`closes_at`/`closed_at` with `type = Instant.class`, and `not_bought_count` with `type = Long.class`. It is used through Spring Data's `@NativeQuery(value = ..., sqlResultSetMapping = "ArchivedListRow")`.
    - Hibernate resolves each `@ColumnResult` through `ResultMementoBasicStandard`, which uses the explicit Java type and chooses the JDBC type from the reported SQL type (`TIMESTAMP_UTC` for `timestamptz`, as above). So the column is read like the entity's `Instant` fields.
    - `NativeJpaQuery.createJpaQuery` calls `createNativeQuery(em, query, sqlResultSetMapping)` when the mapping is set. `TupleConverter.convert` returns a value that is not a `Tuple`/`Object[]` unchanged, so the records Hibernate built pass through.
    - URLs: https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/boot/query/SqlResultSetMappingDescriptor.java , https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/query/internal/ResultMementoBasicStandard.java , https://raw.githubusercontent.com/spring-projects/spring-data-jpa/4.2.0/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/NativeQuery.java
    - The record's components are boxed `Long`, so Hibernate's constructor lookup needs no primitive/wrapper matching. Aliases are lower-case snake_case, exactly the labels PostgreSQL returns.
    - **Not read in source:** the final `TIMESTAMP_UTC` → `Instant` step in `CompleteResultBuilderBasicValuedStandard`, and how column labels are matched. The first test proves both. `closedAt`, `startedAt` and `closesAt` are compared STRICT with the values read by JDBC, and `notBoughtCount` exactly. If the mapping does not give `Instant` values equal to the stored ones, I stop and report before choosing another mapping.
- **F7 HEAD body.**
  - Servlet 6 `HttpServlet.doHead` calls `doGet` with the real response; Tomcat 11.0.27 drops the body in `Http11Processor.prepareResponse` (`VOID_FILTER`). This is the step 1f finding (prompts/1f-report.md).
  - MockMvc has no connector, so it keeps the bytes. The HEAD tests therefore assert status 200, the exact GET header set, and bytes equal to the GET body, as `ListETagTest.adr010_head_sameRule_sameStatusAndHeaders` does. This differs from the prompt's "200 without a body" (see Differences).
- **F8 Existing tests that this step changes: none.** I searched `backend/src/test` for `GET .../lists/{id}`, `.../lists/archived`, `/lists/x`, `head(` and 405. The only list paths with ids are `.../lists/{listId}/items...` (add, quantity, status, edit, delete) and `.../lists/active`. No test requests `GET`, `PUT` or `DELETE` on `.../lists/{listId}` or `.../lists/archived`, so no expected status changes. `AddItemTest.adr007_getOnTheLocation_405` (the item path) is unaffected: its partial matches are still only the item mappings.

## Files

Main (`backend/src/main/java/io/github/shtaigen/reshima/list/`):

| File | Change |
|---|---|
| `ArchivedListRow.java` (new) | Package-private `record ArchivedListRow(Long id, Instant startedAt, Instant closesAt, Instant closedAt, Long notBoughtCount)`: the target of the `@ConstructorResult` (F6). It never leaves the service. |
| `ArchivedListSummary.java` (new) | `public record ArchivedListSummary(long id, Instant startedAt, Instant closesAt, Instant closedAt, long notBoughtCount)`: one element of the weeks array, mapped by hand from the row (ADR-004). |
| `ArchivedListResponse.java` (new) | `public record ArchivedListResponse(long id, Instant startedAt, Instant closesAt, Instant closedAt, List<ItemResponse> items)`: one archived week. No `revision`, has `closedAt` (prompt item 2). |
| `WeekList.java` | Class-level `@SqlResultSetMapping(name = "ArchivedListRow", classes = @ConstructorResult(...))` (F6). No other change. |
| `WeekListRepository.java` | Two queries (SQL below): `findArchivedWeeksForCaller(groupId, caller)` → `List<ArchivedListRow>` with `@NativeQuery(..., sqlResultSetMapping = "ArchivedListRow")`, and `findArchivedForCaller(listId, groupId, caller)` → `Optional<WeekList>` with `@Query(nativeQuery = true)`. Javadoc naming ADR-007 History API and BR-01. |
| `ListService.java` | `@Transactional(readOnly = true) List<ArchivedListSummary> archivedWeeks(long caller, long groupId)`: step 1 `findCallerRole` → `NotFoundException`; step 2 the weeks → summaries. `@Transactional(readOnly = true) ArchivedListResponse archivedWeek(long caller, long groupId, long listId)`: step 1 `findArchivedForCaller` → `NotFoundException`; step 2 `list.getItems()` sorted by `ItemOrder.COMPARATOR`, mapped by `ItemResponse::from`. No logs. |
| `ListController.java` | `@GetMapping("/api/groups/{groupId}/lists/archived")` and `@GetMapping("/api/groups/{groupId}/lists/{listId}")`, each with `@ResponseStatus(HttpStatus.OK)` and `@ApiResponse` 400/401/404 with `ProblemResponses` constants, as the other operations do. springdoc derives the 200 schema from the return type: an array of `ArchivedListSummary`, and `ArchivedListResponse`. No `Cache-Control`, no `ETag`, no `HttpServletResponse`. The class javadoc gains "history". |

Docs: `backend/CLAUDE.md` gets a short section "History (ADR-007 History API)":
- the two endpoints and that both are ARCHIVED only (the ACTIVE list → 404);
- membership is in the SQL: the role statement, then the weeks statement joined with membership; one week through the joined list statement;
- `notBoughtCount` is a subquery and the items are not loaded;
- no ETag, no `Cache-Control` from the controller (Security's defaults stay);
- no filter parameter (the client filters), no paging.

Tests (`backend/src/test/java/io/github/shtaigen/reshima/list/`): `ArchivedWeeksTest`, `ArchivedWeekTest`, `HistoryHttpTest` (new); `ListApiDocsTest` (extended). They reuse the static helpers of `ListETagTest` (`headers`, `securityHeaders`, `SECURITY_CACHE_CONTROL`) and `ListApiTest` (`owner`, `runCloseAt`, `itemJson`, `addedItem`, ...). `WeeklyCloseJobTest.FIRST_CLOSE`/`SECOND_CLOSE` are used, plus a third close `2026-12-26T20:00:00Z`. No existing test changes (F8).

Report: `prompts/1g-2-report.md` after implementation.

## SQL

List of weeks, one read-only transaction:
```sql
-- step 1 (existing findCallerRole); no row → 404
select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller
-- step 2
select l.id, l.started_at, l.closes_at, l.closed_at,
       (select count(*) from items i where i.list_id = l.id and i.status = 'NEEDED') as not_bought_count
from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = :caller
where l.group_id = :groupId and l.status = 'ARCHIVED'
order by l.closes_at desc, l.id desc
```

One week, one read-only transaction:
```sql
-- step 1; no row → 404
select l.* from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = :caller
where l.id = :listId and l.group_id = :groupId and l.status = 'ARCHIVED'
-- step 2: Hibernate's lazy load of WeekList.items
select i1_0.list_id, i1_0.id, ... from items i1_0 where i1_0.list_id=?
```

SQL log tests use the 1f approach: a Logback `ListAppender` on `org.hibernate.SQL` at DEBUG for one request. All statements are taken except the `CurrentUser` lookup (`from users`).
- **List of weeks:** exactly 2 statements.
  - (1) contains `from memberships m`, `m.group_id = ?`, `m.user_id = ?`, and no `week_lists`.
  - (2) contains `from week_lists l`, `join memberships m on m.group_id = l.group_id`, `m.user_id = ?`, `l.status = 'ARCHIVED'`, `(select count(*) from items i`, `order by l.closes_at desc, l.id desc`.
  - No statement selects rows of `items` (no `from items i1_0`).
- **One week:** exactly 2 statements, in order.
  - (1) contains `from week_lists l`, `join memberships m ...`, `l.id = ?`, `l.status = 'ARCHIVED'`.
  - (2) matches `\bfrom items\b` and contains `list_id=?`.

## Tests (ADR-016)
Archived weeks come from the real close job (`runCloseAt`). Items and their statuses are set through the API before each close. SQL is used only for the `id desc` tie (two ARCHIVED rows with equal `closes_at`, `closed_at` set, `closes_at > started_at`) and for deleting a user (no API, ADR-014). Assertions cover only the test's own groups.

`ArchivedWeeksTest` (`GET .../lists/archived`):
- `fr18_newGroup_200_emptyArray`.
- `fr18_nfr05_threeClosedWeeks_newestFirst_exactFields_activeNeverIncluded`:
  - STRICT JSON of `[{id, startedAt, closesAt, closedAt, notBoughtCount}]` built from the rows read by JDBC (`closedAt` = the close's `now`);
  - no other fields;
  - the current ACTIVE list's id absent.
- `fr18_br11_notBoughtCount_neededOnly_emptyWeek0_onlyBought0_deletedItemNotCounted`: four weeks with 2 NEEDED + 1 BOUGHT, none, only BOUGHT, and 2 added with 1 deleted → counts 2, 0, 0, 1.
- `nfr05_equalClosesAt_idDesc` (SQL rows).
- `br01_nonMember_and_missingGroup_sameFull404_memberAdded_200`: full body and `problemHeaders()` for both. After `addMember` the outsider gets 200 with the same array.
- `adr005_nonNumericGroupId_400`, `adr006_noToken_401`.

`ArchivedWeekTest` (`GET .../lists/{listId}`):
- `fr18_exactFields_closedAtNotNull_noRevision`:
  - STRICT `{id, startedAt, closesAt, closedAt, items}`;
  - `closedAt` equals the stored value;
  - no `revision` key.
- `nfr05_itemsOrdered_categoryThenNeededBeforeBoughtThenCreatedAtThenId`:
  - items in several categories, some BOUGHT through the API, `CLOCK` moved between adds, and an equal `created_at` pair for the id tie;
  - BOUGHT items show `boughtById`, `boughtByName`, `boughtAt` (via `itemJson`).
- `br08_authorDeletedAfterClose_addedByIdNull_nameKept`: a second member (`addMember`) adds through the API; the close runs; then `delete from users where id = ?`.
- `fr18_emptyArchivedWeek_itemsEmpty`.
- `br01_activeList_missingId_otherGroupMemberOfBoth_nonMember_sameFull404`: four cases, the same full body and headers, each paired with the 200 of the counter-case.
- `adr005_nonNumericGroupIdOrListId_400`, `adr006_noToken_401`.
- `adr007_queryParameterIgnored_allItems`: `?status=NEEDED` returns the same body as without it.
- `br12_weekUnchangedAfterLaterClose`: the body before equals the body after one more `runCloseAt` a week later.

`HistoryHttpTest`:
- `adr007_activeLiteralStillRoutesToView_withEtag`: 200, `ETag: W/"<id>-0"`, body has `revision`.
- `adr007_putAndDeleteOnListPath_405_allowGet`, for `/lists/{id}` and `/lists/archived`: `METHOD_NOT_ALLOWED` body and `Allow` exactly `GET` (F3).
- `adr007_head_bothPaths_200_sameHeadersAndBytesAsGet` (F7).
- `adr010_bothOk_exactHeaders_securityDefaults_noEtag` (F5).
- `adr007_archivedWeeks_sqlLog_roleThenWeeks_noItemsRows` and `adr007_archivedWeek_sqlLog_listThenItems`.

`ListApiDocsTest`:
- `assertResponses` for `get /api/groups/{groupId}/lists/archived` and `get /api/groups/{groupId}/lists/{listId}` with `200, 400, 401, 404`.
- A new test checks that the 200 schema is `type: array` with `items.$ref` ending in `/ArchivedListSummary`, and the one week's `$ref` ends in `/ArchivedListResponse`.

Run: `.\mvnw.cmd -B verify` in `backend/`; all existing tests unchanged.

## Mutations (scratch runs, one at a time)
For each run: copy the file first, run the named test class, restore it, and compare SHA-256 with the copy, as in 1g-1.

| # | Mutation | Expected killer (effect) |
|---|---|---|
| M1 | `archivedWeeks` without step 1 (`findCallerRole`) | `ArchivedWeeksTest.br01_nonMember...`: 200 `[]` instead of 404 |
| M2 | One-week statement without `join memberships m ...` | `ArchivedWeekTest.br01_...nonMember...`: 200 instead of 404 |
| M3 | Weeks statement `(l.status = 'ARCHIVED' or true)` | `ArchivedWeeksTest.fr18_nfr05_threeClosedWeeks...`: the ACTIVE list appears (STRICT array mismatch) |
| M4 | One-week statement `(l.status = 'ARCHIVED' or true)` | `ArchivedWeekTest.br01_activeList...`: 200 instead of 404 |

M3 caveat: the ACTIVE row has `closed_at` null, so the mapped `Instant` is null and the record is still built (boxed). The effect shows as an extra element.

## Differences from the prompt
- **HEAD "without a body":** MockMvc keeps a HEAD handler's bytes, and Tomcat drops them (F7, the step 1f precedent). The test asserts status, exact headers, and bytes equal to the GET body. A real-Tomcat test would need a second Spring context; not planned.
- **SQL log filter:** the role statement touches neither `week_lists` nor `items`, so the 1f filter (`week_lists|items`) would drop it. The new tests take every Hibernate statement except the `users` lookup.

## Open questions
None. ADR-007 "History API" decides every point. `docs/decisions.md` is not changed by this step: marking the history Accepted is your docs commit.
