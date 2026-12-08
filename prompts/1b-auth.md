# Step 1b: Firebase authentication, user provisioning, Problem Details

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-002 (versions), ADR-003 (schema, column choices), ADR-004 (structure), ADR-005 (errors), ADR-006 (authentication, token checks, provisioning, `GET /api/me`), ADR-016 (tests and mutation checks), ADR-019.
- `docs/requirements.md`: FR-01, section 3 "Common errors", NFR-01, NFR-03, NFR-04, section 5 (`users`).
- `backend/pom.xml`, `backend/src/main/resources/application.yml`, `backend/src/main/resources/db/migration/V1__initial_schema.sql`, the existing tests, `prompts/1a-report.md` (notes on build warnings).

## Goal
The backend accepts only valid Firebase ID tokens of project `reshima-1` (ADR-006), creates or updates the caller in `users` (FR-01), serves `GET /api/me`, and returns RFC 9457 Problem Details for every error, including 401/403 from Spring Security and a catch-all 500 (ADR-005, NFR-03). Tests never use the network. No groups, lists or items yet.

## Scope
1. Dependencies: the Boot 4.2 starter for an OAuth2 resource server and its test starter, if needed. Check names in the Spring Boot 4.2 documentation and the dependency coordinates page; name the source. No Firebase Admin SDK.
2. Security configuration exactly as ADR-006: our own `JwtDecoder` bean, RS256 only, JWK Set URL and issuer/audience from ADR-006, property `reshima.firebase.project-id`, one validator chain (Spring's timestamp validator with 60 s skew, issuer, audience, plus our validators for `sub`, `iat`, `auth_time`). No request to Google at startup. Stateless, CSRF off, `/api/**` authenticated, `/v3/api-docs/**` and `/swagger-ui/**` open.
3. Check in the Spring Security 7.2 source (and the Nimbus library it uses) what happens when a token has a `kid` that is not in the cached JWK Set (key rotation): is the set fetched again, and how often at most. Quote the class and method with a link. If our configuration needs a change for rotation to work, say so under "Open questions".
4. `user/` feature (ADR-004): entity for `users` (matches V1, `ddl-auto: validate` passes), repository, a service that resolves the caller from the `Jwt` as ADR-006 "User provisioning" says (create with `on conflict (firebase_uid) do nothing` then select; update `email`/`display_name` when changed; display name rules and email rules exactly as written there), and `GET /api/me` → `{id, email, displayName}`. DTOs are records.
5. Errors (`common/`): one `@RestControllerAdvice` extending `ResponseEntityExceptionHandler`, plus our `AuthenticationEntryPoint` and `AccessDeniedHandler`, all as ADR-005. 400 with `errors[{field, message}]` without rejected values. `detail` never contains an exception message, an input value or a token. Catch-all 500 logs the stack trace.
6. `accept-float-as-int: false` (ADR-005). Boot 4.2 uses Jackson 3: check in the Spring Boot 4.2 documentation the exact property (or the customizer, if there is no property) and Jackson 3's default for this feature; name the sources.
7. Update `backend/CLAUDE.md` briefly (security and error rules, with references to ADR-005/006). Do not repeat the ADRs.

If an ADR does not decide something you need (for example Problem Details `type` URIs, `title`/`detail` texts, the shape of `errors`, log levels, HTTP status for a case not listed), put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
Tokens are signed in the test with a test RSA key pair; the decoder under test uses the production validator chain (not a copy) with the test public key. Explain in the plan how the production `JwtDecoder` configuration (URL, RS256, issuer/audience from the property) is checked without the network.
- Token checks, one test per rule, each asserting 401 and the fixed Problem Details body (and that it is the same body for every reason): no token; malformed; wrong signature (other key); `alg` other than RS256 (an HS256 token, and `alg: none`); expired; `nbf` in the future; `iat` in the future; `auth_time` missing and in the future; wrong `iss`; wrong `aud`; `sub` missing, blank, 129 characters. A valid token → 200. Each negative test must also prove that it failed for its own reason (for example: the same token with only that claim fixed passes), so no test passes because of another check.
- Provisioning through `GET /api/me`: first call creates the row; second call creates nothing; changed `name` and `email` update the row; display name fallbacks (no `name` → part of email before `@`; no name and no email → `User`; blank name); strip; NUL removed; cut to 100 code points with a surrogate pair at the boundary not split; email longer than 320 → null; two concurrent first requests → both 200, one row.
- Problem Details: with a test-only controller in test sources: validation 400 with `errors` and no rejected value; unreadable JSON 400; a float for an `int` field 400 (`accept-float-as-int`); wrong media type 415; wrong method 405; unknown path 404 (authenticated); an exception thrown by the controller → 500 with the fixed `detail` and no exception message in the body. All with `Content-Type: application/problem+json`.
- Mutations, only for the token checks (ADR-016): in a scratch run remove, one at a time, our `sub` validator, our `iat`/`auth_time` validator, the audience validator, the issuer validator; show that the matching test fails because of its effect (the request gets 200 instead of 401). Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, property name and fact checked in documentation or source, with the URL.
- The validator chain, check by check, with the ADR-006 line behind it.
- The answer to Scope item 3 (unknown `kid`).
- The list of tests.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1b-report.md`: files created and changed, versions and facts with sources, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1b, authentication.
