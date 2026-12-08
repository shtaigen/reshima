# Backend rules

Java 21, Spring Boot 4.2, PostgreSQL 18, Flyway (ADR-002). Root `CLAUDE.md` rules apply too.

## Structure
- Package by feature under `io.github.shtaigen.reshima`: `user/`, `group/`, `list/`, `common/` (ADR-004).
- `WeekList` is the aggregate root for items; DTOs are records mapped by hand; entities never leave the service layer (ADR-004).
- Errors: one `@RestControllerAdvice` with RFC 9457 Problem Details, from step 1b on (ADR-005, NFR-03).

## Security and errors (ADR-005, ADR-006)
- Tokens: only through `FirebaseJwtDecoders` (our own `JwtDecoder` and Nimbus JWK source). Never add Spring's `issuer-uri`/`jwk-set-uri` properties or a second decoder.
- Token validators never throw: read claims raw, never with `getClaimAs*`. A validator that throws escapes the decoder and ends as a 500.
- An endpoint that needs the caller takes a `CurrentUser` parameter (marked `@Parameter(hidden = true)` for springdoc). Do not provision users in a filter.
- Error bodies come from `Problems`/`ProblemTexts` only. A new status needs its `detail` text decided in an ADR first. `detail`, `errors` and logs never contain an exception message, an input value or a token.
- Tests never use the network: API tests extend `support.ApiTest` (fake JWK Set retriever); tokens come from `support.TestJwt`.

## Database (ADR-003)
- Flyway owns the schema: `src/main/resources/db/migration`. Never edit an applied migration; add `V<n>__<description>.sql`.
- `ddl-auto: validate`, `open-in-view: false`. Enum-like columns are `varchar` + `CHECK`, mapped with `@Enumerated(EnumType.STRING)`.
- Constraints have explicit names (`uq_`, `ck_`, `ix_`). The database holds what it can; the service validates the rest (NFR-04).
- Every schema rule has a test in `SchemaConstraintsTest` that names its ID.

## Build and run
- Build and tests: `./mvnw -B verify` (Windows: `.\mvnw.cmd -B verify`). Tests need Docker running (Testcontainers, `postgres:18.7`).
- Local database: copy `.env.example` to `.env` at the repository root, then `docker compose up -d`.
- Run the app with `DB_PASSWORD` set (no default in `application.yml`).
