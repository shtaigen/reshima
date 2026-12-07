# Step 1a plan: backend skeleton, Flyway V1, CI

Prompt: `prompts/1a-backend-skeleton.md` (last line: "End of prompt: step 1a, backend skeleton.")
Decisions from the first plan review: commit 96ecb0f (ADR-002 Maven 3.10.2, ADR-003 "Column choices", BR-16).

## Context
First code in the repository. Goal: a backend that builds, starts against PostgreSQL in Docker, applies Flyway V1 with all six tables of requirements §5 following ADR-003, and is verified in CI. No endpoints, entities or security (steps 1b–1g).

---

## 1. Versions and facts checked (2026-12-07)

| Fact | Value | Source |
|---|---|---|
| Spring Boot | 4.2.0 is the current stable line | https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html |
| Starters in Boot 4.2 | `spring-boot-starter-webmvc` (`-web` is deprecated in its favour), `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway`, `spring-boot-starter-validation`; test starters `spring-boot-starter-test`, `-flyway-test`, `-data-jpa-test` | https://docs.spring.io/spring-boot/reference/using/build-systems.html |
| Flyway auto-config | needs `spring-boot-starter-flyway`; PostgreSQL also needs `org.flywaydb:flyway-database-postgresql`. `flyway-core` alone does **not** auto-configure in Boot 4 | https://docs.spring.io/spring-boot/how-to/data-initialization.html |
| Managed versions (Boot 4.2.0) | Flyway 12.11.0 (core + database-postgresql), Hibernate 7.4.15.Final, PostgreSQL JDBC 42.7.14, Testcontainers 2.0.5 (`testcontainers-postgresql`, `testcontainers-junit-jupiter`), JUnit Jupiter 6.1.3 | coordinates page above |
| Testcontainers in Boot 4.2 | `spring-boot-testcontainers` test dependency; container as a `@Bean` with `@ServiceConnection` in a `@TestConfiguration`, imported by the test (recommended over `@Container` static fields, because cached contexts outlive the JUnit extension's lifecycle). Class `org.testcontainers.postgresql.PostgreSQLContainer` | https://docs.spring.io/spring-boot/reference/testing/testcontainers.html |
| springdoc | 3.2.1 is current; compatibility matrix: Boot 4.2.x → springdoc 3.2.1 | https://springdoc.org/ (FAQ "compatibility matrix") |
| Maven Wrapper | 3.3.4 is current; default type `only-script` (no `maven-wrapper.jar`): `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | https://maven.apache.org/tools/wrapper/ |
| Maven | 3.10.2 (2026-11-18), current release (ADR-002, corrected) | https://maven.apache.org/docs/history.html, https://maven.apache.org/download.cgi |
| postgres image | tag `18.7` exists. From 18: `PGDATA=/var/lib/postgresql/18/docker`, image `VOLUME` is `/var/lib/postgresql` → mount the named volume at **`/var/lib/postgresql`** (not `/data`). `POSTGRES_PASSWORD` required; `POSTGRES_USER`, `POSTGRES_DB` optional | https://hub.docker.com/_/postgres |
| PostgreSQL keywords | `GROUPS` non-reserved (table `groups` needs no quoting); `USER` reserved (we use `users`); `NAME`, `VERSION`, `ROLE` non-reserved | https://www.postgresql.org/docs/18/sql-keywords-appendix.html |
| PostgreSQL text | NUL (code zero) cannot be stored in any text type (BR-04/BR-16 "no NUL" must be rejected by the service first, otherwise it is a driver error); `varchar(n)` counts characters, not bytes | https://www.postgresql.org/docs/18/datatype-character.html |
| Firebase uid | 1–128 characters → `varchar(128)` | https://firebase.google.com/docs/auth/admin/manage-users |
| GitHub Actions | `actions/checkout@v7` (latest v7.0.1), `actions/setup-java@v6` (latest v6.3.0); README example: `distribution: temurin`, `cache: maven` | https://github.com/actions/checkout/releases, https://github.com/actions/setup-java |
| Claude Code settings | `.claude/settings.json`, `$schema: https://json.schemastore.org/claude-code-settings.json`, `permissions.allow/deny`. `Bash(git commit *)` (trailing ` *` also matches the bare command); deny rules apply to any subcommand of a compound command; `PowerShell(...)` rules have the same shape; `Read(.env)` bare name matches at any depth; `!` negation carves out of earlier `path` rules in the same list | https://code.claude.com/docs/en/settings, https://code.claude.com/docs/en/permissions |

Local machine: Temurin 21.0.12.1; no `mvn` on PATH; `core.autocrlf=true`; Docker Desktop was not running at plan time.

---

## 2. Files to create

| File | Purpose |
|---|---|
| `backend/pom.xml` | Parent `spring-boot-starter-parent:4.2.0`; `io.github.shtaigen:reshima-backend`; `java.version=21`. Main: `spring-boot-starter-webmvc`, `-data-jpa`, `-flyway`, `-validation`, `org.flywaydb:flyway-database-postgresql` (no version), `org.postgresql:postgresql` (runtime), `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1`. Test: `spring-boot-starter-test`, `spring-boot-starter-flyway-test`, `spring-boot-starter-data-jpa-test`, `spring-boot-testcontainers`, `org.testcontainers:testcontainers-postgresql`, `org.testcontainers:testcontainers-junit-jupiter`. Nothing else. |
| `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties` | Maven Wrapper 3.3.4 (`only-script`) for Maven 3.10.2. Generated, not hand-written: download `apache-maven-3.10.2-bin.zip` from Apache into the scratchpad, verify SHA-512 against Apache's `.sha512`, run `mvn org.apache.maven.plugins:maven-wrapper-plugin:3.3.4:wrapper -Dmaven=3.10.2` in `backend/`. The temporary Maven is not kept. |
| `backend/src/main/java/io/github/shtaigen/reshima/ReshimaApplication.java` | `@SpringBootApplication` main class. |
| `backend/src/main/resources/application.yml` | `spring.application.name: reshima-backend`; datasource `url: ${DB_URL:jdbc:postgresql://localhost:5432/reshima}`, `username: ${DB_USERNAME:reshima}`, `password: ${DB_PASSWORD}` (**no default**, ADR-003); `spring.jpa.hibernate.ddl-auto: validate`; `spring.jpa.open-in-view: false`. |
| `backend/src/main/resources/db/migration/V1__initial_schema.sql` | Schema, §3. |
| `backend/src/test/java/io/github/shtaigen/reshima/TestcontainersConfiguration.java` | `@TestConfiguration(proxyBeanMethods = false)`, `@Bean @ServiceConnection PostgreSQLContainer` on `postgres:18.7`. |
| `backend/src/test/java/io/github/shtaigen/reshima/ApplicationContextTest.java`, `.../SchemaConstraintsTest.java` | §4. Named `*Test`, run by Surefire in `verify`. |
| `docker-compose.yml` (root) | Service `postgres`: `image: postgres:18.7`; `POSTGRES_USER/PASSWORD/DB` from `.env` (`${POSTGRES_PASSWORD:?}` so a missing value fails fast); `ports: "127.0.0.1:5432:5432"`; named volume `reshima-pgdata:/var/lib/postgresql`; healthcheck `pg_isready`. |
| `.env.example` (root) | `POSTGRES_USER=reshima`, `POSTGRES_PASSWORD=change-me`, `POSTGRES_DB=reshima`; comment that the backend reads `DB_PASSWORD` (and optional `DB_URL`, `DB_USERNAME`). Already un-ignored by `!.env.example`. |
| `.gitattributes` (root) | `* text=auto`; `mvnw text eol=lf`; `*.sh text eol=lf`; `*.cmd text eol=crlf`; `*.bat text eol=crlf`. |
| `backend/CLAUDE.md` | Short: package by feature (ADR-004); errors per ADR-005 from step 1b; Flyway (ADR-003: never edit an applied migration, add `V<n>__`; DB holds what it can, service validates the rest); build `./mvnw -B verify` (Windows `.\mvnw.cmd -B verify`); Docker needed for tests; local DB `docker compose up -d` with `.env`. |
| `.claude/settings.json` (root) | `deny`: `Bash(git commit *)`, `Bash(git push *)`, `PowerShell(git commit *)`, `PowerShell(git push *)`, `Read(.env)`, `Read(.env.*)`, `Read(!.env.example)`. `allow`: `Bash(./mvnw *)`, `PowerShell(./mvnw *)`, `PowerShell(.\mvnw.cmd *)`, and for Bash and PowerShell: `git status *`, `git diff *`, `git log *`, `git show *`, `git check-ignore *`. The report notes the limit: Read deny covers Claude's file tools, not `cat`/`Get-Content` in a shell. |
| `.github/workflows/backend.yml` | `on: push / pull_request` with `paths: [backend/**, docker-compose.yml, .github/workflows/backend.yml]`; `permissions: contents: read`; `runs-on: ubuntu-latest` (Docker for Testcontainers); `actions/checkout@v7`; `actions/setup-java@v6` (`distribution: temurin`, `java-version: 21`, `cache: maven`); `working-directory: backend`, `./mvnw -B verify`. |
| `prompts/1a-report.md` | Written after the build. |

`.gitignore` needs no change; I will run `git check-ignore -v -n --no-index` on `.env`, `.env.example`, `backend/target/x`, `backend/mvnw`, `backend/.mvn/wrapper/maven-wrapper.properties`, `.claude/settings.json`, `.claude/settings.local.json`.

---

## 3. V1 schema, table by table

Conventions (ADR-003): PK `id bigint generated by default as identity primary key`; timestamps `timestamptz`; enum-like `varchar` + `CHECK`; `version`/`revision` `bigint not null default 0`; every FK column indexed; no DB defaults for BR-05/BR-10. Constraints get explicit names (e.g. `uq_week_lists_one_active_per_group`) so tests and later error mapping can refer to them.

### users
| Column | Type | Null | Source |
|---|---|---|---|
| id | bigint identity PK | not null | ADR-003 Keys |
| firebase_uid | varchar(128), unique | not null | §5, FR-01, ADR-003 Column choices |
| email | varchar(320) | **null** | ADR-003 Column choices (token claim optional) |
| display_name | varchar(100) | not null | ADR-003 Column choices |
| created_at | timestamptz | not null | §5 |

### groups
| Column | Type | Null | Source |
|---|---|---|---|
| id | PK | not null | ADR-003 |
| name | varchar(50), CHECK `char_length(name) >= 1` | not null | BR-16 (strip/blank rule in service) |
| close_day_of_week | varchar(9), CHECK in MONDAY…SUNDAY (`java.time.DayOfWeek`) | not null | BR-10, ADR-003 Column choices |
| close_local_time | time | not null | BR-10, ADR-003 |
| time_zone | varchar(64) | not null | BR-10, ADR-003 (validity via `ZoneId.of`) |
| created_at | timestamptz | not null | §5 |
| version | bigint default 0 | not null | §5, ADR-003 |

### memberships
| Column | Type | Null | Source |
|---|---|---|---|
| id | PK | not null | ADR-003 |
| group_id | FK → groups ON DELETE CASCADE | not null | ADR-003 FKs |
| user_id | FK → users ON DELETE CASCADE | not null | ADR-003 FKs |
| role | varchar(6), CHECK in ('ADMIN','MEMBER') | not null | §1, §5 |
| joined_at | timestamptz | not null | §5 (FR-03 "longest-standing") |
Constraints/indexes: `unique (group_id, user_id)` (§5; also the group_id FK index); index `(user_id)`.

### invites
| Column | Type | Null | Source |
|---|---|---|---|
| id | PK | not null | ADR-003 |
| group_id | FK → groups CASCADE, index | not null | ADR-003 |
| code | varchar(16), unique, CHECK `char_length(code) >= 8` | not null | BR-15, ADR-003 Column choices |
| created_by | FK → users ON DELETE SET NULL, index | **null** (SET NULL) | ADR-003 FKs |
| created_at | timestamptz | not null | §5 |
| expires_at | timestamptz | not null | BR-15 |
| revoked_at | timestamptz | null (not revoked) | FR-06 |

### week_lists
| Column | Type | Null | Source |
|---|---|---|---|
| id | PK | not null | ADR-003 |
| group_id | FK → groups CASCADE | not null | ADR-003 |
| status | varchar(8), CHECK in ('ACTIVE','ARCHIVED') | not null | §2, §5 |
| started_at | timestamptz | not null | §5, LS-01 |
| closes_at | timestamptz | not null | BR-10, ADR-011 |
| closed_at | timestamptz | null exactly while ACTIVE | LS-02, ADR-003 Column choices |
| revision | bigint default 0 | not null | ADR-010, ADR-003 |
Checks: `(status = 'ARCHIVED') = (closed_at is not null)`; `closes_at > started_at` (ADR-003 Column choices).
Indexes: `unique (group_id) where status = 'ACTIVE'` (ADR-011); `(group_id, closes_at desc)` (FK + NFR-05 history order, ADR-003); `(closes_at) where status = 'ACTIVE'` for the close job query "ACTIVE and `closes_at <= now`" (ADR-011).

### items
| Column | Type | Null | Source |
|---|---|---|---|
| id | PK | not null | ADR-003 |
| list_id | FK → week_lists CASCADE | not null | ADR-003 |
| name | varchar(100), CHECK `char_length(name) >= 1` | not null | BR-04 |
| name_normalized | text | not null | BR-13, ADR-009, ADR-003 Column choices |
| quantity | numeric(6,2), CHECK `quantity > 0 and quantity <= 9999` | not null | BR-05, §5 |
| unit | varchar(4), CHECK in (PCS, PACK, KG, G, L, ML) | not null | BR-05 |
| category | varchar(10), CHECK in (PRODUCE, DAIRY_EGGS, MEAT_FISH, BAKERY, DRY_GOODS, FROZEN, DRINKS, HOUSEHOLD, HYGIENE, OTHER) | not null | §5 |
| note | varchar(200) | null | BR-04 |
| status | varchar(6), CHECK in ('NEEDED','BOUGHT') | not null | §2, IT-01..03 |
| added_by | FK → users SET NULL, index | null | ADR-003, BR-08 |
| added_by_name | varchar(100) | not null | BR-08, ADR-003 Column choices |
| created_at | timestamptz | not null | §5 |
| bought_by | FK → users SET NULL, index | null (also null after user deleted) | ADR-003 |
| bought_by_name | varchar(100) | null exactly when NEEDED | BR-08, ADR-003 Column choices |
| bought_at | timestamptz | null exactly when NEEDED | ADR-003 |
| updated_at | timestamptz | not null (= created_at on insert) | ADR-003 Column choices |
| version | bigint default 0 | not null | ADR-008, BR-14 |
Checks: `(status = 'BOUGHT') = (bought_at is not null)`; `(status = 'BOUGHT') = (bought_by_name is not null)`. Indexes: `(list_id, name_normalized) where status = 'NEEDED'` (non-unique, ADR-009); `(list_id)` (FK; the partial index misses BOUGHT rows, ADR-003).

Varchar lengths for enum columns are the longest allowed value; the CHECK is the real rule. BR-04/BR-16 "not blank after `strip()`" cannot be expressed exactly in SQL; the DB keeps `char_length >= 1`, the service does the rest (ADR-003, NFR-04). DB length checks count characters, so they are never stricter than Java `String.length()`.

---

## 4. Tests (ADR-016)

All use `TestcontainersConfiguration` (`postgres:18.7`) through `@SpringBootTest` + `@Import`, one shared context. Schema tests use plain SQL through `JdbcTemplate`; rejection is asserted as `DataIntegrityViolationException` whose message names the expected constraint (so a test cannot pass for the wrong reason). Tests clean up after themselves (`@Transactional` rollback).

1. `ApplicationContextTest.contextStarts_flywayAppliesV1_ddlValidatePasses`: context loads; `flyway_schema_history` has V1 with `success = true`; the six tables exist. (No entities yet, so `validate` has nothing to compare; the real check comes with entities. Stated in the report.)
2. `SchemaConstraintsTest`:
   - `adr011_secondActiveListForGroup_rejected`, `adr011_severalArchivedListsForGroup_allowed`
   - `membership_sameUserTwiceInGroup_rejected`
   - `br05_quantityZero_rejected`, `br05_quantityNegative_rejected`, `br05_quantityAbove9999_rejected`, `br05_quantity1_234_storedAs1_23_twoDecimalsIsServiceRule`
   - `unknownUnit_rejected`, `unknownCategory_rejected`, `unknownRole_rejected`, `unknownListStatus_rejected`, `unknownItemStatus_rejected`, `unknownDayOfWeek_rejected`
   - `adr003_boughtWithoutBoughtAt_rejected`, `adr003_neededWithBoughtAt_rejected`, `adr003_boughtWithoutBoughtByName_rejected`, `adr003_neededWithBoughtByName_rejected`
   - `adr003_archivedWithoutClosedAt_rejected`, `adr003_activeWithClosedAt_rejected`, `adr003_closesAtNotAfterStartedAt_rejected`
   - `br15_inviteCodeShorterThan8_rejected`, `br15_duplicateInviteCode_rejected`
   - `br08_deleteUser_itemKeepsAddedByName_addedByNull`
   - `fr03_deleteGroup_removesMembershipsInvitesListsItems`
3. **Mutation check** (the one real trap, ADR-016/ADR-011): copy V1 to `<scratchpad>\mutation\db\migration\`, delete the `uq_week_lists_one_active_per_group` statement, run `.\mvnw.cmd -B test "-Dtest=SchemaConstraintsTest#adr011_secondActiveListForGroup_rejected" "-Dspring.flyway.locations=filesystem:<scratchpad>/mutation/db/migration"`; expect that test to fail on its assertion. Repo untouched, confirmed with `git status`. Result in the report.

---

## 5. Execution order after approval
1. Create files (§2). 2. Generate the wrapper (Maven 3.10.2). 3. `git check-ignore` checks. 4. `.\mvnw.cmd -B verify` in `backend/`, fix failures. 5. `docker compose config`; smoke run: local `.env` from `.env.example` (not committed), `docker compose up -d`, start the app with `DB_PASSWORD` set, confirm Flyway applies V1 and the app starts, then stop it. 6. Mutation check. 7. `prompts/1a-report.md`. No commit or push.

## 6. Open questions
None. All earlier questions are decided in ADR-002, ADR-003 "Column choices" and BR-16 (commit 96ecb0f).
