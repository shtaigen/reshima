# Step 1f: ETag and 304 for the active list

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-010 (all of it; it is the specification of this step), ADR-005 (errors, texts, logs), ADR-007 ("Lists and items API", the "View" bullet), ADR-008 (`revision`), ADR-011 (a close creates a new list with a new id), ADR-014 (the `revision` bullet, not part of this step), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: LS-02, FR-12, FR-17, NFR-02, NFR-05, NFR-06, NFR-08, section 5 (`week_lists`, `items`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`week_lists`, `items`).
- Code: everything in `list/`, `common/security/SecurityConfig.java`, `common/openapi/ProblemResponses.java`, `common/error/*`, `user/CurrentUser.java`. Tests: `support/*`, all of `list/` (especially `ActiveListTest`, `ListAccessTest`, `ListApiTest`, `ListApiDocsTest`, `ListLogTest`); `prompts/1e-3-report.md`.

## Goal
`GET /api/groups/{groupId}/lists/active` with `ETag`, `If-None-Match` and 304 exactly as ADR-010 specifies. The 200 body does not change. No change to any other endpoint, no lock, no schema change, no `ShallowEtagHeaderFilter`, no weekly close job (step 1g).

## Scope
1. ETag `W/"<listId>-<revision>"` built in one place (propose where: `WeekList` or a small class in `list/`), used for the 200 and the 304.
2. `If-None-Match` rules of ADR-010: several header lines and comma-separated lists, weak comparison, `*`, a malformed header treated as absent (never 400), an empty header absent, `If-Modified-Since` ignored. Verify before you plan, with links to the source of the exact versions in `pom.xml` (Spring Framework of Spring Boot 4.2.0):
   - `org.springframework.http.ETag` (`parse`, `compare`, wildcard) and `HttpHeaders.getIfNoneMatch()`: what they do with each case of ADR-010, especially an unquoted value, `*` together with tags, broken quotes and a valid tag followed by junk. If they do not meet ADR-010 exactly, write a small parser of our own and say why.
   - whether Spring MVC checks `If-None-Match` again for a `GET` whose `ResponseEntity` carries an `ETag` (`HttpEntityMethodProcessor`, `ServletWebRequest.checkNotModified`), and with which parsing. ADR-010: one rule decides; Spring must never turn our 200 into a 304 (or the reverse) by different parsing. Show how the plan guarantees it.
3. One read-only transaction, no lock (ADR-010 "Reading"): statement 1 is the existing `findActiveForCaller` (membership and ACTIVE status in the SQL; no row → 404); a match → 304 without touching `items` (the lazy collection must not be initialized); otherwise the items in statement 2, and the 200 body and the ETag from the same list row. Propose the service return type that carries "not modified" vs "body" (the controller must not open a second transaction).
4. Responses: 200 with the body as today plus `ETag` and `Cache-Control: no-store`; 304 with no body, no `Content-Type`, the current `ETag` and the same `Cache-Control`. Verify in the Spring Security source (the version Spring Boot 4.2.0 brings, with links) what `HeaderWriterFilter` / `CacheControlHeadersWriter` do when the response already has `Cache-Control`, and on a 304; say which headers the 200, the 304 and a 404 of this endpoint carry, and list them exactly in the report. Other endpoints keep Spring Security's defaults.
5. Order (ADR-010): 401 → 400 (non-numeric `groupId`) → 404 → 304 or 200. The `If-None-Match` value is never logged (NFR-02 style: no input values); a 304 is not logged.
6. NFR-08: the operation lists 200, 304, 400, 401, 404; 304 without content; `If-None-Match` as a header parameter; `ETag` and `Cache-Control` as response headers on 200 and 304. Extend `ListApiDocsTest` (its helper checks only 4xx content today; 304 must have no content).
7. Update `backend/CLAUDE.md` briefly (the ETag, the 304 read path, no-store), with references to ADR-010. Do not repeat it.

If an ADR does not decide something you need, put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
All API tests extend `ListApiTest` (or `DataApiTest`) and use tokens signed with `TestJwt` (a different `sub` per user); no network. Time only through `ApiTest.CLOCK`. Lists and items in specific states (an archived list, a new ACTIVE list with revision 0) may be inserted or changed directly in SQL, respecting the V1 checks. Changes of the list that must raise `revision` go through the API (add, delta, status, edit, delete). All existing tests must still pass unchanged.

Every negative test proves its own reason: the status, the full body (STRICT for Problem Details; for 304 an empty body), the exact headers, and the same request with only that one cause removed gives the other answer (for a 200 that should have been 304 and the reverse: the same request with the matching or the non-matching tag).

- ETag: a new group → 200 with `ETag: W/"<listId>-0"` and `Cache-Control: no-store`; the header equals the body's `id` and `revision`.
- 304: the 200's ETag sent back → 304, empty body, no `Content-Type`, `ETag` equal to the current, `Cache-Control: no-store`; the full header set of 200 and 304 compared (only content headers may differ).
- Weak comparison: the same tag without `W/` → 304. A tag for the same list with another revision → 200.
- Lists: `"x", W/"<id>-<rev>"` in one line → 304; the same in two header lines → 304; `*` → 304.
- Malformed, each → 200 with the full body and the current ETag, and the same request with the well-formed value → 304: unquoted `<id>-<rev>`, `*, W/"<id>-<rev>"`, a broken quote `W/"<id>-<rev>`, a valid tag followed by junk (`W/"<id>-<rev>", junk`), an empty header.
- Every change raises the ETag: after an add, a delta, a status change, an edit and a delete (each through the API), the previous ETag → 200 with the new ETag (`revision + 1`). A repeated status `PUT` (no write) → the previous ETag still gives 304.
- New week: the list has revision 0; in SQL archive it and insert a new ACTIVE list of the same group with revision 0; the old ETag → 200 with the new list's id in body and ETag. The same with both lists at the same non-zero revision.
- Access and order: a non-member sending the current, valid ETag of that group's list (and `*`) → 404 with the full body, while a member with the same header → 304; a missing group with `*` → 404; a non-numeric `groupId` with `*` → 400; no token with `*` → 401. Exact headers of the 404.
- The 304 reads no items: from the Hibernate SQL log (`org.hibernate.SQL`), a 304 emits exactly the one statement on `week_lists` joined with `memberships` and no statement on `items`; a 200 emits the `week_lists` statement before the `items` statement. Propose how to capture the log without slowing the suite (reuse `ListLogTest`'s approach if it fits; say whether a separate Spring context is created).
- The `If-None-Match` value does not appear in the log (extend `ListLogTest`).

## Mutations (only for access and the ETag comparison, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status, wrong headers or a wrong SQL log), then restore the file:
- the comparison done before the membership check (for example the list read without the `memberships` join for the 304 decision): the non-member test must fail with 304;
- the ETag without the list id (only `revision`): the new-week tests must fail;
- strong comparison instead of weak: the tag-without-`W/` test must fail;
- `*` not handled: the `*` tests must fail;
- a lenient parse that accepts the valid tag before junk: the junk test must fail;
- the items read before the comparison (the collection initialized on every request): the SQL log test must fail;
- `Cache-Control` not set by the controller: the header tests must fail.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement of the request, with where the caller's membership is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1f-report.md`: files created and changed, facts with sources, the exact headers of 200, 304 and 404, the SQL log of a 304 and a 200, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1f, ETag and 304 for the active list.
