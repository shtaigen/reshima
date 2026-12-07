# Architecture decisions

Short ADR-style records: context, decision, reasons, alternatives, consequences.
Status: **Proposed** (draft, waiting for review), **Planned** (agreed, not implemented yet),
**Accepted** (in the code). Versions of libraries and tools are taken from official sources
at the step that introduces them, never from memory.

Many decisions repeat proven decisions of the previous project (Support Management System).
They are restated here, because this file is the only source of truth for this project.

## ADR-001: Monorepo
Status: Planned

- Decision: one repository with `backend/`, `android/`, `docs/`, `docker-compose.yml`, a root `CLAUDE.md` and one `CLAUDE.md` per module.
- Why: one developer; a feature goes through API and app together; one link for reviewers; one place for AI rules and CI. GitHub Actions path filters keep the backend and Android jobs independent.
- Alternatives: two repositories (cross-cutting changes need two PRs).

## ADR-002: Backend stack
Status: Planned

- Decision: Java 21 LTS, the current Spring Boot line (4.x), PostgreSQL in Docker, Maven wrapper, springdoc for OpenAPI. Exact versions are checked at step 1a.
- Versions (checked 2026-12-07, step 1a): Spring Boot 4.2.0 (Java 17–27; 4.0 OSS support ends 2026-12-31), Java 21 (Temurin), Flyway as managed by Boot (12.11.0: flyway-core + flyway-database-postgresql, no override), PostgreSQL 18 (`postgres:18.7` image), springdoc-openapi-starter-webmvc-ui 3.2.1, Maven Wrapper 3.3.4 with Maven 3.10.0.
- Why PostgreSQL 18, not 19: 19.0 is two weeks old and newer than the Flyway version Boot manages; revisit after a 19.x minor release and a Boot/Flyway update.
- Why: the stack of the previous project, so effort goes into the new domain and the Android client, not into a new backend stack.

## ADR-003: Schema and persistence
Status: Planned

- Flyway owns the schema; `ddl-auto: validate`; applied migrations are never edited.
- Enum-like columns are `varchar` + `CHECK`, mapped with `@Enumerated(EnumType.STRING)`.
- `spring.jpa.open-in-view: false`; services fetch what a response needs.
- Timestamps `timestamptz`, set in entities and truncated to microseconds.
- Why: the same reasons as in the previous project: a reviewable schema, fail-fast on drift, no hidden queries.

## ADR-004: Backend structure
Status: Planned

- Package by feature: `user/`, `group/` (groups, memberships, invites), `list/` (week lists and items), `common/`.
- `WeekList` is the aggregate root for items: every item change goes through it, so BR-06, BR-07 and BR-12 live in one place and are plain unit tests.
- DTOs are Java records; mapping by hand; entities never leave the service layer.

## ADR-005: Errors
Status: Planned

- One `@RestControllerAdvice` returns RFC 9457 Problem Details for every error; 400 with `errors[{field, message}]` without rejected values; a catch-all 500 with a fixed text; `accept-float-as-int: false`.
- Difference from the previous project: the duplicate 409 (BR-06) carries the existing item in an extension member `duplicate`. Reason: the caller is a member of the group and already sees that item, so nothing leaks, and the client needs it to show the dialog. Other 409s carry no ids.

## ADR-006: Authentication with Firebase Auth (Google Sign-In)
Status: Planned

- Decision: the app signs in with Google through Firebase Authentication. The backend is a Spring Security OAuth2 resource server that accepts Firebase ID tokens: RS256, keys from Google's JWKS, issuer `https://securetoken.google.com/<project-id>`, audience `<project-id>`. The exact JWKS URL and claims are checked in the official Firebase documentation at step 1b. The backend issues no tokens and stores no passwords.
- Firebase project: id `reshima-1`, number `303077156630`, created at step 0e (2026-12-07). Only the Google provider is enabled.
- User provisioning: on the first authenticated request the user row is created from the token (`sub` = Firebase uid, email, name). Later requests update the display name if it changed.
- Why: no passwords, password reset or SMS to build; Firebase refreshes tokens on the device; the account fits Google Play. For the interview: the previous project's ADR said "in production tokens would come from an identity provider via JWKS and only the decoder changes"; here that is done.
- Alternatives: own email + password with own JWT (more code, more risk); phone number with SMS (cost, abuse protection); Google ID token from Credential Manager verified directly without Firebase (possible, but token refresh becomes our problem, and Firebase is needed for push later anyway).

## ADR-007: Authorization by group membership
Status: Planned

- URLs are group-scoped: `/api/groups/{groupId}/...`. Every query that loads a group's data joins the caller's membership, so a non-member gets 404 (BR-01). ADMIN-only operations check the role and return 403 (BR-02). Author-or-ADMIN operations (BR-07) check the author and the role and return 403.
- Why: the same IDOR protection as before (ownership in the query, not filtering after loading), adapted to groups instead of one owner.

## ADR-008: Concurrency on items
Status: Planned

- Editing an item's name, unit, category or note (FR-14) uses optimistic locking: the client sends `version`; a stale version returns 409.
- Quantity changes are always deltas (the "+" and "−" buttons, and raising a duplicate): an atomic update `quantity = quantity + :delta` without a version, rejected with 400 if the result would be 0 or less or above the limit (BR-05, BR-09). Increases commute, so two people adding milk at the same moment both count.
- Marking bought / undo is an idempotent `PUT` of the target status without a version: the request states the result, not a toggle, so a repeated request does not flip it back.
- Every item change raises `week_lists.revision` in the same transaction (ADR-010).
- Why: a version check only where a stale view leads to a wrong decision.

## ADR-009: Duplicate detection
Status: Planned

- Normalized name (BR-13) stored in `items.name_normalized`, computed by one Java function; exact match among NEEDED items of the active list.
- `POST .../items` without a choice returns 409 with `duplicate` when one exists. The client then sends either `POST .../items/{id}/quantity {delta}` or the same `POST` with `onDuplicate: ADD_SEPARATE`.
- Why on the server: two phones can add the same item at the same time; the client's copy of the list may be up to 5 s old.
- Later (L-03): fuzzy and cross-language matching.

## ADR-010: Seeing changes by others
Status: Planned

- MVP: polling every 5 seconds while the list screen is visible, with `ETag` / `If-None-Match`; an unchanged list returns 304 with no body. The ETag is the list's `revision`, raised on every item change (ADR-008).
- Why: simple and reliable on mobile networks; 304 makes it cheap. WebSocket on Android needs connection handling across background, Doze and network changes, which is a lot of work for a list that changes a few times a day.
- Later (L-04): FCM data messages ("list changed") to refresh in the background and show notifications.
- This replaces the WebSocket idea from the first discussion.

## ADR-011: Weekly close
Status: Planned

- `closes_at` is stored on each list when it is created, computed from the group's day, local time and time zone with `java.time` (daylight saving handled). Default Saturday 22:00 `Asia/Jerusalem` (BR-10).
- A `@Scheduled` job every minute closes every ACTIVE list with `closes_at <= now`, one transaction per group: archive the list, create the next empty one. Nothing is carried over (BR-11). The job is idempotent: the partial unique index (one ACTIVE list per group) and the status check make a second run a no-op.
- A changed schedule (FR-11) applies to the next list, not the current one.
- One backend instance in the MVP, so no distributed lock; with several instances, ShedLock or `SELECT ... FOR UPDATE SKIP LOCKED`.
- Consequence: an item added a second before the close lands in the archived week; FR-19 copies it back.

## ADR-012: Android stack
Status: Planned

- Kotlin, Jetpack Compose, Material 3, single activity, Navigation Compose.
- Architecture: MVVM with unidirectional data flow (ViewModel exposes `StateFlow` of a sealed UI state; events go up).
- Network: Retrofit + OkHttp + kotlinx.serialization; an OkHttp interceptor adds the Firebase ID token.
- Cache: Room for the last loaded lists (read offline); writes need a connection in the MVP (L-05 later). Moved to the Google Play phase by ADR-018.
- Dependency injection: Hilt.
- Tests: JUnit, coroutines test, Turbine for flows, Compose UI tests. Manual checks on real devices; no emulator (NFR-10).
- Versions (Kotlin, AGP, Compose BOM, minSdk, targetSdk) are taken from official sources and Google Play's current target API requirement at the step that creates the project.

## ADR-013: Languages and RTL
Status: Planned

- String resources in `values` (English), Hebrew (the exact resource qualifier checked when the project is created) and `values-ru`. In-app language choice with the per-app language API.
- Layout uses start/end, never left/right; RTL is checked on a device for every screen.
- Item names are stored and shown as typed; mixed-direction text is isolated so "2 חלב" and "milk" render correctly in any UI language.

## ADR-014: Account deletion
Status: Planned (Google Play phase, ADR-018)

- In-app "Delete account" and a public web page (served by the backend) that signs the user in with Google and deletes the account. Required by Google Play for apps with account creation.
- Deletion removes the user, memberships, invites created by the user and personal data; items keep the stored author name (BR-08). If the user is the last ADMIN of a group, the longest-standing remaining member becomes ADMIN; a group with no members left is deleted with its lists (FR-03). The Firebase user is deleted too.
- For the home version the data of a family member who leaves can be removed by hand in the database.

## ADR-015: Hosting
Status: Open. A paid plan is acceptable. Provider and region are chosen before step 3a, after checking current offers in official sources: managed PostgreSQL with backups, HTTPS, a region close to Israel, a monthly cost known in advance. Needed already for the home version: Android blocks plain HTTP by default.

## ADR-016: Process for this project
Status: Planned

- Context: the goal is a working, published app as fast as possible, with a process that can be shown in interviews.
- Kept from the previous project: requirements with IDs, ADR before code, plan mode, review of every plan and diff, commits only by the developer, tests in CI, manual checks.
- Made lighter:
  - mutation checks only for lines that guard a real trap (security, concurrency, duplicates, the weekly close, time zones), not for every line;
  - one ADR section per step, results recorded in a few lines;
  - steps can be larger when the risk is low (screens without new rules).
- Kotlin code is written with the agent; every rule it relies on is explained in the plan review, so the code can be defended in an interview.

## ADR-017: Release on Google Play
Status: Planned (after the home version, ADR-018)

- Target: a production release (OQ-10), done only after the home version has been used and the decision to publish is taken.
- A new personal developer account needs a closed test with at least 12 testers opted in for 14 continuous days before production access can be requested (checked in Play Console Help, 2026-11-16).
- Plan: create the developer account early; recruit 12+ testers (family and friends with Google accounts) in advance; start the closed test as soon as the Android MVP works end to end; fix issues during the 14 days; then apply for production.
- Also required before release: privacy policy (NFR-09), Data safety form with the account deletion link (FR-03), current target API level, signed App Bundle.

## ADR-018: Home version first, Google Play later
Status: Planned (2026-11-21)

- Context: the app is first needed by one family. Publication on Google Play is likely but not decided. Store requirements (account deletion, policies, closed test) are a large part of the work and give nothing to the family.
- Decision: release in two stages.
  - Stage 1, home version (roadmap Phase 3): backend and app with all core list features, one hosted backend with HTTPS and backups, a signed release APK installed on family phones through Firebase App Distribution or USB.
  - Stage 2, Google Play (roadmap Phase 4): account deletion (ADR-014), abuse limits, Room offline cache, crash reporting, privacy policy, Data safety, store listing, App Bundle, closed test (ADR-017).
- Built from the start, because changing them later is expensive:
  - the final application id (OQ-01): it cannot change after publication, and a new id means a new app for every family member;
  - a release keystore with two backups: the same key is used later as the upload or app signing key in Play App Signing, so installed copies update instead of needing a reinstall (the exact Play App Signing options are checked in official documentation at step 4e);
  - Firebase sign-in and group-scoped authorization (ADR-006, ADR-007), even with one group;
  - Flyway migrations from V1, so the family's real data survives schema changes;
  - string resources in three languages and RTL layout (ADR-013);
  - HTTPS on the backend.
- Why: the family gets a useful app sooner; real use shows what matters before store work begins; nothing in stage 1 has to be rewritten for stage 2.
- Alternatives: go straight to Google Play (longer wait for a working app, store work before real feedback); a home version without sign-in or with a local-only database (much of it rewritten for publication).
- Consequence: step 1h (account deletion) and Room cache move from Phases 1-3 to Phase 4. The Google Play developer account can still be registered early.

## ADR-019: Firebase config file in the repository
Status: Planned (2026-12-07)

- Context: the Android app needs `google-services.json` to build. It holds the Firebase project id and number, the app id, the Android API key and the OAuth client ids (Android and Web). The repository is public.
- Decision: commit the file at `android/app/google-services.json` (the folder is created at step 2a). `.gitignore` ignores the file in every other place, so a stray downloaded copy is never committed by mistake.
- Why: the Firebase documentation (firebase.google.com/docs/projects/api-keys, checked 2026-12-07) says API keys restricted to Firebase services do not need to be secret and may be in checked-in config files: authorization comes from Security Rules, App Check and IAM, not from the key. Our data is not stored in Firebase: the only Firebase service is Authentication with the Google provider, and the backend authorizes every request by group membership (ADR-007). CI and a clean clone build without extra setup.
- Conditions:
  - the API key stays restricted to Firebase APIs (checked in Google Cloud Console, Credentials);
  - no other sign-in provider (for example email and password) is enabled without revisiting this ADR;
  - no key of a non-Firebase service (Maps, Gemini) is added to this file or to the Firebase key's API allowlist.
- Alternatives: keep the file out of the repository and restore it in CI from a GitHub secret (no key in the public repository, but an extra CI step, and a clean clone does not build).
- Consequences: GitHub secret scanning may report the key; the alert is closed with a link to this ADR after the key's restrictions are checked. When the release key's SHA-1 (step 3b) and, for Google Play, the Play App Signing SHA-1 (step 4e) are added in Firebase, the file is downloaded again and committed.
