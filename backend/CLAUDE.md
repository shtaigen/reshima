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
- JSON types are strict (ADR-005): a number or boolean where a body has a string or an enum is 400, and enums accept only their constant names (no index, not even `"0"`). A string, empty string or boolean where a body has a number is 400 too ("Strings for numbers"). Set once in `common/json/StrictJsonTypesConfig`; never turn coercion back on for one field.
- Error bodies come from `Problems`/`ProblemTexts` only. A new status needs its `detail` text decided in an ADR first. `detail`, `errors` and logs never contain an exception message, an input value or a token.
- Tests never use the network: API tests extend `support.ApiTest` (fake JWK Set retriever); tokens come from `support.TestJwt`.

## Groups and access (ADR-007, ADR-005)
- Membership in the SQL itself: every query that reads group data joins or `exists` the caller's membership; a non-member gets the same 404 as a missing id (BR-01). Never load first and filter after.
- Membership changes follow the seven steps of ADR-007 in one transaction, in that order: lock, re-read the caller's role, role check (403), target (404), same role, last ADMIN (409), apply. Decisions use the step 2 role, never the role from the locking statement.
- The group lock is a native query with a literal `for update of g`. Never `@Lock(PESSIMISTIC_WRITE)`: Hibernate emits `for no key update` on PostgreSQL, which does not block a foreign key's `FOR KEY SHARE`.
- A 409 needs a `ConflictCode` and its text in `ProblemTexts` decided in an ADR (ADR-005). Services throw `ApiException` subclasses (`common/error`); they carry no message.
- Time comes from the `Clock` bean; API tests set `ApiTest.CLOCK`.
- OpenAPI (NFR-08): every operation lists its 4xx with `@ApiResponse` and `ProblemResponses` constants, and has `@ResponseStatus` for its success code (springdoc drops the default 200 once responses are declared). `GroupApiDocsTest` checks them.

## Invites (ADR-007, ADR-005)
- Create and revoke use `GroupLock` (steps 1 and 2 of membership changes). Join locks the group through the invite (literal `for update of g`) and then reads the invite again in a new statement (step 2), because the locking statement returns the invite as of its own start.
- An invite code is a secret like a token: never logged, never in `detail`, never in an exception message.
- Codes come only from `InviteCodeGenerator` (`SecureRandom`); API tests replace it with `ApiTest.CODES` to force codes.

## Lists and items (ADR-004, ADR-007, ADR-009)
- `WeekList` is the aggregate root: item rules (BR-06, BR-12) live in its methods and are plain unit tests. A change first loads the list with the list lock; the items load lazily after it.
- The list lock is a native literal `for update of l` joined with the caller's membership (`WeekListRepository.lockForCaller`). No re-read: the locked row comes back as its latest version (ADR-007).
- Name normalization only in `ItemName.normalize` (BR-13). Field validation in `ItemInput`, before any query; defaults in `ListService`.
- Every item change (add, delta, status, and later edit and delete) is a `WeekList` method called after `lockForCaller`; never an item loaded by id or an `update ... set quantity = quantity + ?` (ADR-004, ADR-007, ADR-008).
- `items.version` is raised only by the FR-14 edit, compared in `WeekList`; never `@Version` (ADR-008).
- BR-07 (author or ADMIN) lives in `WeekList.editItem`/`deleteItem`; the service passes the caller's id and whether the role is ADMIN. That role comes from `WeekListRepository.findCallerRole`, a new statement after `lockForCaller`; never from the locking statement or a read before it (ADR-007 edit and delete).
- No group lock for item changes: a role change takes only the group lock, an item change only the list lock (ADR-007).
- An item is deleted by `WeekList.deleteItem` (orphan removal on `items`), never by `deleteById` or SQL.
- Active list ETag (ADR-010): built only by `ListETag`, `If-None-Match` parsed only by `IfNoneMatch`. Never Spring's `ETag.parse` (lenient) or `HttpHeaders.getIfNoneMatch()` (throws, a 500 that logs the value).
- The view returns no `ResponseEntity` and has no `@ResponseStatus`: Spring MVC re-checks `If-None-Match` for a 200 `ResponseEntity` with its own parser, and `@ResponseStatus` would overwrite the 304. The controller sets `ETag` and `Cache-Control: no-store` itself (ADR-010).
- A 304 is decided from the list row of `findActiveForCaller` alone and never touches `items` (the SQL log test in `ListETagTest` pins it).
- `list/` checks membership in its own native SQL and imports nothing from `group/`. A 409 payload (`duplicate`) is a DTO passed in `ConflictException` members, never an entity.

## History (ADR-007 "History API")
- `GET .../lists/archived` (weeks with `notBoughtCount`) and `GET .../lists/{listId}` (one week) return ARCHIVED lists only; the ACTIVE list's id is 404 there, and its only read path is `/lists/active`.
- Membership in the SQL: the weeks run `findCallerRole` first (an empty list is valid for a member), then the weeks statement joined with membership; one week is `findArchivedForCaller` (joined, `status = 'ARCHIVED'`). `notBoughtCount` is a subquery; never load items for it.
- The weeks statement is mapped by the typed `@SqlResultSetMapping` `ArchivedListRow` on `WeekList`; Spring Data's untyped native DTO path does no type conversion.
- No ETag, no `Cache-Control` from the controller (Spring Security's defaults stay), no filter parameter (the client filters), no paging.

## Copy (ADR-007 "Copy API")
- `POST .../lists/{listId}/copy`: `lockForCaller` on the ACTIVE target, then `findArchivedForCaller` on the source in a new statement without a lock, then `WeekList.copyItems`. Never `addItem` in a loop.
- One `revision + 1` per copy, however many items it creates or raises (ADR-008). A copied item raises the first NEEDED item with the same normalized name and unit, or is added separately.
- `copyItems` loops over a snapshot of the selected source items, never over `source.items`. New items have no id before the flush; `FIRST_ADDED` sorts them last (`nullsLast`).

## Group settings (ADR-007 "Group settings")
- `PUT /api/groups/{groupId}`: field checks first, then `GroupLock` (steps 1 and 2), not ADMIN → 403, then `findById`. The same values mean no write (no setter call, `xmin` unchanged). No `@Version`; `groups.version` stays 0.
- The schedule applies to the next list only: never touch the ACTIVE list. The close reads the schedule under the same group lock (ADR-011).
- Zones only from `ScheduleInput.AVAILABLE_ZONES` (never `ZoneId.of` for input). The time is parsed and formatted only by `ScheduleInput` (`HH:mm`); every group response is built by `GroupRow.toResponse()`.

## Weekly close (ADR-011 "Close job")
- `WeeklyCloseJob.run()` (`@Scheduled`, fixed delay one minute) reads the due groups without a lock; each group is closed by `WeekListCloser.close` in its own transaction (a separate bean: no self-invocation). A failing group is logged at ERROR and does not stop the run.
- Lock order group → list: `GroupScheduleRepository.lockById` (literal `for update`, also reads the schedule), then `WeekListRepository.lockDue` (literal `for update of l`). Never the reverse, never `@Lock`. `list/` maps the schedule columns itself (`GroupSchedule`) and imports nothing from `group/`.
- Flush after `archive` and before the insert of the new list: an `IDENTITY` insert runs at `persist` and would break `uq_week_lists_one_active_per_group`.
- Scheduling is `reshima.scheduling.enabled` (`common/scheduling/SchedulingConfig`), off in tests via `src/test/resources/config/application.yml`. Tests set `ApiTest.CLOCK` and call `run()` (`ListApiTest.runCloseAt`); a run also closes other test classes' due lists, so assert only on your own groups. `ApiTest.CLOSE_PROBE` pauses a close after step 2 for lock tests.

## Database (ADR-003)
- Flyway owns the schema: `src/main/resources/db/migration`. Never edit an applied migration; add `V<n>__<description>.sql`.
- `ddl-auto: validate`, `open-in-view: false`. Enum-like columns are `varchar` + `CHECK`, mapped with `@Enumerated(EnumType.STRING)`.
- Constraints have explicit names (`uq_`, `ck_`, `ix_`). The database holds what it can; the service validates the rest (NFR-04).
- Every schema rule has a test in `SchemaConstraintsTest` that names its ID.

## Build and run
- Build and tests: `./mvnw -B verify` (Windows: `.\mvnw.cmd -B verify`). Tests need Docker running (Testcontainers, `postgres:18.7`).
- Mockito runs as a Java agent from `pom.xml` (Surefire `argLine`, quoted path); keep `@{argLine}` and the empty `argLine` property.
- Local database: copy `.env.example` to `.env` at the repository root, then `docker compose up -d`.
- Run the app with `DB_PASSWORD` set (no default in `application.yml`).
