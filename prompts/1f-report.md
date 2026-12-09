# Step 1f report: ETag and 304 for the active list (ADR-010)

Plan: `prompts/1f-plan.md` (F1..F7). Q1 (grammar) and Q2 (HEAD) were answered in ADR-010 before implementation.

## Files

Created (`backend/src/main/java/io/github/shtaigen/reshima/list/`):
- `ListETag.java`: `record ListETag(listId, revision)`, the only place the ETag is built: `opaqueTag()` = `<listId>-<revision>`, `headerValue()` = `W/"<listId>-<revision>"`.
- `IfNoneMatch.java`: our own parser of ADR-010 "Grammar of `If-None-Match`". It has three states (absent/malformed, `*`, tags) and uses weak comparison. It never throws or logs, and `toString` carries no value.
- `ActiveListView.java`: `sealed interface` with `NotModified(etag)` and `Modified(etag, body)`, the service result.

Changed:
- `ListService.active(caller, groupId, IfNoneMatch)` → `ActiveListView`. Statement 1 (membership in the SQL) → 404 or ETag; a match → `NotModified` without touching `items`; otherwise statement 2 (items) → `Modified`.
- `ListController.active(...)`:
  - takes `HttpServletRequest`/`HttpServletResponse`;
  - parses the raw header lines, sets `ETag` and `Cache-Control: no-store`, returns the body (200) or sets 304 and returns `null`;
  - `@ResponseStatus` removed, and no `ResponseEntity` (F3, F4);
  - OpenAPI: explicit 200 (schema and headers), 304 (`content = @Content()`, headers) and the `If-None-Match` header parameter.
- `backend/CLAUDE.md`: three bullets under "Lists and items".

Tests created: `list/ListETagTest.java` (24 runs), `list/IfNoneMatchTest.java` (44 runs, plain unit). Tests changed: `ListLogTest` (+1 test), `ListApiDocsTest` (304 in the active list's codes, the helper checks that 304 has no `content`, +1 test). No other test changed.

## Facts with sources
Versions from `spring-boot-dependencies-4.2.0.pom`: Spring Framework 7.1.0, Spring Security 7.2.0, Hibernate 7.4.15.Final, Tomcat 11.0.27; springdoc 3.2.1 (`pom.xml`). All read from the `-sources.jar` of those versions in `~/.m2`, except Hibernate and Tomcat (GitHub tags).

- F1 `ETag.parse` is lenient: it skips junk after or between tags, accepts `*` with tags, accepts any character inside quotes, and does not recognise `w/`. https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/http/ETag.java
- F2 `HttpHeaders.getIfNoneMatch()` → `getETagValuesAsList` → `Assert.notEmpty(tags, "... with value '<value>'")`: a malformed or empty value throws `IllegalArgumentException` (a 500 whose message holds the value). https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/http/HttpHeaders.java
- F3 `HttpEntityMethodProcessor.handleReturnValue`: a `ResponseEntity` with status 200 on GET/HEAD → `isResourceNotModified` → `ServletWebRequest.checkNotModified(etag, lastModified)`, which parses `If-None-Match` with `ETag.parse` and can set 304. https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/HttpEntityMethodProcessor.java , https://github.com/spring-projects/spring-framework/blob/v7.1.0/spring-web/src/main/java/org/springframework/web/context/request/ServletWebRequest.java
- F4 The plain-body path has no conditional logic (`RequestResponseBodyMethodProcessor`, `AbstractMessageConverterMethodProcessor`). `ServletInvocableHandlerMethod.invokeAndHandle` applies `@ResponseStatus` after the handler, which would overwrite a 304. A `null` return with an `HttpServletResponse` parameter (`ServletResponseMethodArgumentResolver` sets `requestHandled`) writes no body. Proven live: `W/"<id>-<rev>", junk` → 200 with the body. Spring's parser would have answered 304 here.
- F5 Spring Security 7.2.0 `CacheControlHeadersWriter.writeHeaders` does not write when `Cache-Control`, `Expires` or `Pragma` is present, or when the status is 304. `HeaderWriterFilter` writes on commit or after the chain. https://github.com/spring-projects/spring-security/blob/7.2.0/web/src/main/java/org/springframework/security/web/header/writers/CacheControlHeadersWriter.java , https://github.com/spring-projects/spring-security/blob/7.2.0/web/src/main/java/org/springframework/security/web/header/HeaderWriterFilter.java . Confirmed by mutation 7: without our header, the 200 gets Security's three cache headers and the 304 gets none.
- F6 springdoc 3.2.1: servlet request and response parameters are ignored (`RequestService.addRequestWrapperToIgnore`). A single empty `@Content()` gives an empty `Content`, which `GenericResponseService.buildApiResponses` sets to null, so the 304 has no content (confirmed by `ListApiDocsTest`).
- F7 Hibernate 7.4.15 `SqlStatementLogger`: logger `org.hibernate.SQL`; `LOG.isDebugEnabled()` is checked on every statement, so the test raises the level at runtime in the shared context. https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/engine/jdbc/spi/SqlStatementLogger.java
- HEAD (new, see "Differences"): Servlet 6 `HttpServlet.doHead` (Tomcat 11.0.27) calls `doGet` with the real response unless the deprecated `jakarta.servlet.http.legacyDoHead` init parameter is set. The body is dropped by the connector: `Http11Processor.prepareResponse` adds `VOID_FILTER` for HEAD ("Any entity body, if present, should not be sent"). https://raw.githubusercontent.com/apache/tomcat/11.0.27/java/jakarta/servlet/http/HttpServlet.java , https://raw.githubusercontent.com/apache/tomcat/11.0.27/java/org/apache/coyote/http11/Http11Processor.java

## Exact headers (MockMvc, http; pinned by `ListETagTest`)
- 200: `Cache-Control: no-store`, `Content-Type: application/json`, `ETag: W/"<listId>-<revision>"`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`.
- 304: `Cache-Control: no-store`, `ETag: W/"<listId>-<revision>"`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`. Empty body, no `Content-Type`.
- 404 (also the 400 of a non-numeric `groupId`): `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`, `Content-Type: application/problem+json`, `Expires: 0`, `Pragma: no-cache`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`. No `ETag`.
- 401: Problem Details body, `WWW-Authenticate: Bearer`, no `ETag`.
- Other endpoints are unchanged (Security's defaults).

## SQL log
From `.\mvnw.cmd -B test "-Dtest=ListETagTest#adr010_304ReadsNoItems_sqlLog+adr010_200ReadsListThenItems_sqlLog" -Dlogging.level.org.hibernate.SQL=DEBUG`. Each request starts with the `users` lookup of `CurrentUser`.

304:
```
select u1_0.id,u1_0.created_at,u1_0.display_name,u1_0.email,u1_0.firebase_uid from users u1_0 where u1_0.firebase_uid=?
select l.* from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = ?
where l.group_id = ? and l.status = 'ACTIVE'
```
200:
```
select u1_0.id,u1_0.created_at,u1_0.display_name,u1_0.email,u1_0.firebase_uid from users u1_0 where u1_0.firebase_uid=?
select l.* from week_lists l
join memberships m on m.group_id = l.group_id and m.user_id = ?
where l.group_id = ? and l.status = 'ACTIVE'
select i1_0.list_id,i1_0.id,i1_0.added_by,i1_0.added_by_name,i1_0.bought_at,i1_0.bought_by,i1_0.bought_by_name,i1_0.category,i1_0.created_at,i1_0.name,i1_0.name_normalized,i1_0.note,i1_0.quantity,i1_0.status,i1_0.unit,i1_0.updated_at,i1_0.version from items i1_0 where i1_0.list_id=?
```
The caller's membership is checked in the `week_lists` statement (the `join memberships m ... m.user_id = ?`).

## Test results
`.\mvnw.cmd -B verify` in `backend/`: **459 tests, 0 failures, 0 errors, BUILD SUCCESS**, run on the final code after all mutations were restored. `ListETagTest` 24, `IfNoneMatchTest` 44, `ListLogTest` 4, `ListApiDocsTest` 2.

The SQL log test reuses the cached Spring context: it attaches a Logback `ListAppender` to `org.hibernate.SQL` and sets DEBUG for one request, restoring both in `finally`. There are no new properties, so no new context is created.

## Mutations (each in a scratch run of `ListETagTest`, then restored; `grep MUTATION` finds nothing)
| # | Mutation | Killed by (effect) |
|---|---|---|
| 1 | 304 decided from the list read without the `memberships` join, before `findActiveForCaller` | `br01_nonMemberWithCurrentEtagOrStar_404_memberWithSameHeader_304`: expected 404, was **304**. Also both SQL log tests (statement without the join; 3 statements on a 200) |
| 2 | ETag without the list id (`opaqueTag()` = revision) | `ls02_newWeek_sameRevision0_…` and `ls02_newWeek_sameNonZeroRevision_…`: the old ETag → expected 200, was **304** (the new week's list matched). All other tests failed on the header format |
| 3 | Strong comparison (a tag without `W/` never matches our weak ETag) | `adr010_weakComparison_tagWithoutW_304`: expected 304, was **200**. Also the well-formed counterpart `"<id>-0"` of the unquoted case |
| 4 | `*` not handled (treated as absent) | `adr010_star_304` and the member counter-cases of the four access tests: expected 304, was **200** |
| 5 | Lenient parse: keep the tags before junk (both after a comma and right after the quote) | malformed cases `valid tag, then junk` and `valid tag, junk after the quote`: expected 200, was **304** |
| 6 | `list.getItems().size()` before the comparison | `adr010_304ReadsNoItems_sqlLog`: expected 1 statement, was **2** (the `items` load) |
| 7 | `Cache-Control` not set by the controller | all 24 on the exact headers. The 304 had no `Cache-Control`; the 200 had Security's `no-cache, no-store, max-age=0, must-revalidate` plus `Pragma` and `Expires` |

## Differences from the prompt and the plan
- **HEAD body.** ADR-010 says HEAD gets "the same rule, status and headers, no body". MockMvc has no connector, so it keeps the bytes a HEAD 200 handler writes; Tomcat drops them in `Http11Processor.prepareResponse` (`VOID_FILTER`, source above). The test `adr010_head_sameRule_sameStatusAndHeaders` asserts:
  - the 304: status, exact headers and empty body;
  - the 200: status and exact headers, and that the bytes equal the GET body, so HEAD differs from GET only where Tomcat acts.
  It was renamed from the plan's `…_noBody`. A test against a real Tomcat (`webEnvironment = RANDOM_PORT`) would need a second Spring context and container; not done. Decide if you want it.
- **New-week tests send the server's own ETag.** The plan had them build the old ETag with the test helper. With mutation 2 that made every test fail on the header format instead of the effect, so both `ls02` tests now take the old ETag from the earlier 200's `ETag` header, as a client does. The non-zero test's check before the close is status-only. After this change, mutation 2 fails both tests by the effect (304 instead of 200).
- Extra malformed case `W/"<id>-<rev>"junk` (junk right after the quote, no comma), next to the prompt's `W/"<id>-<rev>", junk`.
- `ActiveListView`, `ListETag` and `IfNoneMatch` are package-private; `ListService.active` stays `public` (as before), returning the package-private type.
- ADR-010's status line is still "Planned"; marking it accepted is for your docs commit.

Nothing committed.
