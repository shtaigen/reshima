# Step 1g-1 report: the weekly close job (ADR-011 "Close job")

Plan: `prompts/1g-1-plan.md`. ADR-011 already records the plan review's decisions (commit dd7639a). Result:
`.\mvnw.cmd -B verify` passes, **484 tests, 0 failures**, and the build output has no Mockito/JDK agent
warning. Nothing was committed or pushed.

## Files

### Main (`backend/src/main/java/io/github/shtaigen/reshima/`)

| File | Purpose |
|---|---|
| `common/scheduling/SchedulingConfig.java` (new) | `@EnableScheduling` behind `@ConditionalOnProperty(name = "reshima.scheduling.enabled", havingValue = "true", matchIfMissing = true)` |
| `list/WeeklyCloseJob.java` (new) | `@Scheduled(fixedDelay = 1, timeUnit = MINUTES) run()`. One `now` per run (Clock, micros). Reads the candidates, then closes each group with try/catch per group. Writes the logs |
| `list/WeekListCloser.java` (new) | `@Transactional close(groupId, now)`: steps 1–4 of ADR-011 |
| `list/CloseResult.java` (new) | sealed: `Closed(groupId, archivedListId, newListId, newClosesAt)`, `Skipped(groupId, NO_GROUP / NOT_DUE)` |
| `list/GroupSchedule.java` (new) | `@Entity @Immutable @Table("groups")`: `id`, day, time, zone. Lets `list/` read the schedule without `group/` |
| `list/GroupScheduleRepository.java` (new) | `lockById`: step 1, literal `for update` |
| `list/CloseProbe.java`, `list/NoCloseProbe.java` (new) | Hook after step 2; does nothing in production (bean `closeProbe`) |
| `list/WeekList.java` | `archive(now)`: a list that is not ACTIVE throws `IllegalStateException`. Getters `getGroupId`, `getClosedAt` |
| `list/WeekListRepository.java` | `findDueGroupIds(now)` (candidates), `lockDue(groupId, now)` (step 2) |
| `resources/application.yml` | `reshima.scheduling.enabled: true` |

### Test (`backend/src/test/`)

| File | Purpose |
|---|---|
| `resources/config/application.yml` (new) | `reshima.scheduling.enabled: false`, layered on top of the main file |
| `support/PausingCloseProbe.java` (new) | Pauses one group's close after step 2. Records the close's backend pid; every wait is bounded |
| `support/ApiTest.java` | `@TestBean closeProbe` → `CLOSE_PROBE`, reset before each test |
| `support/DataApiTest.java` | `awaitBlockedBy(int pid)` (the holder variant delegates to it), `runInBackground(Callable)`, `awaitResult(Future)`. The probe is reset and the pools stopped after each test |
| `list/ListApiTest.java` | `closeJob`, `runCloseAt`, `listRow`, `closesAt`, `listStatus`. `archiveAndStartNew` stays |
| `list/WeekListTest.java` | 2 unit tests of `archive` |
| `list/WeeklyCloseJobTest.java` (new) | 8 tests: the close, idempotency, missed weeks, schedule, DST, several groups, failure |
| `list/WeeklyCloseAfterTest.java` (new) | 4 tests: BR-12 409s, the new week works, ETag with the real job |
| `list/WeeklyCloseLockTest.java` (new) | 5 deterministic races |
| `list/WeeklyCloseSchedulingTest.java` (new) | 4 tests: property on, missing, off, and the tests' default |
| `list/WeeklyCloseLogTest.java` (new) | 2 tests: the INFO line, and a run with nothing due (also at DEBUG) |

### Build and docs

- `backend/pom.xml`: an empty `<argLine/>` property, `maven-dependency-plugin` goal `properties`, and Surefire
  `<argLine>@{argLine} -javaagent:"${org.mockito:mockito-core:jar}"</argLine>`.
- `backend/CLAUDE.md`: a section "Weekly close (ADR-011)" and one build line about the Mockito agent.

## Facts with sources
These are the plan's facts F-H1..F-PG7 and F-M1..F-M3, with the same URLs. Live confirmations:

- **F-H1** (an IDENTITY insert runs at `persist`): confirmed by M3. Without the flush the insert fails on
  `uq_week_lists_one_active_per_group` ("Key (group_id)=(2) already exists").
- **F-PG3, F-PG4, F-PG5** (FK `FOR KEY SHARE` against `FOR UPDATE`; the cascade deletes waits for the list
  row): confirmed by M2. PostgreSQL reported `ERROR: deadlock detected` and aborted the leave (500).
- **F-PG1** (EvalPlanQual):
  - `br12_itemChangeWaitsForClose` (an add that waited gets 409) and `adr011_secondRunWaitedForFirst_skips`
    (NOT_DUE) pass;
  - `adr011_closeWaitsForItemChange` archives with the raised revision.
- **F-S5** (`JdbcTemplate` uses the transaction's connection): the probe's `pg_backend_pid()` was the
  backend that blocked the add and the leave. `awaitBlockedBy(pid)` succeeded; under M1 it timed out as
  expected.
- **F-B1** (`classpath:/config/` overrides `classpath:/`): `adr011_testsDefault_schedulingOff` finds no
  `ScheduledTaskHolder` in the shared context. All other properties of the main `application.yml` are still
  in effect, because the whole suite passes.
- **F-S4**: `FixedDelayTask`, `getIntervalDuration()` = 1 min, and `getRunnable().toString()` =
  `io.github.shtaigen.reshima.list.WeeklyCloseJob.run`.
- **F-M1..F-M3** (Mockito agent): see "Differences" 1.

## SQL of a close, with its locks
From `.\mvnw.cmd -B test "-Dtest=WeeklyCloseJobTest#fr20*" -Dlogging.level.org.hibernate.SQL=DEBUG`. Hibernate's
SQL log prints only the first line of a multi-line native statement; the full text is in the repositories.

```
select l.group_id from week_lists l                                          -- candidates: no lock
  where l.status = 'ACTIVE' and l.closes_at <= ? order by l.closes_at, l.id
select g.id, g.close_day_of_week, g.close_local_time, g.time_zone from groups g
  where g.id = ? for update                                                  -- step 1: FOR UPDATE on groups
select l.* from week_lists l
  where l.group_id = ? and l.status = 'ACTIVE' and l.closes_at <= ? for update of l   -- step 2: FOR UPDATE on week_lists
update week_lists set closed_at=?,closes_at=?,revision=?,status=? where id=?           -- step 3, flushed
insert into week_lists (closed_at,closes_at,group_id,revision,started_at,status)
  values (?,?,?,?,?,?)                                                       -- step 4: FK FOR KEY SHARE on groups (already held)
```

## Log lines
- INFO: `Weekly close: group 1 list 1 archived, new list 2 closes at 2026-12-19T20:00:00Z`
- ERROR: `Weekly close failed for group 5`, followed by the stack trace (`java.time.zone.ZoneRulesException`
  for `time_zone = 'Not/AZone'`).
- DEBUG: `Weekly close skipped group 5: NO_GROUP` / `... : NOT_DUE`.
- A run with nothing due writes nothing, also at DEBUG.

## Test results
- `.\mvnw.cmd -B verify`: 484 tests, 0 failures, 0 errors, 0 skipped. The 25 new tests run in about 8 s.
- Agent warning:
  - before the `pom.xml` change (`-Dtest=ListLogTest`) the output had "Mockito is currently self-attaching
    ..." and "WARNING: A Java agent has been loaded dynamically ...";
  - after the change, the full `verify` output has neither line;
  - with `-X`, Surefire shows `argLine = @{argLine} -javaagent:"C:\Users\O M E N\.m2\repository\org\mockito\mockito-core\5.24.0\mockito-core-5.24.0.jar"`.

## Mutation results
Each mutation ran on its own. After each, the file's SHA-256 was compared with a copy taken before the
mutations, and all four files match.

| # | Mutation | Result |
|---|---|---|
| M1 | step 2 without `for update of l` | **Killed.** `closeWaitsForItemChange`: revision `expected: 2L but was: 1L` (the stale revision was written back). `itemChangeWaitsForClose`: "No session was blocked by backend 82 within 10 s" (the add was no longer blocked) |
| M2 | step 1 without `for update` | **Killed.** `onlyMemberLeavesWhileCloseHoldsGroup`: `ERROR: deadlock detected`, the leave `expected: 204 but was: 500`. Also `groupDeletedWhileCloseWaitsForGroupLock`: the close waited at the list instead of the group and logged `NOT_DUE` instead of `NO_GROUP` |
| M3 | no `flush()` before the insert | **Killed.** 6 of 8 tests in `WeeklyCloseJobTest` fail: the duplicate key violates `uq_week_lists_one_active_per_group`, the group is logged at ERROR, and the list stays ACTIVE |
| M4a | candidates `(closes_at <= :now or true)` | **Survived at first** (28/28 passed), **then killed** after a test change. See below |
| M4b | step 2 `(closes_at <= :now or true)` | **Killed.** `secondRunWaitedForFirst_skips`: lists of the group `expected: 2 but was: 3` (the waiting run closed the new list) |
| M5 | `return` after the first ERROR | **Killed.** `oneGroupFails`: the other group `expected: "ARCHIVED" but was: "ACTIVE"` |

M4a: step 2 checks `closes_at <= :now` again under the lock, so a candidate that is not due is only skipped
and no data changes. The effect is that every run locks every group with an ACTIVE list and logs a DEBUG skip
for each. The plan expected `oneMicrosecondBefore` and `severalGroups` to catch it; they cannot.
`adr011_nothingDue_writesNothing` was changed to `adr011_nothingDue_writesNothing_evenAtDebug`, following
ADR-011's "a run with nothing due writes nothing". With the job's logger at DEBUG, M4a then failed with 3
"skipped ... NOT_DUE" lines. The unmutated code passes.

## Differences from the prompt and the plan
1. **The `-javaagent` path is quoted.** Mockito's snippet is `-javaagent:${org.mockito:mockito-core:jar}`.
   With the local repository under `C:\Users\O M E N\.m2`, the forked VM did not start: "Error occurred during
   initialization of VM / Error opening zip file or JAR manifest missing : C:\Users\O". The argument
   is now `-javaagent:"${org.mockito:mockito-core:jar}"`, with a comment in `pom.xml`. This also works for
   paths without spaces.
2. **The M4a killing test.** Strengthened as described above. The plan named the wrong killing tests.
3. **`WeeklyCloseSchedulingTest` has 4 tests, not 3.** "Property on" and "property missing" are separate tests.
4. **The leave-first race** uses a `LockHolder` that runs the leave's SQL (the group lock, then
   `delete from groups`), as planned. An API request cannot be paused inside its transaction. The close-first
   race uses the real API leave.
5. **Leftover data.** `run()` also closes due lists left by other test classes. Every assertion is about the
   test's own groups, and the failure test deletes its broken group in `finally`. One consequence to know:
   `WeeklyCloseJobTest`'s DST test moves the clock to 2027, so a later run in the same JVM may close many
   leftover lists. This is harmless and only costs log lines.
