# Reshima

A shared weekly shopping list for a family or small group: an Android app and a Spring Boot backend in one repository (ADR-001).

## Sources of truth
- `docs/requirements.md`: requirements with stable IDs (`FR-`, `BR-`, `NFR-`, `LS-`, `IT-`, `L-`). Reference these IDs in code, tests and commit messages.
- `docs/decisions.md`: architecture decisions (ADR-001 and on). If no ADR decides a question, stop and ask. Do not invent a decision.
- Module rules: `backend/CLAUDE.md` and `android/CLAUDE.md` (created at steps 1a and 2a).

## Layout
- `backend/`: Java 21, Spring Boot, PostgreSQL in Docker, Flyway (ADR-002, ADR-003). Created at step 1a.
- `android/`: Kotlin, Jetpack Compose, Material 3 (ADR-012). Created at step 2a.
- `docs/`: requirements and ADRs.

## How we work
- One short step at a time. Start in plan mode; the developer reviews the plan before any file changes.
- Verify before you plan: library versions, APIs and platform policies come from official documentation, source code or live responses, never from memory. Name the source in the plan.
- Never commit or push. The developer reviews the diff and commits. Commit messages follow Conventional Commits; documentation changes go in a separate commit before the code that depends on them.
- Write reports and long outputs to files, not only to the chat.
- Tests: every business rule has a test that names its ID. Mutation checks only for lines that guard a real trap: security, concurrency, duplicates, the weekly close, time zones (ADR-016). A mutation counts as killed only when the test that checks its effect fails.
- Mutation runs: restore the mutated file by editing it back, never by copying a backup (a copy keeps the older timestamp, and Maven's incremental compile keeps using the mutated class). Run `./mvnw clean` before the next mutation run and before the final `verify`.
- Manual checks run on a real Android device; no emulator (NFR-10).
- Language: code, comments, commit messages, docs and prompts in English. App UI strings in English, Hebrew and Russian, with RTL layout for Hebrew (ADR-013).

## Never
- Commit secrets or machine-local files: `.env` files, keystores, `keystore.properties`, `local.properties`. `google-services.json` is committed only at `android/app/` (ADR-019). When you change `.gitignore`, check it with `git check-ignore -v -n --no-index <paths>` for paths that must and must not be ignored.
- Edit a Flyway migration that has been applied (ADR-003).
- Change the application id `io.github.shtaigen.shoppinglist` (ADR-018).
- Write tokens or personal data to logs (NFR-02).
