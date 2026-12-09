# Step 1g-1 plan: the weekly close job (ADR-011 "Close job")

Last line of the prompt, quoted before starting: "End of prompt: step 1g-1, the weekly close job."

## Context
FR-20 / LS-02: when `closes_at` passes, the server archives the ACTIVE list and starts a new empty one, also
when no one has the app open. ADR-011 "Close job" (commit 8167254) specifies the run, the candidates, the four
steps per group, the lock order group → list, the logs, the tests and the mutations. This step implements it.
No endpoint, no schema change, no history, no copy, no group settings (1g-2..1g-4).

## Design decisions proposed (within ADR-011)
- **Package `list/`.** The job archives and creates `WeekList` rows (the aggregate root, ADR-004), so it lives in
  `list/`. The group lock does not use `group/`'s package-private `Group`/`GroupLock`. Instead `list/` gets its
  own read-only mapping of the three schedule columns of `groups` (`GroupSchedule`, `@Entity @Immutable
  @Table(name = "groups")`) and its own native locking query (`GroupScheduleRepository`). This is the same
  pattern as `list/`'s own membership SQL (backend/CLAUDE.md). Mapping to an entity reuses what already works
  for `lockForCaller` (native SQL → entity; `@Enumerated(STRING) DayOfWeek` and `LocalTime` as in `Group`), so
  no projection type conversion is needed.
- **Step 1 selects the schedule columns in the locking statement itself:** `select g.id, g.close_day_of_week,
  g.close_local_time, g.time_zone from groups g where g.id = :groupId for update`. This is now ADR-011 step 1
  (commit dd7639a). A `for update` statement returns the locked row at its latest version (F-PG1).
- **Candidates select only `group_id`:** `select l.group_id from week_lists l where l.status = 'ACTIVE' and
  l.closes_at <= :now order by l.closes_at, l.id` → `List<Long>` (ADR-011, commit dd7639a). A plain `Long` list avoids an alias-case
  projection on PostgreSQL.
- **Property** `reshima.scheduling.enabled` (default `true`; written in `application.yml` with a comment). It is
  read by `common/scheduling/SchedulingConfig`: `@Configuration(proxyBeanMethods = false) @EnableScheduling
  @ConditionalOnProperty(name = "reshima.scheduling.enabled", havingValue = "true", matchIfMissing = true)`.
  With it off there is no `ScheduledAnnotationBeanPostProcessor`, so Boot creates no scheduler either (F-B2).
- **Tests switch scheduling off** in `src/test/resources/config/application.yml` (`reshima.scheduling.enabled:
  false`). `classpath:/config/` is a default location that overrides `classpath:/` (F-B1), so it is layered on
  the main `application.yml` and does not replace it. It applies to every test context: the `ApiTest` one and
  also `ApplicationContextTest` and `SchemaConstraintsTest`, which run with the real clock (and in production
  the first run starts at once, F-S3). There is no new context per test class. A second `application.yml` at
  the classpath root would shadow the main one (F-B3), so that is not used.
- **The test probe.** `list/CloseProbe` (public interface, `void listLocked(long groupId)`) is called by the
  closer right after step 2. The production bean is `NoCloseProbe` (`@Component("closeProbe")`, does nothing).
  `ApiTest` replaces it with `@TestBean(name = "closeProbe")` → `ApiTest.CLOSE_PROBE` (a static
  `support/PausingCloseProbe`), the same way as `clock` and `inviteCodeGenerator`, so all tests still share one
  context. `CLOSE_PROBE.pauseAt(groupId, jdbc)` arms it for one call for that group only (the job also closes
  leftover lists of other test classes). When the armed call comes, it does these steps in order:
  1. records the job's backend pid with `select pg_backend_pid()` through `JdbcTemplate` (this runs on the same
     connection as the close transaction, F-S5);
  2. counts down `entered`;
  3. waits for `release()`, bounded by `WAIT_SECONDS`; on timeout it throws, so the close rolls back and the
     test fails.

  It is reset in `@BeforeEach`. If the pid were not the job's connection, `awaitBlockedBy(pid)` would time out,
  so the test checks itself.
- **Result type.** `WeekListCloser.close` returns `CloseResult`, a sealed interface with two cases. The job logs
  each case:
  - `Closed(groupId, archivedListId, newListId, newClosesAt)` → INFO;
  - `Skipped(groupId, reason NO_GROUP | NOT_DUE)` → DEBUG.

## Files
Main (`backend/src/main/java/io/github/shtaigen/reshima/`):
- `common/scheduling/SchedulingConfig.java` (new): `@EnableScheduling` behind the property.
- `list/WeeklyCloseJob.java` (new, `@Component`): `@Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
  public void run()`. The run, in order:
  1. `now = clock.instant().truncatedTo(MICROS)`, once per run;
  2. the candidates, read without a lock and without a transaction of its own (repository default);
  3. for each candidate: `try { closer.close(groupId, now) }`, then log INFO or DEBUG;
     `catch (RuntimeException e)` → `log.error("Weekly close failed for group {}", groupId, e)` and continue;
  4. nothing is logged when nothing is due.
- `list/WeekListCloser.java` (new, `@Component`, a separate bean, so `@Transactional` goes through the proxy):
  `@Transactional public CloseResult close(long groupId, Instant now)`, with ADR-011 steps 1 to 4 (see "SQL").
- `list/CloseResult.java` (new): the sealed interface above.
- `list/GroupSchedule.java` (new): `@Entity @Immutable @Table(name = "groups")` with the fields `id`,
  `closeDayOfWeek` (`@Enumerated(STRING) DayOfWeek`), `closeLocalTime`, `timeZone`. Read-only: `ddl-auto:
  validate` checks these columns only.
- `list/GroupScheduleRepository.java` (new, `Repository<GroupSchedule, Long>`): `lockById(groupId)`, a native
  literal `for update`.
- `list/CloseProbe.java` and `list/NoCloseProbe.java` (new).
- `list/WeekList.java`: `archive(Instant now)`. Status not ACTIVE → `IllegalStateException` (cannot happen
  after step 2); otherwise `status = ARCHIVED, closed_at = now`. `revision` and items are untouched. Also a
  `getGroupId()` getter.
- `list/WeekListRepository.java`: `findDueGroupIds(now)` (the candidates) and `lockDue(groupId, now)` (step 2,
  native, mapped to `WeekList`).
- `resources/application.yml`: `reshima.scheduling.enabled: true` with a comment (ADR-011).

Test (`backend/src/test/`):
- `resources/config/application.yml` (new): `reshima.scheduling.enabled: false`.
- `support/PausingCloseProbe.java` (new). `support/ApiTest.java`: the `closeProbe` `@TestBean`, `CLOSE_PROBE`,
  reset in `@BeforeEach`. `support/DataApiTest.java`: `awaitBlockedBy(int pid)` (the existing
  `awaitBlockedBy(LockHolder)` delegates to it) and `runInBackground(Callable<T>)` on its own cached pool (the
  existing single-thread `submit` pool stays as it is), shut down in `@AfterEach`.
- `list/ListApiTest.java`: helpers `closeJob()` (the autowired `WeeklyCloseJob`), `runCloseAt(Instant)`
  (set `CLOCK`, call `run()`), `closesAt(listId)`, `listRow(listId)`. `archiveAndStartNew` stays.
- New test classes: `list/WeeklyCloseJobTest`, `list/WeeklyCloseAfterTest`, `list/WeeklyCloseLockTest`,
  `list/WeeklyCloseSchedulingTest`, `list/WeeklyCloseLogTest`. `list/WeekListTest` gets the unit tests of
  `archive`.

Build: `backend/pom.xml`. This loads Mockito explicitly as a Java agent, so the JDK 21 dynamic-agent warning
is gone (F-M1..F-M3). Three changes:
- `<properties>`: add an empty `<argLine/>`, as Mockito advises, so `@{argLine}` always exists.
- `maven-dependency-plugin`: one execution with goal `properties` (version managed by the Boot parent, 3.11.0;
  binds to `initialize`). It sets `${org.mockito:mockito-core:jar}` to the jar path.
- `maven-surefire-plugin` (managed, 3.6.1):
  `<configuration><argLine>@{argLine} -javaagent:${org.mockito:mockito-core:jar}</argLine></configuration>`.
  This is Mockito's snippet verbatim.

Why not a test without Mockito instead: the warning is already in the build before this step. Spring Boot's
test support initialises Mockito, so avoiding Mockito in `WeeklyCloseSchedulingTest` would not remove it. A
stub-only test would also have to implement `WeekListRepository` (a `JpaRepository`) by hand, or start the
whole application with scheduling on (a second context and container). The agent configuration fixes the
cause for every test.

Docs: `backend/CLAUDE.md`, a short section "Weekly close (ADR-011)": the job and the closer bean, the lock
order group → list (with a native literal `for update`), the flush before the insert, the property and its
test override in `config/application.yml`, how tests run the job (`run()` after `CLOCK`), and the probe.
Only references, no repeated rules.

## SQL of one run, with its locks in order
0. Candidates (no transaction of the job; no row lock):
   `select l.group_id from week_lists l where l.status = 'ACTIVE' and l.closes_at <= :now order by l.closes_at, l.id`
   (index `ix_week_lists_active_closes_at`).

Then per group, in one transaction (`WeekListCloser.close`):
1. `select g.id, g.close_day_of_week, g.close_local_time, g.time_zone from groups g where g.id = :groupId for update`
   → row lock **FOR UPDATE on `groups`**. Waits for the leave, a role change, a join or invites (all take
   FOR UPDATE on the group). No row → `Skipped(NO_GROUP)`.
2. `select l.* from week_lists l where l.group_id = :groupId and l.status = 'ACTIVE' and l.closes_at <= :now for update of l`
   → row lock **FOR UPDATE on the `week_lists` row** (the same lock as `lockForCaller`). If it waited, the
   condition is checked again on the latest version (F-PG1); no row → `Skipped(NOT_DUE)`. Then
   `closeProbe.listLocked(groupId)`.
3. `list.archive(now)`, then `weekLists.flush()` →
   `update week_lists set closed_at=?, closes_at=?, revision=?, status=? where id=?` (every updatable column,
   from the locked state; the row is already locked).
4. `weekLists.save(WeekList.active(groupId, now, WeeklyClose.nextClosesAt(now, day, time, ZoneId.of(zone))))` →
   `insert into week_lists (...) values (...)`. This runs at `persist`, inside the transaction (F-H1). The
   foreign key check takes **FOR KEY SHARE on the `groups` row**, which this transaction already holds FOR
   UPDATE, so there is no wait (F-PG3). The unique index is satisfied because step 3 was flushed first.
   An invalid `time_zone` throws here; the whole transaction rolls back.

Commit. Lock order: group → list, the same as the leave (group, then the cascade deletes the list rows,
F-PG4). Item changes take only the list lock; role changes and joins take only the group lock. So there is no
cycle.

Exact emitted SQL is copied from a `-Dlogging.level.org.hibernate.SQL=DEBUG` run into the report.

## Logs (ADR-011, NFR-02)
- INFO: `Weekly close: group {} list {} archived, new list {} closes at {}` (ids and an instant only).
- ERROR: `Weekly close failed for group {}` with the exception (stack trace). Nothing else.
- DEBUG: `Weekly close skipped group {}: {}` (`NO_GROUP` / `NOT_DUE`).
- A run with nothing due logs nothing. No names anywhere.
- If the candidate query itself fails, Spring's `LOG_AND_SUPPRESS_ERROR_HANDLER` logs it and the next run
  still happens (F-S1).

## Verified facts (sources)
Versions: Spring Boot 4.2.0 (`pom.xml`) → Spring Framework 7.1.0, Hibernate 7.4.15.Final (as in steps 1e-1..1f,
`spring-boot-dependencies-4.2.0.pom`); PostgreSQL `postgres:18.7`.

Hibernate 7.4.15 (prefix H = https://raw.githubusercontent.com/hibernate/hibernate-orm/7.4.15/hibernate-core/src/main/java/org/hibernate/):
- F-H1 The IDENTITY insert runs at `persist` inside a transaction:
  - `AbstractSaveEventListener`: `delayIdentityInserts = !source.isTransactionInProgress() && ...`, so it is
    false in a transaction;
  - `EntityIdentityInsertAction.isEarlyInsert() { return !isDelayed; }`;
  - `ActionQueue.addResolvedEntityInsertAction`: `executeInserts(); ... executingIdentityInsertImmediately();
    execute( insert );`;
  - `executeInserts()` runs only the queued inserts; it does not flush dirty entities.

  So without `flush()` the INSERT reaches PostgreSQL before the UPDATE, and
  `uq_week_lists_one_active_per_group` rejects it. **The flush is needed.**
  Sources: H`event/internal/AbstractSaveEventListener.java`, H`action/internal/EntityIdentityInsertAction.java`,
  H`engine/spi/ActionQueue.java`.
- F-H2 At flush the order is `OrphanRemovalAction`, `EntityInsertAction`, `EntityUpdateAction`, ...,
  `EntityDeleteAction` ("The order of these operations is very important"). Updates of dirty entities are
  queued only during flush (`DefaultFlushEntityEventListener.scheduleUpdate`). So a flush at commit would also
  put the insert first. Sources: H`engine/spi/ActionQueue.java`,
  H`event/internal/AbstractFlushingEventListener.java`, H`event/internal/DefaultFlushEntityEventListener.java`.

Spring Framework 7.1.0 (prefix S = https://raw.githubusercontent.com/spring-projects/spring-framework/v7.1.0/spring-context/src/main/java/org/springframework/scheduling/):
- F-S1 What happens when a run throws:
  - repeating tasks get `TaskUtils.LOG_AND_SUPPRESS_ERROR_HANDLER`: "will suppress the error so that
    subsequent executions of the task will not be prevented" (`getDefaultErrorHandler(true)`);
  - `ThreadPoolTaskScheduler.scheduleWithFixedDelay(errorHandlingTask(task, true), ...)`;
  - `SimpleAsyncTaskScheduler`: "Scheduling with a fixed delay enforces execution on a single scheduler
    thread".

  Sources: S`support/TaskUtils.java`, S`concurrent/ThreadPoolTaskScheduler.java`,
  S`concurrent/SimpleAsyncTaskScheduler.java`.
- F-S2 Runs do not overlap. Both schedulers delegate to the JDK `scheduleWithFixedDelay`, whose delay starts
  after the previous run ends. That rule is from the JDK documentation, not read in source here:
  https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ScheduledExecutorService.html
  The job also never overlaps itself in correctness terms, because the locks serialize the closes.
- F-S3 With no `initialDelay`, the first run starts immediately at context refresh:
  `ScheduledAnnotationBeanPostProcessor`: `delayToUse = (initialDelay.isNegative() ? Duration.ZERO : ...)`.
  In production that catches up missed closes after a restart. Source:
  S`annotation/ScheduledAnnotationBeanPostProcessor.java`.
- F-S4 `ScheduledTaskHolder.getScheduledTasks()`:
  - `ScheduledAnnotationBeanPostProcessor` implements it;
  - `ScheduledTask.getTask()` is a `FixedDelayTask extends IntervalTask` with `getIntervalDuration()`;
  - `getRunnable()` is a private `OutcomeTrackingRunnable` wrapper, not the `ScheduledMethodRunnable`. Its
    `toString()` delegates and gives `declaringClass.getName() + "." + method.getName()`. So the test asserts
    `FixedDelayTask`, `Duration.ofMinutes(1)` and `toString()` equal to
    `io.github.shtaigen.reshima.list.WeeklyCloseJob.run`.

  Sources: S`config/ScheduledTaskHolder.java`, S`config/Task.java`, S`config/IntervalTask.java`,
  S`support/ScheduledMethodRunnable.java`.
- F-S5 `JpaTransactionManager.doBegin`: "Register the JPA EntityManager's JDBC Connection for the DataSource,
  if set" → `TransactionSynchronizationManager.bindResource(getDataSource(), conHolder)`. So `JdbcTemplate`
  inside the transaction uses the same connection. Not read: whether `HibernateJpaDialect.getJdbcConnection`
  returns a handle. The probe's test checks this itself (above).
  https://raw.githubusercontent.com/spring-projects/spring-framework/v7.1.0/spring-orm/src/main/java/org/springframework/orm/jpa/JpaTransactionManager.java

Spring Boot 4.2.0 (local `-sources.jar` in `~/.m2`, and https://raw.githubusercontent.com/spring-projects/spring-boot/v4.2.0/):
- F-B1 `ConfigDataEnvironment`: `"optional:classpath:/;optional:classpath:/config/"`. The reference says "The
  list is ordered by precedence (with values from lower items overriding earlier ones)": `classpath:/config/`
  overrides `classpath:/`. Sources:
  `core/spring-boot/src/main/java/org/springframework/boot/context/config/ConfigDataEnvironment.java`;
  https://docs.spring.io/spring-boot/reference/features/external-config.html
- F-B2 `TaskSchedulingConfigurations.TaskSchedulerConfiguration`:
  `@ConditionalOnBean(name = TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME)`, so without
  `@EnableScheduling` there is no scheduler. `TaskSchedulingProperties.Pool.size = 1`. Virtual threads (not
  enabled here) would select `SimpleAsyncTaskScheduler`. `@ConditionalOnProperty` has
  `@Target({TYPE, METHOD})` and `@Conditional(OnPropertyCondition.class)`, so it is usable on any
  `@Configuration`; `matchIfMissing` is "consulted" when the property is absent. Sources:
  `core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingConfigurations.java`,
  `.../task/TaskSchedulingProperties.java`, `.../condition/ConditionalOnProperty.java`.
- F-B3 A non-pattern location is loaded with `ClassLoader.getResource`, which gives the first match only. So
  `application.yml` in test resources would replace the main one; `config/` is used instead. Sources:
  `.../context/config/LocationResourceLoader.java`; Spring `core/io/ClassPathResource.java` (v7.1.0).

Mockito / Maven (versions from `spring-boot-dependencies-4.2.0.pom` in `~/.m2`: Mockito 5.24.0,
maven-surefire-plugin 3.6.1, maven-dependency-plugin 3.11.0):
- F-M1 Mockito 5.24.0 Javadoc, "0.3. Explicitly setting up instrumentation for inline mocking (Java 21+)":
  "Starting from Java 21, the JDK restricts the ability of libraries ... to attach a Java agent to their own
  JVM"; the JVM "will always display a warning". It gives the Maven snippet above verbatim and says: "`@{argLine}`
  needs to exist when surefire performs its late replacement otherwise it will just use the value verbatim
  which will crash the VM", suggesting "adding an empty `<argLine/>` property".
  https://raw.githubusercontent.com/mockito/mockito/v5.24.0/mockito-core/src/main/java/org/mockito/Mockito.java
- F-M2 `dependency:properties`: "For each dependency (direct and transitive) a project property will be set
  which follows the `groupId:artifactId:type:[classifier]` form and contains the path to the resolved artifact";
  it binds by default to `initialize`. mockito-core is a transitive test dependency (spring-boot-starter-test).
  https://maven.apache.org/plugins/maven-dependency-plugin/properties-mojo.html
- F-M3 Surefire: "`@{...}` allows late replacement of properties when the plugin is executed", and an
  unknown property "is replaced by the empty string". The empty `<argLine/>` follows Mockito's advice anyway.
  https://maven.apache.org/surefire/maven-surefire-plugin/test-mojo.html#argLine ;
  https://maven.apache.org/surefire/maven-surefire-plugin/faq.html
- Spring Boot 4.2 testing reference: no note on the Mockito agent found (https://docs.spring.io/spring-boot/reference/testing/).

PostgreSQL 18:
- F-PG1 Read Committed, waiting:
  - "it is the updated version of the row that is locked and returned to the client"; "The search condition of
    the command (the WHERE clause) is re-evaluated" (https://www.postgresql.org/docs/18/transaction-iso.html).
  - In `ExecLockRows`: `TUPLE_LOCK_FLAG_FIND_LAST_VERSION`; `if (tmfd.traversed) epq_needed = true`; "Updated
    tuple fails qual, so ignore it"; `case TM_Deleted:` "tuple was deleted so don't return it"
    (https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c).

  So a step 2 that waited for a close sees ARCHIVED → no row.
- F-PG2 "lock and return the updated row (or no row, if the row was deleted)"
  (https://www.postgresql.org/docs/18/explicit-locking.html).
- F-PG3 Foreign key check and lock modes:
  - `RI_FKey_check`: `SELECT 1 FROM [ONLY] <pktable> x WHERE pkatt1 = $1 ... FOR KEY SHARE OF x`
    (https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/utils/adt/ri_triggers.c);
  - Table 13.3: FOR KEY SHARE conflicts only with FOR UPDATE;
  - "The FOR UPDATE lock mode is also acquired by any DELETE on a row" (explicit-locking.html).

  This is the deadlock ADR-011 explains.
- F-PG4 Cascade delete:
  - `RI_FKey_cascade_del` runs `DELETE FROM [ONLY] <fktable> WHERE $1 = fkatt1`, a real DELETE, so it takes
    FOR UPDATE on each `week_lists` row and waits for row locks (ri_triggers.c);
  - "Referential actions are executed as part of the data changing command, even if the constraint is
    deferred" (https://www.postgresql.org/docs/18/sql-createtable.html).

  So the leave's `delete from groups` waits for the close's list lock inside its own statement.
- F-PG5 "PostgreSQL automatically detects deadlock situations and resolves them by aborting one of the
  transactions"; `deadlock_timeout` default 1s; SQLSTATE 40P01 "deadlock detected". Sources: explicit-locking.html
  13.3.4, https://www.postgresql.org/docs/18/runtime-config-locks.html, `storage/lmgr/deadlock.c`.
- F-PG6 `pg_blocking_pids`: "sessions that are blocking the server process ... from acquiring a lock"
  (functions-info.html). A row-lock waiter "will usually appear ... as waiting for the permanent transaction ID
  of the current holder" (view-pg-locks.html). That row-lock waits are covered is inferred from these two
  quotes, and already relied on live in steps 1e-1..1e-3.
- F-PG7 `xmin` belongs to the row version, and "each update of a row creates a new row version"
  (ddl-system-columns.html). A row lock sets XMAX and infomask bits (`README.tuplock`). That a lock leaves
  `xmin` unchanged is inferred from this and already used in 1e-2/1e-3.

## Tests (ADR-016)
All API tests extend `ListApiTest` (→ `DataApiTest`). Time comes only from `CLOCK`. The job runs only through
`run()`. List changes go through the API.

The database is shared with other test classes, so `run()` also closes their leftover due lists. Every
assertion is therefore scoped to the test's own group ids. The failing-group test restores its group in
`finally`, so no later run logs its ERROR again.

`WeeklyCloseJobTest`:
- `fr20_ls02_atClosesAt_archivesAndStartsEmptyList`. Setup: a group through the API (FR-04); items added
  through the API, one marked BOUGHT. Then `run()` at exactly `closes_at`. Expected:
  - old list: `status` ARCHIVED, `closed_at` = now, `revision` unchanged, item rows equal to the rows before
    (NEEDED included, BR-11);
  - exactly one new ACTIVE list: `started_at` = now, `closes_at` = `nextClosesAt(now, SATURDAY, 22:00,
    Jerusalem)` as a literal instant, `revision` 0, no items.
- `adr011_oneMicrosecondBefore_nothingWritten`: `xmin` of the list unchanged, same `state(group)`.
- `adr011_secondRunSameNow_nothingWritten`: `xmin` of both rows unchanged, one ACTIVE list.
- `adr011_missedCloses_threeWeeksLate_oneArchiveOneNewList`: two lists in total; the new `closes_at` is the
  first Saturday 22:00 after `now` (literal), within 7 days.
- `br10_scheduleFromGroupRow_nonDefault`: SQL sets `MONDAY`, `07:30`, `America/New_York` (V1 check) → a literal
  expected instant.
- `br10_scheduleAcrossDaylightSaving_jerusalem`. The transition comes from `ZoneRules`, as in
  `WeeklyCloseTest`. The list's `closes_at` is set in SQL to the Saturday 22:00 before it. Expected: new
  `closes_at` is Saturday 22:00 local, and its distance is not 7 × 24 h.
- `adr011_severalGroups_twoDueClosed_notDueUntouched`.
- `adr011_oneGroupFails_loggedAtErrorWithId_otherDueGroupClosed`. The failing group has `time_zone =
  'Not/AZone'` (passes `varchar(64)`, rejected by `ZoneId.of`) and an earlier `closes_at`, so it comes first.
  Expected:
  - it stays ACTIVE with an unchanged `xmin`, nothing new inserted;
  - the output has an ERROR line with its id and `ZoneRulesException`;
  - the other due group is closed.

`WeeklyCloseAfterTest` (BR-12, LS-02, ADR-010):
- `br12_afterClose_add_delta_status_edit_delete_onOldList_409ListArchived`: each with the full `LIST_ARCHIVED`
  body, and `state` unchanged.
- `ls02_afterClose_sameRequestsOnNewList_pass`: 201 / 200 / 200 / 200 / 204.
- `ls02_newWeek_realJob_oldEtag_200_newListIdInBodyAndEtag`, and the non-zero-revision variant (revision raised
  through the API).

`WeeklyCloseLockTest` (deterministic: holder or paused job, waits seen through `pg_blocking_pids`, every wait
bounded):
- `adr011_closeWaitsForItemChange_archivesWithRaisedRevision`. `LockHolder` runs `LOCK_LIST` and
  `revision = revision + 1`. `run()` runs in the background → `awaitBlockedBy(holder)` → commit. Expected:
  ARCHIVED, `revision` = old + 1, one new ACTIVE list.
- `br12_itemChangeWaitsForClose_409ListArchived`. `CLOSE_PROBE.pauseAt(group)`, `run()` in the background,
  wait for `entered`. Then `POST .../items` through the API (submit) → `awaitBlockedBy(probe.pid())` → release
  → expected 409 `LIST_ARCHIVED` full body, the item not inserted.
- `br03_onlyMemberLeavesWhileCloseHoldsGroup_closeCommits_leave204_bothListsGone_noError`. The job paused by
  the probe (holds group and list). `DELETE .../members/{self}` through the API → `awaitBlockedBy(probe pid)`
  → release. Expected: the job closed (INFO); the leave 204; no `groups` row and no `week_lists` row of the
  group (both lists gone by cascade); no ERROR for the group in the output.
- `br03_groupDeletedWhileCloseWaitsForGroupLock_skip_noError`. `LockHolder` does what the leave does in SQL:
  `select id from groups where id = ? for update`, then `delete from groups where id = ?`. The job waits →
  commit. Expected: step 1 has no row → skip; no ERROR; nothing of the group left. The API leave cannot be
  paused inside its transaction, so this order uses the holder.
- `adr011_secondRunWaitedForFirst_skips`. Job 1 paused by the probe; job 2 `run()` in the background →
  `awaitBlockedBy(probe pid)` → release. Expected: job 2 skips; one ARCHIVED and one ACTIVE list; the new list's
  `xmin` is unchanged after job 1.

`WeeklyCloseSchedulingTest`:
- `adr011_propertyOn_taskRegistered`. An `ApplicationContextRunner` with `SchedulingConfig`, `WeeklyCloseJob`
  and Mockito mocks for its repository and closer (the immediate first run then finds no candidates), run once
  with `reshima.scheduling.enabled=true` and once with the property missing. Expected: one `FixedDelayTask`,
  one minute, `toString()` = `...list.WeeklyCloseJob.run` (F-S4). No minute of waiting.
- `adr011_propertyOff_noTask`: the same runner with `false` → no `ScheduledTaskHolder` bean.
- `adr011_testsDefault_schedulingOff` (extends `ApiTest`, the shared context): no `ScheduledTaskHolder` bean.

`WeeklyCloseLogTest` (`OutputCaptureExtension`, as in `ListLogTest`):
- `nfr02_closeInfoLine_idsOnly_noGroupName`. The group name is a UUID. Expected: the INFO line has the group
  id, both list ids and the new `closes_at`, and no name.
- `adr011_nothingDue_writesNothing`. `run()` at T (closes whatever is due), then the output length is noted;
  `run()` again at T → the output did not grow.
- `adr011_skip_loggedAtDebug_withId`. The `WeeklyCloseJob` logger is raised to DEBUG at runtime and restored in
  `finally`, as in `ListETagTest`'s SQL log.

`WeekListTest` (unit): `archive` sets the status and `closed_at` and keeps `revision` and items; `archive` on
an ARCHIVED list → `IllegalStateException`.

All existing tests stay unchanged (`archiveAndStartNew` stays).

## Mutations (scratch run, one at a time, restored with `git diff` checked clean after each)
| # | Mutation | Expected killing test (by effect) |
|---|---|---|
| M1 | step 2 without `for update of l` | `closeWaitsForItemChange`: the stale `revision` is written back (old value, not +1). `itemChangeWaitsForClose`: the add is not blocked (`awaitBlockedBy` fails), or 201 instead of 409 |
| M2 | step 1 without the group lock (plain `select`, no `for update`) | `onlyMemberLeavesWhileCloseHoldsGroup`: the leave waits on the list row, and the job's insert waits for FOR KEY SHARE → PostgreSQL aborts one side (F-PG5). Either an ERROR for the group or a 500 of the leave |
| M3 | no `flush()` before the insert | `atClosesAt`: the unique index violation → ERROR, the list stays ACTIVE |
| M4a | candidates `closes_at <= :now` → `(closes_at <= :now or true)` | `oneMicrosecondBefore` and `severalGroups`: the not-due list is closed |
| M4b | the same in step 2 | `secondRunWaitedForFirst`: job 2 closes the new, not-due list |
| M5 | try/catch moved outside the loop (the first failure stops the run) | `oneGroupFails`: the other due group stays ACTIVE |

ADR-011 names one mutation for `closes_at`. M4a/M4b run it on both statements, because the candidate filter
alone hides the step 2 one. The report records each failing test and its message.

## Verification
- Before the `pom.xml` change, `.\mvnw.cmd -B verify` once, saving the Mockito/JDK agent warning lines
  ("Mockito is currently self-attaching", "A Java agent has been loaded dynamically"). After the change, the same
  grep of the output finds none, and `-javaagent:` with the mockito-core jar path appears in the forked JVM's
  arguments (`-X`, or Surefire's `argLine` debug line). Both outputs go in the report.
- `.\mvnw.cmd -B verify` in `backend/` (Docker running). All tests pass, old and new.
- One run with `-Dlogging.level.org.hibernate.SQL=DEBUG` on `WeeklyCloseJobTest#fr20_*`, for the report's
  exact SQL of a close (order: lock group, lock list, update, insert).
- The mutation runs above, each reverted.
- Report to `prompts/1g-1-report.md`: files, facts with sources, the SQL with its locks, the log lines, test
  results, mutation results, and the differences from the prompt. No commit, no push.

## Differences from the prompt
- After the plan review, ADR-011 (commit dd7639a) records three points: the schedule is selected in the step 1
  locking statement, the candidates select only `group_id`, and the `closes_at` mutation runs on both
  statements. The plan follows the ADR as written. The "Review point" in Design decisions is settled.
- Added in review: the Mockito Java agent in `pom.xml` (above).

## Open questions
None.
