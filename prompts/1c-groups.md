# Step 1c: groups and members

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-003 (schema, cascades), ADR-004 (structure), ADR-005 (errors, including the 409 `code` rule), ADR-007 (the whole "Groups and members API" part is the specification of this step), ADR-011 (`closes_at`), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 1 (roles), section 3 "Common errors", FR-04, FR-05, FR-08, FR-09, FR-10, BR-01, BR-02, BR-03, BR-10, BR-16, NFR-05, NFR-08, section 5 (`groups`, `memberships`, `week_lists`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql`.
- Step 1b code: `user/CurrentUser.java`, `user/CurrentUserArgumentResolver.java`, `user/MeController.java`, `common/error/ApiExceptionHandler.java`, `Problems.java`, `ProblemTexts.java`; tests `support/ApiTest.java`, `support/TestJwt.java`, `user/MeEndpointTest.java`; `prompts/1b-report.md`.

## Goal
Groups and members as ADR-007 specifies: create a group (with its first ACTIVE list), list my groups, get one group, list members, change a role, remove a member or leave. Access by membership in the SQL itself (BR-01), 403 for a MEMBER on ADMIN operations (BR-02), 409 `LAST_ADMIN` (BR-03), the only member leaving deletes the group. No invites (FR-06, FR-07), no group settings (FR-11), no items.

## Scope
1. `group/` feature (ADR-004): entities for `groups` and `memberships`, and the minimal `WeekList` entity needed for LS-01 in `list/`. All must match V1 (`ddl-auto: validate` passes). For each entity field: column, nullability, source (V1 line or ADR).
2. Endpoints, bodies, status codes and orders exactly as the ADR-007 table. The caller comes from the `CurrentUser` parameter. DTOs are records; entities never leave the service layer.
3. FR-04 in one transaction as ADR-007 says. Defaults of the schedule (Saturday, 22:00, `Asia/Jerusalem`) are constants in one place in the service. `closes_at` is computed by one function (ADR-011 will reuse it): the first schedule moment strictly after now, in the group's time zone. Time comes from a `Clock` bean; check whether one exists already.
4. Membership changes in the exact order of the five steps in ADR-007, in one transaction, with the lock on the group row. Find out how to write that lock with the Spring Data JPA / Hibernate versions in `pom.xml` (native query, `@Lock`, or something else) and what SQL Hibernate actually emits on PostgreSQL for it (for example `for update` vs `for no key update`). Quote the source (documentation or Hibernate source, with a link) and show the emitted SQL from a test log in the plan or report. Explain why that lock mode serializes two concurrent membership changes of the same group.
5. Errors: 404 and 403 from the service give the fixed bodies of ADR-005. 409 gets the extension member `code` and the `detail` of its reason (ADR-005); `ProblemTexts` chooses the 409 text by reason, not by status. Logging as ADR-005 (403 at INFO; 404 and 409 not logged).
6. BR-16 validation of the name exactly as ADR-007: `strip()`, 1..50 code points, no NUL, the three fixed messages, missing or null name fails the same rule, the stored name is the stripped one.
7. NFR-08: each new operation lists its 4xx responses in OpenAPI. If the existing code has no pattern for this, propose one in the plan.
8. Update `backend/CLAUDE.md` briefly (membership-in-SQL rule, order of checks, lock, 409 `code`), with references to the ADRs. Do not repeat them.

If an ADR does not decide something you need (a status, a text, an order, a field, a lock mode), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
All API tests extend `ApiTest` and use tokens signed with `TestJwt` (a different `sub` per user); no network. Check database state with SQL (`JdbcTemplate`), not only responses. Time: a test clock that tests can set, shared through `ApiTest` like `JWKS`, so the cached context is not recreated per test class; explain the approach in the plan.

Every negative test proves its own reason: it asserts the status, the full Problem Details body (and `code` for 409, `errors[].message` for 400), that the database did not change, and that the same request with only that one cause removed succeeds.

- `closes_at` function (unit tests): before Saturday 22:00; exactly at 22:00 (→ next week); after it; a week across a daylight saving change in `Asia/Jerusalem` (dates and offsets taken from `java.time` zone rules in the test, not from memory), result still 22:00 local.
- Create: 201, `Location`, body; in the database one group with the default schedule, the creator's ADMIN membership, one ACTIVE list with `started_at` = the test clock and the expected `closes_at`.
- Name (BR-16): empty, spaces only, missing, `null`, 51 code points after strip, NUL → 400 with the right message; 50 code points with surrounding spaces → 201 and stored stripped; 50 emoji (surrogate pairs, 100 UTF-16 units) → 201 (proves code points).
- `GET /api/groups`: only the caller's groups, each with the caller's role, ordered by `name, id`.
- 404 (BR-01), for each group-scoped endpoint (`GET` group, `GET` members, `PUT` role, `DELETE` member): a non-member of an existing group gets exactly the same body as for a group id that does not exist; a member gets success with the same request. A removed member gets 404 afterwards.
- 403 (BR-02): a MEMBER changing a role, a MEMBER removing another member, a MEMBER removing a user id that is not in the group (403 before 404, step order); the same requests by an ADMIN succeed (or reach the next step).
- 404 target: an ADMIN targets an existing user who is not a member.
- 409 `LAST_ADMIN` (BR-03): the only ADMIN demotes themself; the only ADMIN leaves while other members remain. After another member is promoted, the same requests succeed.
- The only member leaves → 204; the group, its memberships and its lists are gone; `GET` of the group → 404.
- An ADMIN demotes another ADMIN; `PUT` with the same role again → 200, nothing changes; a MEMBER leaves → 204.
- Members response: fields exactly `userId, displayName, role, joinedAt`, no email.
- Lock: a deterministic test that holds a conflicting lock on the group row in a separate JDBC transaction, shows that a membership change does not complete while it is held and completes after release. Propose the exact mechanism and timeouts in the plan.

## Mutations (only for access checks, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status and/or wrong database state), then restore the file:
- remove the caller's membership condition from: the membership-change query (step 1), the `GET` group query, the `GET` members query, the `GET /api/groups` query;
- remove the ADMIN check (step 2);
- remove the last-ADMIN check (step 4): the test must see the change applied and zero ADMINs in the database;
- remove the lock from the step 1 query: the lock test must fail.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL query that touches group data, with where the caller's membership is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1c-report.md`: files created and changed, facts with sources, the emitted lock SQL, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1c, groups and members.
