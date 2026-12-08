# Step 1d report: invites

Date: 2026-12-08. Plan revisions:
- **Revision 1:** one open question, Q1 (a non-string `code`). It was decided in ADR-005 "Wrong JSON types" and ADR-007 (commit 52f4042).
- **Revision 2:** applied Q1 globally and extended it to enums. That raised Q2 (a numeric string into an enum), decided in the last sentence of ADR-005.
- **Revision 3:** approved.

Nothing was committed or pushed. I did not write `prompts/1d-plan.md`.

## Result
- **Build:** `.\mvnw.cmd -B clean verify` in `backend/` gives **BUILD SUCCESS: 207 tests, 0 failures, 0 errors.** That is 155 from step 1c plus 52 new.
- **Mutations (ADR-016):** **12 of 12 killed**, each by the test that checks its effect (table below).
  - Every restore was checked by SHA-256 against the original bytes, and `LastWriteTime` was reset.
  - The final run was `clean verify` on the restored tree.
- **Spring contexts:** 5, the same set as in 1c. The new `@TestBean` for `inviteCodeGenerator` in `ApiTest` did not split the context cache.
- **ERROR lines in the test log:** three, all planned 500s. One comes from the 1b `ProblemDetailsTest`; two come from the collision tests (`CreateInviteTest`, `InviteLogTest`).

## Files changed
| File | Change |
|---|---|
| `backend/CLAUDE.md` | One line on strict JSON types (ADR-005); a new short section "Invites" covering the join lock and step 2, the code being treated as a secret, and the generator with `ApiTest.CODES` |
| `group/GroupService.java` | Steps 1 and 2 now come from `GroupLock`; the private method was removed (moved, not copied) |
| `test/.../support/ApiTest.java` | `CODES` (`ForcedInviteCodes`) as `@TestBean(name = "inviteCodeGenerator")`, reset before each test like `CLOCK` |
| `test/.../group/GroupApiTest.java` | `state(..)` now includes the group's invites. New invite helpers (`createInvite`, `listInvites`, `revokeInvite`, `join`, `insertInvite`, `randomCode`, `membershipsOf`) and an `INTERNAL_ERROR` body |
| `test/.../group/MembershipLockTest.java` | Extends `GroupLockTestSupport`; holder helpers moved there. The tests themselves are unchanged and all 6 pass |
| `test/.../group/CreateGroupTest.java` | +1: `{"name":123}`, `true` and `1.5` give 400 |
| `test/.../group/MemberChangesTest.java` | +2: `{"role":0}`, `true` and `1.0` give 400; `{"role":"0"}` and `"1"` give 400 |
| `test/.../group/GroupApiDocsTest.java` | The four invite operations |

## Files created
Main code (`io.github.shtaigen.reshima`):

| File | Purpose |
|---|---|
| `common/json/StrictJsonTypesConfig.java` | A `JsonMapperBuilderCustomizer`. Coercion from Integer, Float and Boolean into `LogicalType.Textual` and `LogicalType.Enum` is set to `Fail`, and `EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS` is enabled |
| `group/GroupLock.java` | Steps 1 and 2 of ADR-007, used by membership changes and by invite create and revoke |
| `group/Invite.java` | Entity for `invites` (V1 lines 40–52). Never inserted through JPA; loaded only to revoke |
| `group/InviteRepository.java` | The insert, list, revoke lookup, join step 1 and join step 2 queries |
| `group/InviteCode.java` | Alphabet, length, `normalize` (the ADR-007 join input rule) |
| `group/InviteCodeGenerator.java` | `@Component("inviteCodeGenerator")`: 10 characters from `SecureRandom` |
| `group/InviteService.java` | Create, list, revoke, join; `LIFETIME = Duration.ofDays(7)`, `MAX_ATTEMPTS = 3` |
| `group/InviteController.java` | The four endpoints of the ADR-007 invites table |
| `group/InviteResponse.java`, `JoinRequest.java` | Records |

Tests:

| File (tests) | Covers |
|---|---|
| `support/ForcedInviteCodes` | A queue of forced codes, falling back to the real generator |
| `group/GroupLockTestSupport` | Holder, pool, `submit`, `result`, `awaitBlockedBy` (moved from `MembershipLockTest`) |
| `group/InviteCodeTest` (5) | Generator: 10 000 codes, all 32 characters seen. Normalization accepts and rejects the cases in the plan |
| `group/CreateInviteTest` (5) | 201, `Location`, STRICT body, microsecond truncation, the row. A request body is ignored. One collision. Three collisions give 500. The cascade when the only member leaves |
| `group/ListInvitesTest` (3) | Usable only; order `created_at desc, id desc` with a tie; `expires_at` = now not listed, now + 1 µs listed; revoked and other groups' invites not listed |
| `group/RevokeInviteTest` (7) | 204 with `revoked_at` = now; a second revoke keeps the first time; an expired invite; another group's invite gives 404; a missing id gives 404; `GET` on the `Location` gives 405; non-numeric ids give 400 |
| `group/InviteAccessTest` (7) | BR-01 for create, list and revoke. BR-02: MEMBER gets 403 on all three, 403 comes before 404, ADMIN succeeds |
| `group/JoinTest` (9) | Join as MEMBER; lower case, hyphens, spaces, O/I/L; reusable codes; members join again; one 404 for unknown, revoked and expired, each with its cause removed; a member with an expired code; NUL; missing or null gives 400; non-string gives 400 |
| `group/InviteLogTest` (2) | No code in the output of create, a successful join, a 404 join, or the collision 500 |
| `group/InviteLockTest` (11) | Join waits; group deleted (404) or deletion rolled back (200); revoke committed (404) or rolled back (200); double tap; a join in flight against the only member leaving (409, or 204 after a rollback); create and revoke wait; a non-member does not wait |

## Facts, with sources (checked at the plan)
| Fact | Source |
|---|---|
| Boot 4.2.0 manages Jackson 3.1.8, Hibernate 7.4.15.Final, Spring Framework 7.1.0, Spring Data 2026.1.0 (spring-data-jpa 4.2.0) and logback 1.6.6 | `spring-boot-dependencies-4.2.0.pom` (https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom) |
| Read Committed: "the second updater will ignore the row if the first updater deleted it". `nodeLockRows.c` `case TM_Deleted:` has "/* tuple was deleted so don't return it */ goto lnext;" | https://www.postgresql.org/docs/18/transaction-iso.html ; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/nodeLockRows.c |
| Joined rows that are not locked are as of the statement's start. The docs say the statement "does not see effects of those commands on other rows". EvalPlanQual runs only `if (tmfd.traversed)` (the locked row itself was updated), and then reuses "the same rows from these relations that were joined" | same docs page; `nodeLockRows.c`; https://raw.githubusercontent.com/postgres/postgres/REL_18_STABLE/src/backend/executor/README |
| FOR UPDATE conflicts with the FOR KEY SHARE that a foreign key check takes (`FOR KEY SHARE OF x`) | https://www.postgresql.org/docs/18/explicit-locking.html ; `ri_triggers.c` REL_18_STABLE |
| `ON CONFLICT DO NOTHING` returns no row. An error aborts the transaction | https://www.postgresql.org/docs/18/sql-insert.html ; https://www.postgresql.org/docs/18/tutorial-transactions.html |
| A native `INSERT … RETURNING` through a Spring Data `@Query` without `@Modifying` returns `Optional<Long>`: `SingleEntityExecution` → `getSingleResultOrNull()`, and Hibernate `NativeQueryImpl.doList` → `executeQuery()`. **This comes from source only, with no Hibernate doc.** The tests confirm it (`CreateInviteTest`, emitted SQL below) | spring-data-jpa 4.2.0 `AbstractJpaQuery`/`JpaQueryExecution`; hibernate-orm 7.4.15 `NativeQueryImpl` |
| Jackson 3.1.8, String: `_parseString` asks `findCoercionAction(LogicalType.Textual, …)` for int, float and boolean; the default is `TryConvert`. `ALLOW_COERCION_OF_SCALARS` does not cover Textual | jackson-databind `jackson-databind-3.1.8`: `StdDeserializer`, `CoercionConfigs`, `MapperFeature` |
| Jackson 3.1.8, Enum: an integer goes to `_fromInteger` → `findCoercionAction(…, Integer)`. `EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS` is "disabled by default". Float and boolean go to `handleUnexpectedToken` and already failed before this step. A numeric string goes to `_deserializeAltString`, where the index is used only `if (!ctxt.isEnabled(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS) …)`; otherwise it reaches `handleWeirdStringValue`, the same line as `"OWNER"` | `deser/jdk/EnumDeserializer.java`, `cfg/EnumFeature.java`, `DeserializationContext.java` (same tag) |
| `MapperBuilder.withCoercionConfig(LogicalType, Consumer<MutableCoercionConfig>)`. A per-type config wins over the defaults | `cfg/MapperBuilder.java`, `cfg/CoercionConfigs.java` |
| Boot `JsonMapperBuilderCustomizer` is applied by `JacksonAutoConfiguration.jsonMapperBuilder`. MVC's converter uses the `JsonMapper` bean | local `spring-boot-jackson-4.2.0-sources.jar`, `spring-boot-http-converter-4.2.0-sources.jar` (`JacksonHttpMessageConvertersConfiguration` l.43/74) |
| `OutputCaptureExtension` in `org.springframework.boot.test.system` captures System.out/err. `InviteLogTest` asserts the captured "500: unhandled exception" line, which proves capture works | spring-boot v4.2.0 |
| `@TestBean`: a static factory; the return type must be compatible with the field type; superclass fields are found | https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-testbean.html |

## Emitted lock SQL
From the test log, run with `-Dlogging.level.org.hibernate.SQL=DEBUG`, `InviteLockTest` (revoke race, create waits, revoke waits):
```
-- create (pool-4): step 1, step 2, then the insert
16:13:08.130 select m.role from memberships m join groups g on g.id = m.group_id
             where m.group_id = ? and m.user_id = ?
             for update of g
             select m.role from memberships m where m.group_id = ? and m.user_id = ?
16:13:08.161 insert into invites (group_id, code, created_by, created_at, expires_at)
             values (?, ?, ?, ?, ?)
             on conflict (code) do nothing
             returning id
-- revoke (pool-3): step 1, step 2, the lookup in the group, then the update
16:13:07.937 select m.role from memberships m join groups g ... for update of g
             select m.role from memberships m where m.group_id = ? and m.user_id = ?
16:13:08.028 select i1_0.id,i1_0.code,... from invites i1_0 where i1_0.id=? and i1_0.group_id=?
16:13:08.037 update invites set revoked_at=? where id=?
-- join, revoke race (pool-5)
16:13:08.249 select i.group_id from invites i join groups g on g.id = i.group_id
             where i.code = ?
             for update of g
16:13:08.270 select i.id from invites i
             where i.code = ? and i.revoked_at is null and i.expires_at > ?
```
- Both locking statements are the native text, unchanged: `for update of g`.
- In the revoke race, join step 2 started 21 ms after step 1, once the holder's commit released the lock. It found no row, so the request ended with 404 and no further statement (no membership read, no insert).

## SQL that touches group or invite data (membership or invite in the SQL)
- **Create and revoke:**
  - step 1 locks through the caller's membership (a non-member locks nothing);
  - step 2 reads the caller's membership again;
  - then comes the ADMIN check;
  - then the insert, or the lookup `id = ? and group_id = ?`.
- **List:** the caller's role (`findCallerRole`, membership in the `where`), then the usable invites of that group.
- **Join:**
  - step 1 locks the group through the invite (the group comes only from the invite);
  - step 2 reads the invite again (usable only);
  - step 3 reads the caller's membership;
  - step 4 inserts the membership;
  - the response is `GroupRepository.findForCaller`, which joins the caller's membership.

## Tests
All 52 new tests pass. Every negative test asserts:
- the status and the STRICT Problem Details body;
- an unchanged database (`state(..)`, which now includes invites);
- that the same request with only that cause removed succeeds.

Tests added beyond the plan's list:
- `InviteLockTest`: rollback variants for the deleted group (200) and the only member leaving (204, group deleted).
- `RevokeInviteTest`: a missing invite id for an ADMIN (404), and non-numeric ids.
- `CreateInviteTest`: microsecond truncation of `createdAt`/`expiresAt` (the clock at +123 456 789 ns).
- `{"role":1.0}`, `{"name":1.5}` and `{"code":1.5}` as extra wrong-type cases.

## Mutations (ADR-016)
Method: `scratchpad/mutate1d.ps1`, as in 1c.
- Each mutation is a literal replacement that must match exactly once.
- Only the named tests run (`.\mvnw.cmd -B test -Dtest=…`).
- The original bytes are restored, `LastWriteTime` is reset, and the SHA-256 is checked against the original (every check passed).

| # | Mutation | Failed test | Effect |
|---|---|---|---|
| M1 | Lock query (shared by create, revoke and membership changes): `(m.user_id = :caller or true) … limit 1` | `InviteLockTest.br01_nonMemberCreate_doesNotWaitForTheGroupLock_404`, `MembershipLockTest.br01_nonMember_…` | The non-member's request waited on the holder ("did not complete within 10 s") |
| M2 | List role query: `(m.user_id = :caller or m.role = 'ADMIN') order by m.role limit 1` | `InviteAccessTest.br01_list_nonMember404…` | 200 with the group's codes instead of 404 |
| M3 | ADMIN check removed in create | `InviteAccessTest.br02_memberCreates_403…` | 201 instead of 403 (an invite was inserted) |
| M4 | ADMIN check removed in list | `InviteAccessTest.br02_memberLists_403…` | 200 instead of 403 (the MEMBER saw the codes) |
| M5 | ADMIN check removed in revoke | `InviteAccessTest.br02_memberRevokes_403…`, `br02_memberRevokesAMissingInvite_403BeforeThe404…` | 204 instead of 403 (revoked); 404 instead of 403 (order of errors) |
| M6 | Revoke lookup: `(i.groupId = :groupId or true)` | `RevokeInviteTest.adr007_anotherGroupsInviteId_404…` | 204 instead of 404: group B's invite was revoked through group A's path |
| M7 | Join step 2: `(i.revoked_at is null or true)` | `JoinTest.adr007_unknownRevokedExpired…` | 200 instead of 404 for the revoked code (a membership was written) |
| M8 | Join step 2: `(i.expires_at > :now or true)` | `JoinTest.adr007_unknownRevokedExpired…`, `adr007_memberWithAnExpiredCode…` | 200 instead of 404 for the expired code |
| M9 | Join step 2 removed | `InviteLockTest.adr007_inviteRevokedWhileJoinWaits_404…` | 200 instead of 404: the revoke committed while the join waited, and the stale row from step 1 let it join |
| M10 | `for update of g` removed from join step 1 | `InviteLockTest` `groupDeleted…`, `doubleTap…`, `inviteRevoked…` | Deleted group: 500 (`memberships_group_id_fkey`). Double tap: 500 (`uq_memberships_group_user`). Revoke race: 200. These are exactly the failures ADR-007 names as the reason for the lock |
| M11 | `@Bean` removed from `strictJsonTypes()` | `MemberChangesTest.adr005_numericOrBooleanRole…`, `CreateGroupTest.adr005_numericOrBooleanName…`, `JoinTest.adr005_codeNotAJsonString…` | 200 for `{"role":0}` (the MEMBER promoted to ADMIN); 201 for `{"name":123}`; 200 for the numeric code (joined) |
| M12 | Only the `.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)` line removed | `MemberChangesTest.adr005_numericStringRole…` | 200 for `{"role":"0"}` (read as index 0 = ADMIN) |

## Differences from the plan or prompt, and notes
1. **Mutations use `(condition or true)` instead of deleting the condition.** This applies to M1, M2, M6, M7 and M8. It keeps every named parameter bound, because Spring Data refuses a query method whose `@Param` is not in the query, which would make the context fail rather than show the effect. The effect is the same as removing the condition.
2. **M2 mutates the shared `findCallerRole` query.** List reuses the 1c role query (no copy), so that query is also step 2 of every change and join step 3. Only the list test was run for M2.
3. **"Spaces" in the join rule means U+0020 only.** A tab or a no-break space is not removed, so it fails the alphabet check and gives 404 (`InviteCodeTest`). `ı` (U+0131) upper-cases to `I` with `Locale.ROOT` and then reads as `1`. This follows the ADR-007 order, and a test documents it.
4. **Two facts rest on source, not docs:**
   - Hibernate returning rows from a native `INSERT … RETURNING`;
   - the exception class from `weirdStringException`, which the fetch only summarised.
   The tests confirm both: the insert works, and `{"role":"0"}` gives 400.
5. **`docs/decisions.md` was not changed.** ADR-007 still says "invites Planned (step 1d)". The 1c pattern was a separate docs commit after the step, so this is left for you.
6. **The strict JSON customizer affects all request bodies.** Today those are `name`, `role` and `code`. Response serialization, springdoc and the token checks (Nimbus) do not use it.
7. Warnings are unchanged from 1c (Mockito self-attaching; springdoc docs on by default).

## Open points for you
- Note 1 (the form of the mutations) and note 3 (U+0020 only, and `ı`) are my readings. Please confirm them, or record a different choice in an ADR.
- The ADR-007 status update for invites (note 5).
