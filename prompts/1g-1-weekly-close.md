# Step 1g-1: the weekly close job

You are in plan mode. Read this whole file, then the files in "Read first". Do not change any file until I approve the plan.

## Read first
- `CLAUDE.md` (root) and `backend/CLAUDE.md`.
- `docs/decisions.md`: ADR-011 (all of it; the section "Close job" is the specification of this step), ADR-003 (timestamps, keys, cascades, the one-ACTIVE-list index), ADR-004 (`WeekList` is the aggregate root), ADR-005 (logs), ADR-007 (the group lock in "Groups and members API", the join, "Lists and items API" with its "Why the lock" bullets and the three mutation checks), ADR-008, ADR-010 (new week and ETag), ADR-016 (tests and mutation checks).
- `docs/requirements.md`: LS-01, LS-02, FR-04, FR-20, BR-03, BR-10, BR-11, BR-12, section 5 (`groups`, `week_lists`, `items`).
- `backend/src/main/resources/db/migration/V1__initial_schema.sql` (`groups`, `week_lists`, the indexes `uq_week_lists_one_active_per_group` and `ix_week_lists_active_closes_at`).
- Code: `list/WeeklyClose.java`, `list/WeekList.java`, `list/WeekListRepository.java`, `list/ListService.java`, `group/GroupService.java` (`create`, `removeMember`), `group/GroupLock.java`, `group/Group.java`, `group/GroupRepository.java`, `group/MembershipRepository.java`, `common/time/ClockConfig.java`. Tests: `support/*` (especially `ApiTest`, `DataApiTest`, `LockHolder`, `MutableClock`), `list/WeeklyCloseTest`, `list/ListLockTest`, `list/ItemChangeLockTest`, `list/ItemEditLockTest`, `list/ListETagTest` (`ls02_newWeek_*` and its `archiveAndStartNew` helper), `list/ListLogTest`; `prompts/1e-3-report.md`, `prompts/1f-report.md`.

## Goal
A scheduled job that closes every due ACTIVE list exactly as ADR-011 "Close job" specifies: archive it and start the next empty list, one transaction per group, under the group lock and then the list lock. No new endpoint, no schema change, no history, no copying, no group settings (steps 1g-2..1g-4).

## Scope
1. The job: `@Scheduled` with a fixed delay of one minute; scheduling enabled by a property (on by default, off in the test configuration). Propose the property name, where `@EnableScheduling` lives, and how the tests switch it off without a new Spring context per test class. One `now` per run from the `Clock` bean, truncated to microseconds.
2. Candidates without a lock; each group closed in its own transaction in a separate bean (ADR-011: no self-invocation). A failing group rolls back alone, is logged at ERROR with its id and the stack trace, and does not stop the run.
3. The close of one group, steps 1–4 of ADR-011: the group row with a literal `for update` (no row → skip), the list with a literal `for update of l` and the condition `status = 'ACTIVE' and closes_at <= :now` (no row → skip), `WeekList.archive(now)`, flush, then the new list from `WeekList.active(...)` with `WeeklyClose.nextClosesAt(now, ...)` and the schedule of the locked group row. Propose where the group lock query lives so that `list/` does not depend on `group/`'s package-private classes (ADR-004), or say why the job belongs in another package.
4. Verify before you plan, with links to the source of the exact versions in `pom.xml`:
   - Hibernate (the version Spring Boot 4.2.0 brings): when an `IDENTITY` insert is executed (at `persist` or at flush) and the order of `ActionQueue` at flush (inserts before updates). Show why the flush between the archive and the insert is needed, or that it is not.
   - Spring Framework: how `@Scheduled(fixedDelay = ...)` behaves when a run throws, and that runs do not overlap with the default scheduler; how a property switches scheduling off (for example `@ConditionalOnProperty` on the configuration that carries `@EnableScheduling`), and how a test can see that the task is registered (`ScheduledTaskHolder` or similar).
   - PostgreSQL 18 (`nodeLockRows.c`, EvalPlanQual, Read Committed docs): a `for update of l` that waited rechecks `status` and `closes_at` on the latest row version; a row deleted by the transaction it waited for gives no row.
   - PostgreSQL: the foreign key check of the insert into `week_lists` takes `FOR KEY SHARE` on the `groups` row, which conflicts with `FOR UPDATE` (the deadlock ADR-011 explains); and the cascade delete of `groups` locks the `week_lists` rows.
5. Logs exactly as ADR-011: INFO for each closed group with ids and the new `closes_at` only; ERROR for a failed group; DEBUG for a skipped group; nothing for a run with nothing due. No names.
6. Update `backend/CLAUDE.md` briefly (the job, the lock order group → list, the property, how tests run the job), with references to ADR-011. Do not repeat it.

If an ADR does not decide something you need, put it under "Open questions" and stop after the plan. Do not invent it.

## Tests (ADR-016)
API tests extend `DataApiTest`; tokens from `TestJwt`; no network. Time only through `ApiTest.CLOCK`. The job is run by calling its method directly after moving the clock; it never runs in the background in tests. Changes of a list that must raise `revision` go through the API.

- Close: a group created through the API (FR-04), the clock moved to exactly `closes_at` → the job archives the list (`status`, `closed_at = now`, `revision` unchanged, items unchanged including NEEDED ones, BR-11) and creates one new ACTIVE list with `started_at = now`, `closes_at = nextClosesAt(now, schedule)`, `revision 0`, no items. One microsecond before `closes_at` → nothing changes (prove the absence of a write by an unchanged `xmin`).
- Idempotency: a second run at the same `now` → nothing written (`xmin` of both rows unchanged), one ACTIVE list.
- Missed closes: the clock three weeks after `closes_at` → one archived list and one new list whose `closes_at` is the next schedule moment after `now`; no empty weeks.
- Schedule from the group row: a group with a non-default day, time and zone set in SQL (respecting the V1 checks) → the new `closes_at` follows it; one case across a daylight saving change in `Asia/Jerusalem`.
- Several groups: two due groups and one not due → two closed, one untouched. One group made to fail (propose how, for example a schedule that `ZoneId.of` rejects set in SQL) → it stays ACTIVE and is logged at ERROR with its id, the other due group is closed.
- After the close: the add, a delta, a status change, an edit and a delete on the old `listId` through the API → 409 `LIST_ARCHIVED` with the full body; the same request on the new list passes. `GET .../lists/active` with the old week's ETag → 200 with the new list's id in body and ETag (the `ls02_newWeek_*` cases with the real job).
- Races, deterministic (holder in its own transaction, waits seen through `pg_blocking_pids`, every wait bounded, as in `ItemChangeLockTest`):
  - the job waits for an item change: `LockHolder` takes the list lock and raises `revision` as an item change does; the job, run in another thread, is blocked by the holder; after the commit the list is ARCHIVED with the raised `revision`;
  - an item change waits for the job: the job must stop while it holds the list lock. ADR-011 leaves the way to the plan (for example a test-only probe called inside the close transaction after step 2, a no-op bean in production). Propose it; then an add through the API is blocked by the job's backend, and after the job commits it gets 409 `LIST_ARCHIVED`;
  - the group deleted during the close: the only member leaves through the API while the job waits for the group lock held by `LockHolder` (or the reverse order); no deadlock, no ERROR, both lists gone or the group skipped as ADR-011 says;
  - a second run that waited for the first → skip.
- Scheduling: with the property on, the task is registered (without waiting a minute); with it off (the tests' default), it is not.
- Logs: the INFO line of a close contains the ids and no group name; a run with nothing due writes nothing (extend the approach of `ListLogTest`).

All existing tests must still pass unchanged (the `archiveAndStartNew` helper may stay).

## Mutations (only for the lines ADR-011 lists, ADR-016)
In a scratch run, one at a time, show that the matching test fails because of the effect, then restore the file:
- without `for update of l`: the stale `revision` written back, or the item change after the close not 409;
- without the group lock: the deadlock with the only member leaving (PostgreSQL aborts one side) or a 500 of the leave;
- without the flush: the one-ACTIVE-list index violation;
- `closes_at <= :now` turned into `(closes_at <= :now or true)`: the not-due list is closed;
- one group's failure stopping the run: the other due group stays ACTIVE.
Report each result; leave no mutation in the files.

## The plan must contain
- Every file to create or change, with its purpose.
- Each version, API and fact checked in documentation or source, with the URL.
- Every SQL statement of the job, with the locks it takes and in which order.
- The list of tests and the mutations.
- Open questions, if any. If there are open questions, stop after the plan.

## After I approve the plan
- Make the changes, run `./mvnw -B verify` in `backend/` (Docker Desktop is running), fix failures.
- Write the report to `prompts/1g-1-report.md`: files created and changed, facts with sources, the SQL of a close with its locks, the log lines, test results, mutation results, anything that differed from this prompt and why.
- Do not commit or push. I review the diff and commit.

End of prompt: step 1g-1, the weekly close job.
