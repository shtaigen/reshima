# Step 1b report: Firebase authentication, user provisioning, Problem Details

Date: 2026-12-08. The plan went through 4 revisions. Its open questions were decided in commits 14c7a7c and 8984ae3 (ADR-005, ADR-006); revision 4 was approved with five changes. Nothing committed or pushed. `prompts/1b-plan.md` was not written by me (you copy the plan file).

## Result
- `.\mvnw.cmd -B clean verify` in `backend/`: **BUILD SUCCESS, 109 tests, 0 failures, 0 errors**.
- Timing class `JwksCacheTimingTest`: **5 of 5 separate runs green**. Margins are listed below.
- Mutations (ADR-016): **11 of 11 killed**, each by the test that checks its effect. M9 survived its first run, which exposed a weak test; the test was fixed and M9 is now killed by two tests (details below).
- The first `verify` failed only because Docker Desktop was not running (Testcontainers: "Could not find a valid Docker environment"). The unit tests passed even then.

## Files changed
| File | Change |
|---|---|
| `backend/pom.xml` | `spring-boot-starter-security-oauth2-resource-server`; test: `spring-boot-starter-security-oauth2-resource-server-test`, `spring-boot-starter-webmvc-test`. No Firebase Admin SDK |
| `backend/src/main/resources/application.yml` | `spring.jackson.deserialization.accept-float-as-int: false` (ADR-005); `reshima.firebase.project-id: reshima-1` (ADR-006) |
| `ReshimaApplication.java` | `@ConfigurationPropertiesScan` |
| `ApplicationContextTest.java` | Javadoc: `ddl-auto: validate` now compares the `User` entity |
| `backend/CLAUDE.md` | Section "Security and errors": decoder only through `FirebaseJwtDecoders`, validators never throw, `CurrentUser`, texts only from `Problems`/`ProblemTexts`, tests without network |

## Files created
Main code (`io.github.shtaigen.reshima`):

| File | Purpose |
|---|---|
| `common/security/FirebaseProperties.java` | `reshima.firebase.project-id`, `@NotBlank` |
| `common/security/FirebaseJwtDecoders.java` | `JWK_SET_URL`, the factory (JWK source, RS256, converter, validator chain), the production constants (cache 5 min, refresh timeout 15 s, rate limit 30 s, skew 60 s) |
| `common/security/RateLimitAsNoKeyJwkSource.java` | Turns a rate-limited fetch into 401 only while an unexpired JWK Set is cached; otherwise rethrows (503) |
| `common/security/FirebaseTimesValidator.java` | `iat` and `auth_time` present, not in the future (60 s); `auth_time` only as a JSON number; never throws |
| `common/security/FirebaseSubjectValidator.java` | Raw `sub` is a string, not blank, ≤ 128 code points; never throws |
| `common/security/SecurityConfig.java` | Stateless, CSRF off, API docs open, `anyRequest().authenticated()`, entry point, access-denied handler, failure handler on the bearer filter (via `withObjectPostProcessor`), `firebaseJwksRetriever` (2 s / 2 s / 51 200 bytes), `JwtDecoder` bean |
| `common/error/ProblemTexts.java` | The ADR-005 `detail` texts |
| `common/error/Problems.java` | Body builder: no `type`, `title` = reason phrase, fixed `detail` |
| `common/error/ProblemDetailsResponseWriter.java` | Writes Problem Details from the security filters with the same converter type as Spring MVC |
| `common/error/ApiExceptionHandler.java` | `@RestControllerAdvice extends ResponseEntityExceptionHandler`: fixed body per status, `errors[{field, message}]` for bean and parameter validation, catch-all 500 |
| `common/error/ProblemDetailsAuthenticationEntryPoint.java` | 401, `WWW-Authenticate: Bearer`, reason at DEBUG |
| `common/error/ProblemDetailsAuthenticationFailureHandler.java` | `AuthenticationServiceException` → 503 (WARN); anything else → entry point (401) |
| `common/error/ProblemDetailsAccessDeniedHandler.java` | 403 (INFO) |
| `user/User.java`, `user/UserRepository.java` | Entity for `users`; `findByFirebaseUid`; native `insert … on conflict (firebase_uid) do nothing` |
| `user/UserProvisioning.java` | Pure email and display-name rules |
| `user/UserService.java` | `resolve(Jwt)` → `CurrentUser` (find; else insert-on-conflict + select; update when changed) |
| `user/CurrentUser.java`, `user/CurrentUserArgumentResolver.java`, `user/UserWebConfig.java` | The caller as a controller parameter (ADR-006) |
| `user/MeController.java`, `user/MeResponse.java` | `GET /api/me` → `{id, email, displayName}` |

Test code (`io.github.shtaigen.reshima`):

| File | Purpose |
|---|---|
| `support/TestJwt.java` | RSA keys (default, same `kid` with another key, rotated), raw-JSON token builder, HS256 and `alg: none` variants |
| `support/FakeJwksRetriever.java` | Serves the test JWK Set only at the production URL; counts fetches; simulates an outage |
| `support/ApiTest.java` | `@SpringBootTest` + MockMvc + Testcontainers; `@TestBean` replaces only `firebaseJwksRetriever` |
| `common/security/TokenValidationTest.java` (30) | Every ADR-006 check through the filter chain, plus wrong claim types |
| `common/security/FirebaseValidatorsTest.java` (8) | Our validators: failure for odd types, never throw |
| `common/security/FirebaseJwtDecoderTest.java` (9) | Factory without Spring: URL, no fetch at build, issuer/audience from the id, cache, rotation, rate limit, wrong types before any fetch, `iat` missing |
| `common/security/JwksAvailabilityTest.java` (3) | 503 versus 401 through MockMvc with the production bean |
| `common/security/JwksCacheTimingTest.java` (3) | Expired cache plus outage, rate-limited unknown `kid`, production constants |
| `user/UserProvisioningTest.java` (13), `user/MeEndpointTest.java` (8) | Provisioning rules; `/api/me` end to end, concurrency, API docs |
| `common/error/ProblemDetailsTest.java` (9) + `ProblemDetailsTestController.java` | Every MVC error case (test-only controller at `/api/test/problems`) |
| `common/error/ProblemDetailsAccessDeniedHandlerTest.java` (1) | 403 body |

## Versions and facts, with sources
The plan (revision 4) lists the facts checked before implementation, with URLs. Versions resolved by Maven: Spring Security **7.2.0**, Nimbus JOSE+JWT **10.9.1**, Spring Framework **7.1.0**, `spring-security-test` 7.2.0 (`dependency:list`).

These were checked during implementation in the source jars (Maven Central `-sources.jar`, the same versions):

| Fact | Source (file, line) |
|---|---|
| `JwkSourceJwtDecoderBuilder` has `jwsAlgorithm` (L877), `jwsAlgorithms` (L891) and `jwtProcessorCustomizer` (L905). `processor()` sets a no-op `JWTClaimsSetVerifier` (L929). The default algorithm is RS256 (L852) | spring-security-oauth2-jose 7.2.0 `NimbusJwtDecoder.java`; https://github.com/spring-projects/spring-security/blob/7.2.0/oauth2/oauth2-jose/src/main/java/org/springframework/security/oauth2/jwt/NimbusJwtDecoder.java |
| `decode` → `createJwt` (try with catches for `RemoteKeySourceException` → `JwtException`, `JOSEException` → `JwtException`, `Exception` → `BadJwtException`; L162–193) → `validateJwt` (no try, L195–203) | same file |
| `withObjectPostProcessor(ObjectPostProcessor<?>)` | spring-security-config 7.2.0 `AbstractHttpConfigurer.java` L54 |
| `ObjectPostProcessor` is in `org.springframework.security.config` | spring-security-config 7.2.0 |
| `JwtAuthenticationProvider`: `BadJwtException` → `InvalidBearerTokenException` (L102), `JwtException` → `AuthenticationServiceException` (L107) | spring-security-oauth2-resource-server 7.2.0 |
| `BearerTokenAuthenticationFilter` default failure handler (L91); `setAuthenticationFailureHandler` (L286) | same jar |
| `RemoteJWKSet.DEFAULT_HTTP_SIZE_LIMIT = 50 * 1024` (L100). "50 KB" in ADR-006 = 51 200 bytes | nimbus-jose-jwt 10.9.1 |
| `JWKSourceBuilder.cache(long, long)` sets caching on (L219). `refreshAheadCache(false)` (L271), `retrying(boolean)` (L431), `outageTolerant(boolean)` (L475) | nimbus-jose-jwt 10.9.1 `JWKSourceBuilder.java` |
| `MappedJwtClaimSetConverter.convert` returns a new `HashMap` and fills a missing `iat` with `exp − 1 s` (L154, L166–167) | spring-security-oauth2-jose 7.2.0 |
| `JwtTimestampValidator.setAllowEmptyExpiryClaim` (since 7.0, L82); `allowEmptyExpiryClaim = true` by default (L58) | same jar |
| `ProblemDetail.type` is unset by default ("assumed to be about:blank"). `ProblemDetailJacksonMixin` is `@JsonInclude(NON_EMPTY)`, so `type` is omitted | spring-web 7.1.0 `ProblemDetail.java`, `ProblemDetailJacksonMixin.java` |
| `new JacksonJsonHttpMessageConverter()` registers the mixin (L73–85) | spring-web 7.1.0 |
| `ResponseEntityExceptionHandler.handleHttpRequestMethodNotSupported` logs to `PageNotFound` at WARN (L226) | spring-webmvc 7.1.0 |
| `@AutoConfigureMockMvc` is in `org.springframework.boot.webmvc.test.autoconfigure` | spring-boot-webmvc-test 4.2.0 |
| springdoc hides the `CurrentUser` parameter with `@Parameter(hidden = true)` | verified by `MeEndpointTest.adr006_apiDocs_open_withoutTheCurrentUserParameter` |
| Spring MVC 7.1 does not add `instance` to Problem Details | verified by the STRICT JSON assertions (bodies are exactly `title`, `status`, `detail`) |

## Tests
All tests pass in the final `clean verify`. Test names carry the IDs (ADR-005, ADR-006, FR-01, NFR-03).

- **TokenValidationTest (30):** decoder bean is the Firebase one for `reshima-1`; valid token; no token; unknown path without a token (also outside `/api`); malformed; wrong signature; HS256; `alg: none`; `exp` past; `exp` within skew → 200; `exp` missing; `nbf` future; `iat` future; `iat` missing; `auth_time` missing; `auth_time` future; wrong `iss`; wrong `aud`; `sub` missing; `sub` blank; `sub` 129 vs 128 code points.
  - Wrong types: `iat`/`exp`/`nbf` as strings; `auth_time` as a numeric string, `"abc"` and `true`; `sub` as a number; `aud` as an object; `iss` as a number.
  - Every rejection asserts 401, `WWW-Authenticate: Bearer`, `application/problem+json` and the same STRICT body. Every rejection also sends the token with only that claim fixed and gets 200.
- **FirebaseJwtDecoderTest (9):** see the files table.
  - Wrong types that Nimbus rejects make **0 JWKS fetches**.
  - The wrong-type assertion with "no fetch" is here, not in `TokenValidationTest`. The shared API context has a cache that may expire mid-test, so a fresh decoder is needed for a reliable fetch count.
- **JwksAvailabilityTest (3), production bean through MockMvc:**
  - Outage from the start: 4 requests → all 503, exactly 2 fetches. Recovery inside the window → still 503, no fetch.
  - Unknown `kid` with an unexpired cached set → 401, 401, no 3rd fetch, the known `kid` → 200.
  - Unknown `kid`, fetch fails → 503.
  - The 503 body is STRICT. It contains no URL, no exception text and no token.
- **JwksCacheTimingTest (3):** expired cache plus outage longer than two fetches → `JwtException`, not `BadJwtException` (503), 3 attempts and 2 fetches, then recovery after the window. Rate-limited unknown `kid` → `BadJwtException`. Constants are 5 min and 30 s.
- **FirebaseValidatorsTest (8), UserProvisioningTest (13), MeEndpointTest (8), ProblemDetailsTest (9), ProblemDetailsAccessDeniedHandlerTest (1):** as in the plan.
  - `MeEndpointTest`: 8 concurrent first requests → all 200, one row. Unknown path with a token → 404 and no `users` row. API docs reachable without a token.
  - `ProblemDetailsTest` also covers parameter validation (`@Min` on a `@RequestParam`) → 400 with `errors[{field:"n"}]`.

## Timing class, 5 separate runs
`.\mvnw.cmd -B surefire:test -Dtest=JwksCacheTimingTest -Dsurefire.rerunFailingTestsCount=0`, five times. There is also one run in each full `verify`. Required margin: ≥ 500 ms.

| Run | Result | Cache expired before attempt 1 | Window 2 left after attempt 3 | Rate-limit test: window left |
|---|---|---|---|---|
| 1 | 3/3 pass | 505 ms | 993 ms | 877 ms |
| 2 | 3/3 pass | 502 ms | 993 ms | 862 ms |
| 3 | 3/3 pass | 505 ms | 993 ms | 875 ms |
| 4 | 3/3 pass | 508 ms | 993 ms | 862 ms |
| 5 | 3/3 pass | 511 ms | 994 ms | 876 ms |

The "cache expired" margin is the designed one: the test sleeps until 500 ms past the latest possible expiry. It is measured from an upper bound, so the real margin is at least this. The test takes about 4–5 s.

## Mutations (ADR-016)
Method:
- A script edits one source file with a regex that must match exactly once.
- It runs only the named tests with `.\mvnw.cmd -B test -Dtest=…`. Every run recompiled all 23 main sources, so each mutant was tested alone.
- It restores the original bytes and compares SHA-256 hashes with the backup.

| # | Mutation | Test that failed | Effect |
|---|---|---|---|
| M1 | Remove `FirebaseSubjectValidator` | `subMissing`, `subBlank`, `sub129…`, `subAsNumber` | 200 (blank, number) or 500 (missing, 129: the row insert fails) instead of 401 |
| M2 | Remove `FirebaseTimesValidator` | `iatInFuture`, `iatMissing`, `authTimeMissing`, `authTimeInFuture`, 3 × `authTimeAs…` | 200 instead of 401 (7/7) |
| M3 | Remove `JwtAudienceValidator` | `wrongAudience` | 200 instead of 401 |
| M4 | Remove `JwtIssuerValidator` | `wrongIssuer` | 200 instead of 401 |
| M5 | Remove the `RateLimitAsNoKeyJwkSource` wrapper | `JwksAvailabilityTest…rateLimited_401`; `FirebaseJwtDecoderTest.adr006_rateLimit…` | 503 instead of 401; `JwtException` instead of `BadJwtException` |
| M6 | On `RateLimitReachedException` always `return List.of()` | `JwksAvailabilityTest.adr005_outageFromTheStart…`; `JwksCacheTimingTest.adr006_expiredCache…` | 401 instead of 503 (request 3); attempt 3 gave `BadJwtException` |
| M7 | On `RateLimitReachedException` always rethrow | same as M5 | 503 instead of 401 |
| M8 | `.rateLimited(false)` | both `JwksAvailabilityTest` cases | fetch count assertions failed (a 3rd fetch happened) |
| M9 | Converter without the `iat` wrapper | `TokenValidationTest.adr006_iatMissing_401`; `FirebaseJwtDecoderTest.adr006_iatMissing_expNearNow_rejected` | 200 instead of 401; no exception |
| M10 | Remove `setAllowEmptyExpiryClaim(false)` | `expMissing` | 200 instead of 401 |
| M11 | `FirebaseSubjectValidator` uses `jwt.getSubject()` | `subAsNumber` | 200 instead of 401 |

M9 survived its first run. That was a weak test, not a code bug.
- The old `iatMissing` token had `exp = now + 3600`. Without the wrapper, Spring fills `iat = exp − 1 s`, which is far in the future, so "iat in the future" still gave 401.
- The wrapper matters only when `exp` is within the 60 s skew. The test now uses `exp = now + 30`. A decoder-level test with the same case was added.
- Re-run: M9 killed by both tests. M2 also re-run against the new test: killed.

A pitfall in the restore, now fixed:
- The script restored files with `Copy-Item`, which keeps the old timestamp, so Maven did not recompile the restored source. One later `verify` ran against the leftover M9 class and failed `iatMissing`.
- The mutation runs themselves were not affected: each recompiled all main sources from the mutated source.
- Fix: the script now sets `LastWriteTime` after restoring, and the final run was `clean verify` (109/109 green). All three mutated files match their backups by hash.

## Differences from the plan, and notes
1. **`ProblemDetailsResponseWriter`** is a class the plan did not list. The security handlers run before Spring MVC, so they need their own writer. It uses `JacksonJsonHttpMessageConverter` (which registers Spring's mixin), so 401/403/503 bodies have exactly the MVC shape. The plan's `ProblemDetailsFactory` is named `Problems`.
2. **Statuses without an ADR-005 text** (for example 406 or 413 from the framework) get a body with `title` and `status` but **no `detail`**. I did not invent texts, per ADR-005: "Errors added later get their texts in their own step". 5xx framework errors are logged at ERROR with the stack trace.
3. **405 logging:** Spring logs 405 to `PageNotFound` at WARN. ADR-005 says other handled 4xx are not logged, so `ApiExceptionHandler` overrides `handleHttpRequestMethodNotSupported` without that log. No other framework 4xx logs at WARN (checked in the final build log).
4. **NUL in the display name** (an interpretation of ADR-006):
   - NUL characters are removed from the `name` claim **before** the blank check. A name of only NULs and spaces therefore falls back to the email part or `User`, instead of becoming an empty display name. That matches the ADR's intent (a recognisable name); the literal order would give `""`.
   - The stored email never contains NUL (it is null then), so the fallback needs no NUL handling.
   - Please confirm or change the ADR wording.
5. **Non-string `email`/`name` claims** count as absent (custom claims reach us raw from Nimbus). Not named in the ADR. It follows "never throw" and the email rules.
6. **`JwksAvailabilityTest`** rebuilds the Spring context before each test (`@DirtiesContext(BEFORE_EACH_TEST_METHOD)`). Cache and rate-limit state live inside the production decoder bean, and the plan keeps that bean. Cost: about 10 s and 3 extra PostgreSQL containers per build.
7. **The entry point** is set both on `oauth2ResourceServer` and on `exceptionHandling`, so that a request with no token on any path (including outside `/api`) gets the same 401 body. `TokenValidationTest` checks `/no-api-prefix`.
8. **503 log line** (WARN): the exception class chain plus the innermost message. That is a Nimbus or IO message such as "Couldn't retrieve JWK set from URL: …" (Google's public URL), and never the token. With the rate limit the message is `null`.
9. **`sub` check cost:** one extra Base64 decode and JSON parse per request, as planned.
10. **Warnings in the build, unchanged from 1a:** Mockito self-attaching (JDK warning); springdoc says `/v3/api-docs` and `/swagger-ui.html` are on by default (decided at step 3a). The ERROR and WARN lines in the test log come from tests that trigger 500 and 503 on purpose.
11. **Docker Desktop** was not running at the first `verify`. You started it, and everything after that ran against it.
12. **Git:** only the files above changed. Git warns that LF will become CRLF for the modified files (the same `core.autocrlf` behaviour as before). `.gitignore` unchanged.

## Open points for you
- Confirm the NUL-before-blank-check reading of the ADR-006 display-name rule (note 4).
- From plan revision 4, still to confirm on review: `auth_time` as a numeric string gets 401 (implemented, tested), and the extra mutation M11 (done, killed).
