# Step 1f plan: ETag and 304 for the active list (ADR-010)

## Context
NFR-06 / FR-17: the client polls `GET /api/groups/{groupId}/lists/active` every 5 s. ADR-010 (step 1f review) specifies a weak ETag `W/"<listId>-<revision>"`, `If-None-Match` → 304 without reading items, `Cache-Control: no-store`, and "one rule decides" (Spring must never re-decide with its own parsing). This step implements exactly that for this one endpoint. The 200 body is unchanged; there is no change to other endpoints, no lock, no schema change, no `ShallowEtagHeaderFilter` and no close job.

## Verified facts (versions from `spring-boot-dependencies-4.2.0.pom` in `~/.m2`: Spring Framework 7.1.0, Spring Security 7.2.0, Hibernate 7.4.15.Final; springdoc 3.2.1 from `pom.xml`). All read from the `-sources.jar` of that exact version in `~/.m2`. Hibernate is read from the GitHub tag.

F1. `org.springframework.http.ETag.parse` is lenient and does not meet ADR-010.
  https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/http/ETag.java
  - Unquoted `5-3`: the characters are skipped with a DEBUG "Unexpected char", giving an empty list. Same outcome as "absent".
  - `*, W/"5-3"`: gives `[WILDCARD, W/"5-3"]`, so `*` together with tags is accepted. ADR-010 says this is malformed, which means 200.
  - Broken quote `W/"5-3`: ends `IN_QUOTES`, and the tag is never added, so the list is empty.
  - `W/"5-3", junk` and `W/"5-3"junk`: junk is skipped, so the valid tag is accepted. ADR-010 requires 200.
  - Inside quotes it accepts any character, including SP, controls, `,` and characters above 0xFF (outside RFC 9110 `etagc`). `w/` is not recognised as weak.
  - `compare(other, false)` is weak comparison on the unquoted tag (good). `isWildcard()` is identity with the private `WILDCARD`.
F2. `HttpHeaders.getIfNoneMatch()` → `getETagValuesAsList` calls `Assert.notEmpty(tags, "Could not parse header '..' with value '<value>'")`, so an unquoted, broken or empty header throws `IllegalArgumentException`. That would be a 500, and our catch-all logs the exception, so the header value would reach the log (NFR-02). It must not be used.
  https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/http/HttpHeaders.java
  → **Our own parser** (`IfNoneMatch`), because of F1 and F2.
F3. Spring MVC re-checks the condition. `HttpEntityMethodProcessor.handleReturnValue`: for a `ResponseEntity` with status exactly 200 on GET/HEAD, `isResourceNotModified` takes the response `ETag` and calls `ServletWebRequest.checkNotModified(etag, lastModified)`. That method parses each `If-None-Match` line with `ETag.parse` (F1, weak compare) and, on a match, sets 304 and skips the body. So a `ResponseEntity` 200 with our ETag and `W/"<id>-<rev>", junk` would become 304. On the other hand, `*` alone on GET never matches in Spring (`"*".equals(tag)` is false).
  https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/HttpEntityMethodProcessor.java
  https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/web/context/request/ServletWebRequest.java
F4. How the plan makes sure only our rule decides: **no `ResponseEntity`** on this endpoint. Spring MVC source facts this relies on:
  - `RequestResponseBodyMethodProcessor.handleReturnValue` / `AbstractMessageConverterMethodProcessor` contain no ETag or not-modified logic (no occurrence of `ETag`, `NotModified` or `IF_NONE_MATCH` in the latter).
  - `ServletInvocableHandlerMethod.invokeAndHandle`: if the method has `@ResponseStatus`, `setResponseStatus` runs **after** the handler and would overwrite a 304. So the method has **no `@ResponseStatus`**, and the 200 is the servlet default. A `null` return with `mavContainer.isRequestHandled()` ends the request without writing a body.
  - `ServletResponseMethodArgumentResolver.resolveArgument` sets `mavContainer.setRequestHandled(true)` for an `HttpServletResponse` parameter.
  - No `ShallowEtagHeaderFilter` and no `WebContentInterceptor` exist in the project.
  The controller takes `HttpServletRequest` and `HttpServletResponse`. It sets `ETag` and `Cache-Control` itself and returns the body (200) or sets 304 and returns `null`. A mutation-free test pins it: `W/"<id>-<rev>", junk` → 200 with body (this test fails if anyone switches to `ResponseEntity`).
  Sources: `.../spring-webmvc/.../ServletInvocableHandlerMethod.java`, `.../ServletResponseMethodArgumentResolver.java`, `.../RequestResponseBodyMethodProcessor.java`, `.../AbstractMessageConverterMethodProcessor.java` (same tag v7.1.0).
F5. Spring Security 7.2.0 `CacheControlHeadersWriter.writeHeaders` returns without writing when the response already has `Cache-Control`, `Expires` or `Pragma`, **or** its status is 304. `HeaderWriterFilter` (default, not eager) writes the headers when the response is committed or after the chain, so it runs after our controller sets `Cache-Control`. The default writers (`HeadersConfigurer.getHeaderWriters`) are content-type-options, XSS, cache-control, HSTS (secure requests only), frame-options; the rest are null by default.
  https://github.com/spring-projects/spring-security/blob/7.2.0/web/src/main/java/org/springframework/security/web/header/writers/CacheControlHeadersWriter.java
  https://github.com/spring-projects/spring-security/blob/7.2.0/web/src/main/java/org/springframework/security/web/header/HeaderWriterFilter.java
  https://github.com/spring-projects/spring-security/blob/7.2.0/config/src/main/java/org/springframework/security/config/annotation/web/configurers/HeadersConfigurer.java
  Expected headers (MockMvc, http; tests pin the observed set exactly, and the report lists them):
  - 200: `Content-Type: application/json`, `ETag: W/"<id>-<rev>"`, `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `X-XSS-Protection: 0`, `X-Frame-Options: DENY`. No `Pragma` or `Expires`.
  - 304: the same without `Content-Type`; empty body.
  - 404 (and 400/401): Problem Details `Content-Type`, Security's `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`, `Pragma: no-cache`, `Expires: 0`, the three `X-` headers, no `ETag`. The headers are set only after the service returns, so an error never carries them.
  Other endpoints are untouched and keep Security's defaults.
F6. springdoc 3.2.1:
  - `HttpServletRequest` and `HttpServletResponse` parameters are ignored (`webmvc/core/service/RequestService`: `addRequestWrapperToIgnore`).
  - An `@ApiResponse` without `content` gets the return type's content (`GenericResponseService.buildApiResponses`: `getContent()==null → buildContent`). With exactly one empty `@Content()`, `SpringDocAnnotationsUtils.getContent` returns an empty `Content`, and `buildApiResponses` then sets `content` to null. So the 304 is declared with `content = @Content()`.
  - `@ApiResponse(headers = @Header(...))` is read by `SpringDocAnnotationsUtils.getHeaders`.
  - The 200 is declared explicitly (with its schema and headers), since there is no `@ResponseStatus`.
  - `If-None-Match` is a method-level `@Parameter(in = ParameterIn.HEADER, name = "If-None-Match", required = false, schema = @Schema(type = "string"))`.
  The extended `ListApiDocsTest` verifies all of this.
F7. Hibernate 7.4.15 `SqlStatementLogger`: `private static final Logger LOG = Logger.getLogger("org.hibernate.SQL")`; `logStatement` checks `LOG.isDebugEnabled()` on every call and logs `LOG.debug(statement)`, the SQL only. So a test can raise `org.hibernate.SQL` to DEBUG at runtime in the shared context. https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/engine/jdbc/spi/SqlStatementLogger.java

## Design

### New files in `list/`
- `ListETag.java`: `record ListETag(long listId, long revision)`, the only place the ETag is built (ADR-010).
  - `static ListETag of(WeekList list)`.
  - `String opaqueTag()` → `"<listId>-<revision>"` (decimal).
  - `String headerValue()` → `W/"<listId>-<revision>"`.
  It is a record rather than a `WeekList` method so that the 304 path, the parser and unit tests use it without an entity.
- `IfNoneMatch.java`: the parsed condition. `static IfNoneMatch parse(Enumeration<String> lines)` and `boolean matches(ListETag current)`. It has three states: `ABSENT` (no header, empty header, or malformed), `ANY` (`*`), and `Tags(Set<String> opaqueTags)`. Rules (ADR-010 "Grammar of `If-None-Match`"):
  - Lines are combined as one comma-separated list (RFC 9110 §5.3).
  - Elements are split on `,` outside quotes, with OWS = SP/HTAB trimmed. Empty elements and a leading or trailing comma are ignored (RFC 9110 §5.6.1.2).
  - Each element must be exactly `[W/]"<etagc*>"`: `W/` case-sensitive, `etagc` = `%x21 / %x23-7E / %x80-FF`, nothing after the closing quote. Anything else makes the whole header malformed (`ABSENT`). This covers unquoted values, broken quotes and a valid tag followed by junk.
  - `*` is valid only as the sole element of the combined value. `*` with tags, or `*, *`, is malformed.
  - No elements at all (an empty header, or only whitespace and commas) is `ABSENT`.
  - `matches`: `ANY` → true; `Tags` → contains `current.opaqueTag()` (weak comparison: `W/` ignored on both sides); `ABSENT` → false.
  - It never throws and never logs. Its `toString` does not include the value.
- `ActiveListView.java`: `sealed interface ActiveListView permits NotModified, Modified` with `ListETag etag()`. `record NotModified(ListETag etag)` and `record Modified(ListETag etag, ActiveListResponse body)`. This is the service return type, so the controller needs no second transaction.

### Changed
- `ListService.active(long caller, long groupId, IfNoneMatch condition)` returns `ActiveListView`, `@Transactional(readOnly = true)`, no lock:
  1. `findActiveForCaller` (statement 1; membership and ACTIVE in the SQL); no row → `NotFoundException` (404).
  2. `ListETag etag = ListETag.of(list)`.
  3. `condition.matches(etag)` → `NotModified(etag)`; `list.getItems()` is never touched, so the lazy collection stays uninitialized.
  4. Otherwise `list.getItems()` (statement 2), sorted by `ItemOrder.COMPARATOR`, → `Modified(etag, body)`. The body and the ETag come from the same `list` instance.
- `ListController.active(CurrentUser, @PathVariable long groupId, HttpServletRequest, HttpServletResponse)`:
  - It parses `request.getHeaders(IF_NONE_MATCH)` (raw lines, no Spring conversion; `@RequestHeader List<String>` would split a single line on commas inside quotes), then calls the service.
  - It then sets `ETag` = `view.etag().headerValue()` and `Cache-Control: no-store`.
  - `switch` on the view: `Modified m` → return `m.body()` (200 default); `NotModified` → `response.setStatus(304)` and return `null`.
  - The `@ResponseStatus(OK)` is removed (F4). OpenAPI:
    - explicit `@ApiResponse` 200, with `ActiveListResponse` schema and `@Header`s `ETag` and `Cache-Control`;
    - 304, with `content = @Content()` and the same two headers;
    - 400, 401 and 404 unchanged;
    - the `@Parameter` header (F6).
  - Order: 401 (filter) → 400 (`groupId` conversion, before the handler) → 404 (statement 1) → 304/200. No logging is added anywhere. A 304 is not an exception, so the advice never sees it.
- `backend/CLAUDE.md`, "Lists and items": two or three bullets.
  - The ETag comes only from `ListETag`, and `If-None-Match` only from `IfNoneMatch` (never Spring's `ETag.parse` / `getIfNoneMatch`).
  - The view returns no `ResponseEntity` and has no `@ResponseStatus` (Spring would re-check with lenient parsing).
  - A 304 never touches `items`; `Cache-Control: no-store` is set by the controller (ADR-010).

### SQL of a request (both in one read-only transaction; the `users` statements of `CurrentUser` come first, unchanged)
1. `select l.* from week_lists l join memberships m on m.group_id = l.group_id and m.user_id = ? where l.group_id = ? and l.status = 'ACTIVE'`. **The caller's membership is checked here**, in the SQL (BR-01). 304 stops here.
2. 200 only: Hibernate's lazy load `select ... from items i1_0 where i1_0.list_id=?`.

## Tests (all extend `ListApiTest`; `TestJwt` tokens; `ApiTest.CLOCK` only; no network)
New `ListETagTest` (API, `ListApiTest`). Every negative test asserts the status, the STRICT body (an empty body for 304), the exact header set, and the counter-request that differs by only the one cause:
- `adr010_newGroup_200_etagW0_noStore_matchesBodyIdAndRevision`.
- `adr010_sameEtag_304_emptyBody_noContentType_currentEtag_noStore_headerSetsCompared`: the header names and values of 200 and 304 are equal except `Content-Type` (and any content header).
- `adr010_weakComparison_tagWithoutW_304`. `adr010_otherRevisionSameList_200` (the counter case is the current tag → 304).
- `adr010_listInOneLine_304`, `adr010_listInTwoLines_304`, `adr010_star_304`.
- Malformed, each → 200 + full body + current ETag, then the same request with the well-formed value → 304 (parameterized): unquoted `<id>-<rev>`; `*, W/"<id>-<rev>"`; `W/"<id>-<rev>`; `W/"<id>-<rev>", junk`; an empty header. The junk case also proves F4: Spring's re-check would have answered 304.
- `adr010_everyChangeRaisesEtag`: add, delta, status, edit and delete through the API. After each, the previous ETag → 200 with `revision + 1` in the ETag and the body. `adr010_repeatedStatusPut_noWrite_previousEtagStill304`.
- `ls02_newWeek_oldEtag_200_newListId`: revision 0 → `archiveAndStartNew` (SQL) → the old ETag → 200 with the new id. The same at an equal non-zero revision (both lists set by SQL `update week_lists set revision = 3`, within V1 checks). Counter case: the new list's ETag → 304.
- Access and order (`br01_...`):
  - a non-member with the group's current ETag → 404 STRICT, exact headers (no `ETag`); the same with `*` → 404; a member with the same header → 304;
  - a missing group with `*` → 404;
  - `/api/groups/abc/lists/active` with `*` → 400;
  - no token with `*` → 401 (Problem Details body, `WWW-Authenticate: Bearer`).
- `adr010_head_sameRule_noBody` (ADR-010 "`HEAD`"): `HEAD` with the current ETag → 304, and with a non-matching tag → 200. Both have the same headers as the `GET` of the same case and an empty body.
- `adr010_304ReadsNoItems_sqlLog` / `adr010_200ReadsListThenItems_sqlLog`: a Logback `ListAppender` is attached to `org.hibernate.SQL` with the level set to DEBUG in the test and restored in `finally` (F7).
  - The same cached Spring context: no new properties, so no new context. Only that test pays for DEBUG.
  - Statements are filtered to those that mention `week_lists` or `items` (word match).
  - 304: exactly one, the statement-1 SQL (contains `join memberships m`), and none on `items`.
  - 200: the `week_lists` statement, then the `items` statement, in that order.
- `ListLogTest.nfr02_ifNoneMatchValueNotLogged`: requests with a unique `W/"<uuid>"`, a unique malformed value and a unique junk suffix (200, 304, 404) → `output.getAll()` contains none of them.
- `IfNoneMatchTest` (plain unit, no Spring), one case per rule of ADR-010 "Grammar of `If-None-Match`":
  - SP and HTAB as OWS; other whitespace is malformed;
  - empty elements and a leading or trailing comma are ignored; an empty line next to a valid line;
  - `w/` is malformed; SP, a control character or a character above 0xFF inside the quotes is malformed;
  - junk after the closing quote is malformed; `*, *` is malformed;
  - `""` (an empty tag) is valid and matches nothing; three lines.
- `ListApiDocsTest`:
  - `assertResponses` for the active list with `"200","304","400","401","404"`;
  - the helper asserts that `304` has no `content` key;
  - new assertions: the `If-None-Match` header parameter (`in: header`, not required), and `ETag` and `Cache-Control` under `headers` of 200 and 304.
  The other operations' assertions are unchanged.
- Existing tests: unchanged. `ActiveListTest` keeps passing (the body is identical, and the status is still 200).

## Mutations (scratch, one at a time, restored; each result in the report)
1. Comparison before membership: add a `findActiveByGroup` without the `memberships` join, used for the 304 decision. The non-member test must fail with 304.
2. ETag without the list id (`opaqueTag()` = revision only): the `ls02_newWeek_*` tests fail (304 instead of 200).
3. Strong comparison (`W/` must match too): `adr010_weakComparison_tagWithoutW_304` fails.
4. `*` not handled (`*` → `ABSENT`): the `*` tests fail (200 instead of 304; the non-member `*` test stays 404, and the member counter-case fails).
5. Lenient parse (stop at the first valid tag and ignore the rest): the junk case fails (304 instead of 200).
6. Items read first (`list.getItems().size()` before the comparison): the SQL log test fails (an `items` statement on the 304).
7. No `Cache-Control` from the controller: 200 shows Security's three headers, and the 304 has no `Cache-Control`, so the header tests fail.

## After approval
- Implement, then run `.\mvnw.cmd -B verify` in `backend/` and fix failures.
- Run one log: `.\mvnw.cmd -B test "-Dtest=ListETagTest#adr010_sameEtag*" -Dlogging.level.org.hibernate.SQL=DEBUG` for the report's SQL of a 200 and a 304.
- Write `prompts/1f-report.md`: files, facts with sources, the exact headers of 200/304/404, the SQL logs, test results, mutation results, and differences from the prompt. No commit.

## Open questions
None. The grammar and HEAD are decided in ADR-010 ("Grammar of `If-None-Match`" and "`HEAD`", step 1f plan review, 2026-12-09).
