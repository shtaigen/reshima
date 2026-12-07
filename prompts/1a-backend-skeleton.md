# Step 1a: backend skeleton, Flyway V1, CI

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root): how we work, what never to do.
- `docs/decisions.md`: ADR-001 (monorepo), ADR-002 (stack and exact versions), ADR-003 (schema, keys, foreign keys, constraints), ADR-011 (one ACTIVE list per group), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: section 5 (data model), BR-04, BR-05, BR-08, BR-10, BR-13, BR-15, section 2 (lifecycles).
- `.gitignore`.

## Goal
A backend that builds, starts against PostgreSQL in Docker, applies Flyway V1 with every table from requirements section 5, and is checked in CI. No REST endpoints, no entities, no security yet: those are steps 1b to 1g.

## Scope
1. `backend/`: Spring Boot 4.2.0, Java 21, Maven Wrapper 3.3.4 with Maven 3.10.0 (ADR-002). groupId `io.github.shtaigen`, artifactId `reshima-backend`, base package `io.github.shtaigen.reshima`. Dependencies only for this step and what ADR-002 names: web MVC, data JPA, Flyway (core + PostgreSQL module, versions managed by Boot, no override), PostgreSQL driver, validation, springdoc-openapi-starter-webmvc-ui 3.2.1, test dependencies with Testcontainers. Spring Boot 4 split auto-configuration into modules and starters: check in the Spring Boot 4.2 documentation which starters are needed so that Flyway and JPA are actually auto-configured, and name the source.
2. `backend/src/main/resources/application.yml`: datasource from environment variables with local defaults that match `docker-compose.yml`; `spring.jpa.hibernate.ddl-auto: validate`; `spring.jpa.open-in-view: false` (ADR-003). No secrets in the file.
3. `backend/src/main/resources/db/migration/V1__initial_schema.sql`: all six tables from requirements section 5, following ADR-003 exactly: keys, foreign keys with their `ON DELETE` rules and indexes, `timestamptz`, `varchar` + `CHECK` for enum-like columns (roles, list status, item status, units from BR-05, categories from section 5), `version` / `revision` columns as `bigint not null default 0`, the partial unique index for one ACTIVE list per group, unique (group_id, user_id) on memberships, unique invite code, an index on `items (list_id, name_normalized)` for NEEDED items (not unique: ADD_SEPARATE is allowed, ADR-009), an index that serves the weekly close query (ADR-011). For every column state nullability in the plan and the requirement that decides it. If section 5 or an ADR does not decide something (for example a column type, a length, nullability of `email` or `display_name`), list it under "Open questions" and stop; do not invent it.
4. `docker-compose.yml` at the repository root (ADR-001): image `postgres:18.7` (ADR-002), a named volume, port bound to `127.0.0.1` only, credentials from `.env` with a committed `.env.example`. The PostgreSQL 18 image changed where data is stored and where the volume should be mounted: check the official image documentation on Docker Hub and name the source.
5. `.gitattributes` at the root: `mvnw` and other shell scripts keep LF, `*.cmd` keep CRLF (the developer works on Windows with `core.autocrlf`; CI runs on Linux).
6. `backend/CLAUDE.md`: backend rules only (package by feature per ADR-004, error handling per ADR-005 from step 1b, Flyway rules per ADR-003, how to run the build and tests, Docker needed for tests). Short; refer to the ADRs instead of repeating them.
7. `.claude/settings.json` at the root: permissions that enforce the root `CLAUDE.md`: deny `git commit`, `git push` and reading `.env` files; allow the Maven Wrapper and read-only git commands. Check the current settings format in the official Claude Code documentation and name the source.
8. `.github/workflows/backend.yml`: runs on push and pull request when `backend/**`, `docker-compose.yml` or the workflow file change; Temurin 21; Maven cache; `./mvnw -B verify` in `backend/`. Take the current major versions of the actions (checkout, setup-java) from their official repositories and name them.

## Tests (ADR-016)
- Integration test with Testcontainers (`postgres:18.7`, the same image as compose): the context starts, Flyway applies V1, `ddl-auto: validate` passes. Use the Spring Boot 4.2 way of connecting Testcontainers; name the documentation page.
- Schema tests with plain SQL through `JdbcTemplate`, each named after the rule it guards:
  - a second ACTIVE list for the same group is rejected; several ARCHIVED lists are allowed (ADR-011);
  - a second membership of the same user in the same group is rejected;
  - quantity 0, negative and above 9999 are rejected (BR-05); show in a test that 1.234 is stored as 1.23, so the plan documents that two decimals are a service rule;
  - an unknown unit, category, role or status is rejected;
  - BOUGHT without `bought_at` and NEEDED with `bought_at` are rejected;
  - deleting a user keeps the item with `added_by` null and `added_by_name` unchanged (BR-08);
  - deleting a group removes its memberships, invites, lists and items.
- Mutation check, only for the real trap (ADR-016): remove the partial unique index from a copy of V1 in a scratch run, show that the "second ACTIVE list" test fails, restore it. Report the result; do not leave the mutation in the files.

## The plan must contain
- Every file to create, with its purpose.
- Each version and each fact checked in documentation, with the URL.
- The V1 table by table, column by column, with nullability and the requirement or ADR behind it.
- The list of tests.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Create the files, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1a-report.md`: files created, versions with sources, test results, the mutation check result, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1a, backend skeleton.
