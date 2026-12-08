# Step 1d: invites

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-003 (invites columns, Crockford Base32, cascades), ADR-005 (errors; the "Invites" bullet), ADR-007 (all of it: the seven steps of membership changes and the whole "Invites API" part, which is the specification of this step), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 1 (roles), section 3 "Common errors", FR-06, FR-07, BR-01, BR-02, BR-03, BR-15, NFR-08, section 5 (`invites`, `memberships`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (the `invites` table).
- Step 1c code: `group/GroupService.java`, `MembershipRepository.java`, `GroupRepository.java`, `GroupController.java`, `MemberController.java`, `common/error/ApiExceptionHandler.java`, `ProblemTexts.java`, `ConflictCode.java`, `common/openapi/ProblemResponses.java`; tests `support/ApiTest.java`, `support/TestJwt.java`, `support/MutableClock.java`, `group/GroupApiTest.java`, `group/MembershipLockTest.java`, `group/GroupApiDocsTest.java`; `prompts/1c-report.md`.

## Goal
Invites as ADR-007 specifies: create, list (ADMIN), revoke (ADMIN), join by code (any user). No share link, no settings, no items.

## Scope
1. `invites` entity (or native queries only, if you argue it is simpler) in `group/`, matching V1 (`ddl-auto: validate`). For each field: column, nullability, source (V1 line or ADR).
2. Endpoints, bodies, statuses and orders exactly as the ADR-007 invites table. The caller comes from the `CurrentUser` parameter; DTOs are records; entities never leave the service layer.
3. Code generator as its own component: `SecureRandom`, 10 characters from the ADR alphabet. Join input normalization exactly as ADR-007 (spaces and hyphens removed, `Locale.ROOT` upper case, `I`/`L` → `1`, `O` → `0`, then exactly 10 alphabet characters, otherwise 404 without a query).
4. Create: the native `insert ... on conflict (code) do nothing returning id`, at most 3 attempts, then 500. `expires_at = created_at + Duration.ofDays(7)`, constant in the service; time from the `Clock` bean, truncated to microseconds.
5. Create and revoke reuse steps 1 and 2 of 1c (group lock through the caller's membership, role read again), then 403 for a MEMBER. Reuse the 1c code; do not copy it.
6. Join in the four steps of ADR-007, in one transaction: lock the group through the invite (`for update of g`, literal native SQL, same reason as 1c), re-read the invite in a new statement, member → 200 with the current role and no write, else insert MEMBER.
   Verify before you plan, and quote the source with a link (PostgreSQL documentation and, where the documentation is not explicit, the executor source, for example `nodeLockRows.c` / EvalPlanQual):
   - under Read Committed, a `select ... for update of g` that waited for a transaction which deleted the group row returns no row;
   - after waiting, the joined `invites` row (not locked) is returned as of the statement's start, which is why step 2 exists.
7. Errors: unknown, expired and revoked codes give the ordinary 404 body (ADR-005), identical byte for byte. Missing or null `code` → 400 without `errors`. Find out what the Jackson version in `pom.xml` does with a non-string `code` (a number, an object, an array) and report it; if the result is neither 400 (ADR-005 "wrong types") nor something the ADR covers, put it under "Open questions".
8. The code is never logged and never in `detail`. 403 log line as in 1c.
9. NFR-08: every new operation lists its 4xx responses; extend `GroupApiDocsTest`.
10. Update `backend/CLAUDE.md` briefly (join lock, code never logged, generator), with references to the ADRs. Do not repeat them.

If an ADR does not decide something you need (a status, a text, an order, a field, a lock), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
All API tests extend `ApiTest` (through `GroupApiTest` where useful) and use tokens signed with `TestJwt` (a different `sub` per user); no network. Time only through `ApiTest.CLOCK`. Check database state with SQL (`JdbcTemplate`), not only responses. Extend `GroupApiTest.state(..)` with the group's invites.

Tests must be able to force codes (collisions) without a second Spring context: propose in the plan how the generator is replaced once for all API tests (like `JWKS` and `CLOCK`), with a queue of forced codes and the real generator as fallback, reset before each test.

Every negative test proves its own reason: status, the full Problem Details body, the database unchanged, and the same request with only that one cause removed succeeds.

- Generator (unit): many codes, all 10 characters from the alphabet, every alphabet character seen. Normalization (unit): lower case, hyphens, spaces, `I`/`L`/`O` mapping, `U`, 9 and 11 characters, NUL, a non-ASCII letter.
- Create: 201, `Location`, body fields exactly `id, code, createdAt, expiresAt`; in the database `created_by` = caller, `created_at` = `CLOCK`, `expires_at` = + 7 days, `revoked_at` null.
- Collision: first forced code already exists → second code is used, one new row; three forced collisions → 500 with the fixed body and no new row.
- List: only usable invites of this group, ordered `created_at desc, id desc`; an invite whose `expires_at` equals `CLOCK` is not listed, one microsecond later than `CLOCK` is; revoked not listed; other groups' invites not listed.
- Revoke: 204 sets `revoked_at` = `CLOCK`; again → 204 and the first `revoked_at` stays; an expired invite → 204 and `revoked_at` set; another group's invite id (the caller is ADMIN in both groups) → 404 and that invite unchanged.
- 404 (BR-01) for create, list, revoke: a non-member of an existing group gets the same body as for a missing group id; a member with the same request succeeds or reaches the next step.
- 403 (BR-02): a MEMBER creates, lists, revokes; a MEMBER revokes a non-existent invite id (403 before 404); the same requests by an ADMIN succeed.
- Join: a new user → 200 with `{id, name, role: "MEMBER"}`, membership with `joined_at` = `CLOCK`; the code typed in lower case with a hyphen and with `O`/`I`/`L` works; two different users join with one code (reusable); an ADMIN and a MEMBER of the group join again → 200 with their own role, nothing written, `joined_at` unchanged.
- Join 404: unknown code, revoked code, expired code (`CLOCK` exactly at `expires_at`; one microsecond before it the join succeeds), a member using an expired code; all bodies identical; no membership written. A code with NUL → 404, not 500. Missing and null `code` → 400.
- The code does not appear in the log output of create, join success and join 404 (output capture).
- The only member leaves → the group's invites are gone (cascade).
- Locks: deterministic tests in the style of `MembershipLockTest` (holder in its own JDBC transaction, wait through `pg_blocking_pids`, every wait bounded). Move the holder helpers to a shared test class if you reuse them; `MembershipLockTest` must still pass unchanged in behaviour.
  - join waits while the group row is held `for update` and completes after release;
  - the holder locks the group and deletes it (the only member leaving) → join waits → holder commits → join 404 with the fixed body, no membership, no 500;
  - the holder locks the group and revokes the invite → join waits → holder commits → join 404 (proves step 2);
  - the holder locks the group and inserts the joining user's membership (the first tap of a double tap) → join waits → holder commits → 200, exactly one membership;
  - the holder inserts a new membership (a join in flight) → the only ADMIN, who was the only member, leaves and waits → holder commits → 409 `LAST_ADMIN`, the group still exists;
  - revoke and create wait while the group row is held;
  - a non-member's create does not wait for a held group lock (404 at once).

## Mutations (only for access checks and races, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect (wrong status and/or wrong database state), then restore the file:
- remove the caller's membership condition from the create/revoke locking query, and from the list role query;
- remove the ADMIN check, separately for create, list and revoke;
- remove `group_id = :groupId` from revoke's invite lookup;
- in join step 2, remove `revoked_at is null`, then separately `expires_at > :now`;
- remove join step 2 entirely (the revoke race test must fail);
- remove `for update of g` from the join locking query (the deleted-group or double-tap test must fail).
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL query that touches group or invite data, with where the caller's membership (or the invite) is checked.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1d-report.md`: files created and changed, facts with sources, emitted SQL of the locking queries from a test log, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1d, invites.
