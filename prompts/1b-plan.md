# Step 1b plan (revision 4): Firebase authentication, user provisioning, Problem Details

Prompt: `prompts/1b-auth.md`. Last line: "End of prompt: step 1b, authentication."

History:
- Revision 1 is `prompts/1b-plan.md` (2026-12-07). Its 8 questions are answered in commit 14c7a7c.
- Revision 2 raised R1–R3. Commit 8984ae3 answers them in ADR-006:
  - R1: at most two fetches per fixed 30 s window, as Nimbus does it;
  - R2: refresh-ahead off; timeouts 2 s connect and 2 s read; size limit 50 KB; retrying and outage tolerance off;
  - the `withJwkSource` wording is fixed;
  - new rule: a rate-limited fetch is 401 only while an unexpired JWK Set is cached; otherwise 503.
- Revision 3 adds that rule, the Nimbus facts it depends on, the tests and a mutation.
- Revision 3 was approved with five changes, which revision 4 applies:
  - claims of the wrong type → 401, never 503 or 500; our validators never throw; one test per case;
  - two more mutations (the `iat` converter wrapper, `setAllowEmptyExpiryClaim(false)`);
  - I do not write `prompts/1b-plan.md` (the developer copies this file);
  - the Q1 row wording is fixed;
  - the sleep-based class runs 5 times, with the margins in the report.

**No open questions are left. After approval I implement. I do not write `prompts/1b-plan.md`.**

## Context
The backend has no security yet. Step 1a added the skeleton, Flyway V1 and CI. Step 1b adds three things:
- The backend accepts only Firebase ID tokens of project `reshima-1` (ADR-006, NFR-01).
- It provisions the caller in `users` (FR-01) and serves `GET /api/me`.
- Every error is RFC 9457 Problem Details with the fixed texts from ADR-005 (NFR-03).

Tests never use the network.

## How the answers changed revision 1
| Rev 1 question | Answer (ADR) | Change in this plan |
|---|---|---|
| Q1 unknown `kid`, no rate limit | ADR-006: own Nimbus `JWKSourceBuilder`, cache 5 min, fetches rate-limited by Nimbus `RateLimitedJWKSetSource` (at most two per fixed 30 s window), `NimbusJwtDecoder.withJwkSource(..)`, RS256 | Decoder factory reworked. The test seam is now a Nimbus `ResourceRetriever` instead of `RestOperations`. The source options are under "Decoder" |
| Q2 texts | ADR-005: `type` omitted, `title` = reason phrase, fixed `detail` per status (400/401/403/404/405/415/500/503) | `ProblemTexts` constants; the tests assert the exact strings |
| Q3 logs | ADR-005: 401 DEBUG, 403 INFO, 503 WARN, 500 ERROR + stack, other 4xx not logged | Applied in the handlers |
| Q4 JWKS outage | ADR-005: 503 "Authentication is temporarily unavailable." from a failure handler on the bearer filter; rate-limited unknown `kid` → 401 | New `ProblemDetailsAuthenticationFailureHandler` and `RateLimitAsNoKeyJwkSource` (below) |
| Q5 other paths | ADR-006: `anyRequest().authenticated()` | Applied; the test checks unknown path without a token → 401, with a token → 404 |
| Q6 provisioning details | ADR-006: last `@`, whole value if no `@`; fallback uses the *stored* email; email null if > 320 code points or contains NUL; all lengths in code points | `UserProvisioning` rules and tests updated |
| Q7 where provisioning runs | ADR-006: `CurrentUser` argument + `HandlerMethodArgumentResolver` | New resolver and `WebMvcConfigurer` |
| Q8 `errors` for unreadable/float/type | ADR-005: no `errors`, only for bean validation | Applied |

## Facts checked
From revision 1 (2026-12-07), still valid:

| Fact | Source |
|---|---|
| Starter `spring-boot-starter-security-oauth2-resource-server` (the old `spring-boot-starter-oauth2-resource-server` is deprecated). Test starters: `spring-boot-starter-security-oauth2-resource-server-test` and `spring-boot-starter-webmvc-test` | https://docs.spring.io/spring-boot/reference/using/build-systems.html |
| The resource-server test starter 4.2.0 brings `spring-boot-starter-security-test` → `spring-security-test` 7.2.0 | POMs at repo1.maven.org (…-security-oauth2-resource-server-test/4.2.0, …-security-test/4.2.0) |
| Boot 4.2.0 manages Spring Security 7.2.0, Framework 7.1.0 and Jackson databind 3.1.8 (`tools.jackson`). Spring Security 7.2.0 uses `nimbus-jose-jwt` 10.9.1 | https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html; https://github.com/spring-projects/spring-security/blob/7.2.0/gradle/libs.versions.toml |
| Property `spring.jackson.deserialization.accept-float-as-int: false`. The pattern is `spring.jackson.deserialization.<feature>`, and a test proves it | https://docs.spring.io/spring-boot/how-to/spring-mvc.html; https://docs.spring.io/spring-boot/appendix/application-properties/index.html |
| Jackson 3 `DeserializationFeature.ACCEPT_FLOAT_AS_INT(true)`: on by default | https://github.com/FasterXML/jackson-databind/blob/3.x/src/main/java/tools/jackson/databind/DeserializationFeature.java |
| Firebase token rules (RS256, exp, iat, auth_time, aud, iss, sub) | https://firebase.google.com/docs/auth/admin/verify-id-tokens |
| Discovery document: issuer `https://securetoken.google.com/reshima-1`, `jwks_uri` `https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com`, RS256 | https://securetoken.google.com/reshima-1/.well-known/openid-configuration (live) |
| `JwtTimestampValidator(Duration)` checks only `exp` and `nbf`. A missing `exp` is allowed by default (`allowEmptyExpiryClaim = true`) | spring-security 7.2.0 `JwtTimestampValidator.java` |
| `JwtIssuerValidator`, `JwtAudienceValidator` and `JwtClaimValidator` exist. `JwtValidators.createDefault()` has no `iss` or `aud` check | 7.2.0 `JwtValidators.java` |
| `MappedJwtClaimSetConverter` fills a missing `iat` as `exp − 1 s` | 7.2.0 `MappedJwtClaimSetConverter.java` |
| `alg: none` → `BadJwtException`. HS256 with only RS256 allowed → Nimbus "no matching key(s)" → `BadJwtException`, with no fetch | 7.2.0 `NimbusJwtDecoder.java`; Nimbus `JWSVerificationKeySelector` |
| `BadJwtException` → `InvalidBearerTokenException` (401). Any other `JwtException` → `AuthenticationServiceException` | 7.2.0 `JwtAuthenticationProvider.java` (`getJwt`) |
| Boot backs off when we define a `JwtDecoder` bean | spring-boot v4.2.0 `JwtDecoderConfiguration.java` |
| `ResponseEntityExceptionHandler` covers 405, 415, 400 validation, 404 (`NoResourceFoundException`), unreadable body. Boot backs off from its own handler when one exists | Framework 7 javadoc; Boot v4.2.0 `WebMvcAutoConfiguration` |
| `@TestBean` exists in Framework 7.1 | https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-testbean.html |

New (2026-12-08):

| Fact | Source |
|---|---|
| `JWKSourceBuilder.create(URL, ResourceRetriever)`, `cache(long ttl, long refreshTimeout)`, `rateLimited(long minTimeInterval)`, `refreshAheadCache(boolean)`, `retrying(boolean)`, `outageTolerant(boolean)`, `build()` exist | https://bitbucket.org/connect2id/nimbus-jose-jwt/raw/10.9.1/src/main/java/com/nimbusds/jose/jwk/source/JWKSourceBuilder.java |
| Builder defaults: caching on, TTL 5 min, refresh timeout 15 s. **Refresh-ahead on** (30 s before expiry, not scheduled, but `build()` creates an executor service). Rate limit on, 30 s. Retrying off. Outage tolerance off. Default retriever: connect 500 ms, read 500 ms, size 50 KB | same file |
| Wrapping order in `build()`: URL source → (retrying) → (outage tolerant) → (health) → `RateLimitedJWKSetSource` → caching or refresh-ahead caching → `JWKSetBasedJWKSource`. Only cache refreshes count against the rate limit | same file |
| `RateLimitedJWKSetSource` allows **two fetches per fixed 30 s window**. Javadoc: "Two invocations per time period are allowed". The window opens at the first fetch. The third fetch in a window throws `RateLimitReachedException` (extends `KeySourceException` extends `JOSEException`) | .../jwk/source/RateLimitedJWKSetSource.java, RateLimitReachedException.java, .../jose/KeySourceException.java |
| `JWKSetBasedJWKSource.get`: if no key matches, it refreshes with `referenceComparison(jwkSet)`. There is no try/catch, so `RateLimitReachedException` reaches the caller. `CachingJWKSetSource.loadJWKSetBlocking` catches only `InterruptedException` | .../JWKSetBasedJWKSource.java, CachingJWKSetSource.java |
| URL source failures: `JWKSetRetrievalException` (IOException) and `JWKSetParseException`, both `JWKSetUnavailableException` → `KeySourceException` | .../URLBasedJWKSetSource.java and the exception files |
| **Failed fetches count against the window.** `RateLimitedJWKSetSource.getJWKSet` updates `nextOpeningTime`/`counter` inside `synchronized (this)` *before* `return getSource().getJWKSet(..)`, so a fetch that throws has already used its slot. In an outage, the third request in a window is rate-limited without a fetch | .../RateLimitedJWKSetSource.java (10.9.1), method `getJWKSet` |
| The real wrapping order from `build()`: `JWKSetBasedJWKSource` → `CachingJWKSetSource` → `RateLimitedJWKSetSource` → URL source. `build()` returns `new JWKSetBasedJWKSource<>(source)` when there is no failover. It throws if the cache TTL is ≤ the rate-limit interval | .../JWKSourceBuilder.java (10.9.1), `build()` |
| `JWKSetBasedJWKSource.getJWKSetSource()` is public. `get(..)` reads `System.currentTimeMillis()` once, calls `getJWKSet(noRefresh, ..)`, and on no match calls `getJWKSet(referenceComparison(set), ..)` | .../JWKSetBasedJWKSource.java (10.9.1) |
| `CachingJWKSetSource.getJWKSet(noRefresh, now, ..)`: a cached set that has not expired is returned **without a fetch**. A null or expired cache → `loadJWKSetBlocking` → upstream (so rate limiter, then fetch). If upstream throws, the old entry stays (not replaced, not cleared), and an expired entry is never returned (no stale keys) | .../CachingJWKSetSource.java (10.9.1); `CachedObject.isValid(t)` = `t < expirationTime` (.../util/cache/CachedObject.java) |
| `AbstractCachingJWKSetSource.getCachedJWKSet()` is **package-private**, so we cannot read the cache directly. We ask through the public `JWKSetSource.getJWKSet(noRefresh, ..)` instead (see Scope item 3) | .../AbstractCachingJWKSetSource.java (10.9.1) |
| `DefaultResourceRetriever(int connectTimeout, int readTimeout, int sizeLimit)` exists. A status outside 200–299 throws `IOException("HTTP <code>: <message>")` → `JWKSetRetrievalException` → 503 | .../jose/util/DefaultResourceRetriever.java (10.9.1) |
| `NimbusJwtDecoder.withJwkSource(JWKSource<SecurityContext>)` (since 7.0) → `JwkSourceJwtDecoderBuilder` | https://github.com/spring-projects/spring-security/blob/7.2.0/oauth2/oauth2-jose/src/main/java/org/springframework/security/oauth2/jwt/NimbusJwtDecoder.java |
| `createJwt`: `RemoteKeySourceException` and any other `JOSEException` (so `RateLimitReachedException` and `JWKSetRetrievalException` too) → plain `JwtException`. Other exceptions, including Nimbus `BadJOSEException` "no matching key(s)" → `BadJwtException` | same file |
| `decode` = `parse` → `createJwt` → `validateJwt`. **`jwtProcessor.process(..)`, `claimSetConverter.convert(..)` and building the `Jwt` all run inside `createJwt`'s try**, whose last `catch (Exception)` → `BadJwtException`. **`validateJwt` has no try**: a validator that *throws* escapes `decode()` unwrapped. `JwtAuthenticationProvider.getJwt` catches only `BadJwtException` and `JwtException`, so such an exception would leave the filter → 500 outside our handlers | 7.2.0 `NimbusJwtDecoder.java` (`decode`, `createJwt`, `validateJwt`); `JwtAuthenticationProvider.java` (`getJwt`) |
| `JwtValidationException extends BadJwtException extends JwtException extends RuntimeException`, so a failed validator result → 401 | 7.2.0 `JwtValidationException.java`, `BadJwtException.java`, `JwtException.java` |
| The builders set `jwtProcessor.setJWTClaimsSetVerifier((claims, context) -> { })`, so Nimbus checks no claims | 7.2.0 `NimbusJwtDecoder.java` |
| Nimbus parses the claims in `DefaultJWTProcessor.process` **before key selection and signature check**. A `ParseException` → `BadJWTException` (extends `BadJOSEException extends Exception`, not `JOSEException`) → `createJwt`'s `catch (Exception)` → `BadJwtException` "Malformed payload" → 401, with no JWKS fetch | Nimbus 10.9.1 `jwt/proc/DefaultJWTProcessor.java` (`extractJWTClaimsSet`), `jose/proc/BadJOSEException.java`, `jwt/proc/BadJWTException.java` |
| `JWTClaimsSet.parse`, registered claims:<br>- `exp`/`nbf`/`iat`: `getEpochSecondAsDate` → `getGeneric(.., Number.class)`, so **a String (even "1700000000") → ParseException**<br>- `iss`, `jti`: `getString`, so a Number → ParseException<br>- `aud`: String → list; List → `getStringList` (non-strings → ParseException); **anything else → `ParseException("Illegal aud claim")`**<br>- **`sub`: a Number is accepted and turned into a String** (comment: "compromise to enable interop with non-compliant libs"); other types → "Illegal sub claim"<br>- custom claims (`auth_time`) are stored **raw** | Nimbus 10.9.1 `jwt/JWTClaimsSet.java` (`parse(Map)`), `jose/util/JSONObjectUtils.java` |
| `ClaimAccessor.getClaimAsInstant` **throws `IllegalArgumentException`** when the value cannot be converted. `ObjectToInstantConverter` returns null for "abc", and also accepts numeric strings and ISO-8601 strings | 7.2.0 `ClaimAccessor.java`, `converter/ObjectToInstantConverter.java` |
| `JwtIssuerValidator`/`JwtAudienceValidator` → `JwtClaimValidator`: `token.getClaim(..)` + a predicate, and a failure *result* on mismatch. `iss` and `aud` reach them already type-checked by Nimbus and converted by Spring | 7.2.0 `JwtIssuerValidator.java`, `JwtAudienceValidator.java`, `JwtClaimValidator.java` |
| `SignedJWT.getPayload().toJSONObject()` returns the raw JSON map (numbers as `Long`/`Double`) and returns null instead of throwing | Nimbus 10.9.1 `jose/Payload.java`, `jwt/SignedJWT.java` |
| The configurer has no public setter for the bearer filter's failure handler. `configure()` creates `BearerTokenAuthenticationFilter` and calls `postProcess(filter)`, so an `ObjectPostProcessor` can set it | .../OAuth2ResourceServerConfigurer.java (7.2.0) |
| `BearerTokenAuthenticationFilter.setAuthenticationFailureHandler(..)` exists. On `AuthenticationException` from `authenticate(..)`, it calls the failure handler. The default is `AuthenticationEntryPointFailureHandler` with `rethrowAuthenticationServiceException = true` | .../BearerTokenAuthenticationFilter.java, .../AuthenticationEntryPointFailureHandler.java (7.2.0) |

To check during implementation and quote in the report:
- the `JwkSourceJwtDecoderBuilder` method list (`jwsAlgorithm`, `jwtProcessorCustomizer`), which I have only from a summary;
- the `withObjectPostProcessor` method name in Security 7.2;
- the cause chain in `JwtAuthenticationProvider` (that `JwtException` becomes `AuthenticationServiceException`);
- the Nimbus size constant (`RemoteJWKSet.DEFAULT_HTTP_SIZE_LIMIT`). "50 KB" is taken as 51 200 bytes, the same as Nimbus's default;
- the `@AutoConfigureMockMvc` package in Boot 4.2;
- springdoc hiding the `CurrentUser` parameter (`@Parameter(hidden = true)` or `SpringDocUtils...addRequestWrapperToIgnore`).

## Scope item 3: unknown `kid`
Revision 1's analysis of Spring's `withJwkSetUri` is unchanged: every unknown `kid` refetches the set, with no rate limit. ADR-006 now replaces that source. With our `JWKSourceBuilder` source:
- Every fetch goes through the rate limiter: the first load, a refresh after expiry, and a refresh for an unknown `kid`. Each 30 s window allows two fetches, and **failed fetches count too**.
- Without a wrapper, every `RateLimitReachedException` becomes `JwtException` → `AuthenticationServiceException` → 503. ADR-006 wants 401 for the unknown-`kid` case only.

**`RateLimitAsNoKeyJwkSource`** (implements `JWKSource<SecurityContext>`, wraps the `JWKSetBasedJWKSource` returned by `build()`):
```
get(selector, ctx):
  try { return delegate.get(selector, ctx); }
  catch (RateLimitReachedException limited) {
    JWKSet cached;
    try { cached = delegate.getJWKSetSource().getJWKSet(noRefresh(), System.currentTimeMillis(), ctx); }
    catch (KeySourceException noUsableSet) { throw limited; }  // no unexpired set → 503
    return selector.select(cached);                             // unexpired set, kid not in it → [] → 401
  }
```
- **Telling the two cases apart.** `getCachedJWKSet()` is package-private, so the wrapper asks the cache through the public `getJWKSet(noRefresh, ..)`:
  - an unexpired cached set comes back with no fetch (`CachingJWKSetSource` returns it at once);
  - a null or expired cache tries to load. That goes through the rate limiter, which is exhausted, so it throws again, and the wrapper rethrows the original exception → 503.
- **Edge case.** If a new window opened in between, the check makes a real fetch:
  - if it succeeds, `select` on the fresh set gives the right answer (the key is there → accepted; absent → 401);
  - if it fails → 503.
- **No stale keys.** An expired set is never used, because Nimbus does not return expired entries.
- **Building it.** `build()` returns a `JWKSetBasedJWKSource` when there is no failover. The factory casts with a check that fails at startup, so a future Nimbus change cannot slip through.
- **Results:**

| JWK cache state | Fetch result | Status |
|---|---|---|
| Unexpired, unknown `kid`, rate limit hit | none | 401 |
| Unexpired, unknown `kid` | fetch fails | 503 |
| Empty or expired | fetch fails | 503 |
| Empty or expired | rate limit hit | 503 |

## Decoder
Public factory: `FirebaseJwtDecoders.create(String projectId, ResourceRetriever retriever)`.
- It calls a package-private overload `create(projectId, retriever, Duration cacheTtl, Duration rateLimitInterval)` with the ADR values, 5 min and 30 s.
- The overload builds `JWKSourceBuilder.create(new URL(JWK_SET_URL), retriever).cache(ttl, 15 s).rateLimited(interval).refreshAheadCache(false).retrying(false).outageTolerant(false).build()`. The last two are the defaults, written out so the code says what ADR-006 says.
- The source is wrapped in `RateLimitAsNoKeyJwkSource` and passed to `NimbusJwtDecoder.withJwkSource(src).jwsAlgorithm(SignatureAlgorithm.RS256)`.
- Then come the claim-set converter and the validator chain below.

The overload exists only so that a test can let the cache expire in about 2 s. A test checks that the public factory passes 5 min and 30 s.

Production passes the `firebaseJwksRetriever` bean = `new DefaultResourceRetriever(2000, 2000, 51200)` (ADR-006: 2 s, 2 s, 50 KB). Tests pass a fake retriever. `build()` fetches nothing.

## Validator chain (one `DelegatingOAuth2TokenValidator`)
| # | Check | Implementation | ADR-006 line |
|---|---|---|---|
| 0 | Signature RS256 only, key by `kid` from the fixed URL | decoder (above), not a validator | "signature RS256 only, key by `kid` from the JWK Set …" |
| 1 | `exp` present and in the future, `nbf` not in the future, 60 s skew | `JwtTimestampValidator(Duration.ofSeconds(60))` + `setAllowEmptyExpiryClaim(false)` | "`exp` in the future, `nbf` (if present) … `JwtTimestampValidator`, clock skew 60 s" |
| 2 | `iss` = `https://securetoken.google.com/` + project id | `JwtIssuerValidator` | "`iss` = …" |
| 3 | `aud` contains project id | `JwtAudienceValidator` | "`aud` contains `reshima-1`" |
| 4 | `iat`, `auth_time` present, not after now + 60 s | ours: `FirebaseTimesValidator` | "`iat` and `auth_time` present and not in the future (60 s skew)" |
| 5 | `sub` present, not blank, ≤ 128 code points | ours: `FirebaseSubjectValidator` | "`sub` present, not blank, at most 128 characters" + "All lengths … in code points" |

The claim-set converter is unchanged from revision 1: Spring's default converter, wrapped so that an `iat` the token did not contain is removed again.

### Claims of the wrong type → always 401 (ADR-006: any failed check → 401)
Where each case is caught (facts above):

| Claim | Where it fails | Result |
|---|---|---|
| `exp`, `nbf`, `iat` as a String (also a numeric string) | Nimbus `JWTClaimsSet.parse` → `ParseException`, inside `createJwt` | `BadJwtException` → 401, before any JWKS fetch |
| `iss` as a Number | Nimbus `getString` → `ParseException` | 401 |
| `aud` as an object | Nimbus "Illegal aud claim" | 401 |
| `sub` as a Number | **Nimbus turns it into a String, so it would pass.** Our `FirebaseSubjectValidator` checks the raw type | failure result → 401 |
| `auth_time` as a non-numeric String, a numeric String, a boolean or an object | Nimbus keeps it raw. Our `FirebaseTimesValidator` accepts only a JSON `Number` | failure result → 401 |

Rules for our two validators:
- **They never throw.**
  - They read nothing through `getClaimAsInstant`/`getClaimAs*`, which can throw (an `auth_time` of "abc" through `getClaimAsInstant` would escape `decode()` → 500).
  - `FirebaseTimesValidator`:
    - `iat` comes from `jwt.getIssuedAt()`, which is already an `Instant` set by the converter, or absent;
    - `auth_time` comes from `jwt.getClaims().get("auth_time")` with `instanceof Number n` → `Instant.ofEpochSecond(n.longValue())`;
    - any other type is a failure.
  - `FirebaseSubjectValidator`: the raw `sub` comes from `SignedJWT.parse(jwt.getTokenValue()).getPayload().toJSONObject()`. The signature is already verified at this point. It must be `instanceof String`, not blank, and ≤ 128 code points. A `ParseException` or null map is a failure.
  - Each `validate` body also has a final `catch (RuntimeException e)` → failure result (the class name is logged at DEBUG).
- **Cost of the `sub` check:** one extra Base64 decode and JSON parse per request. That is the only way to see the raw type, because Nimbus converts it before Spring's converter runs.
- Spring's own validators (timestamp, issuer, audience) receive values that Nimbus has already type-checked and Spring has converted, so they cannot meet a wrong type.

## Files
**Changed**
- `backend/pom.xml`: add `spring-boot-starter-security-oauth2-resource-server`; test scope `spring-boot-starter-security-oauth2-resource-server-test` and `spring-boot-starter-webmvc-test`. Nimbus comes transitively (10.9.1). No Firebase Admin SDK.
- `application.yml`: `reshima.firebase.project-id: reshima-1`; `spring.jackson.deserialization.accept-float-as-int: false`.
- `ReshimaApplication.java`: `@ConfigurationPropertiesScan`. `ApplicationContextTest.java`: javadoc.
- `backend/CLAUDE.md`: short "Security and errors" section pointing to ADR-005 and ADR-006:
  - our own decoder and JWK source, no network in tests;
  - `CurrentUser` for the caller;
  - fixed `detail` texts, no messages, input values or tokens in bodies or logs.

**Created (main, `io.github.shtaigen.reshima`)**

`common/security/`
- `FirebaseProperties`: record, `projectId` not blank.
- `FirebaseJwtDecoders`: `JWK_SET_URL`, the factory, the converter.
- `RateLimitAsNoKeyJwkSource`.
- `FirebaseTimesValidator` and `FirebaseSubjectValidator`.
- `SecurityConfig`:
  - stateless, CSRF off;
  - `/v3/api-docs/**` and `/swagger-ui/**` `permitAll`, `anyRequest().authenticated()`;
  - `oauth2ResourceServer` with our entry point and access-denied handler;
  - an `ObjectPostProcessor<BearerTokenAuthenticationFilter>` that sets our failure handler;
  - a `ResourceRetriever firebaseJwksRetriever` bean and the `JwtDecoder` bean.

`common/error/`
- `ProblemTexts`: the ADR-005 `detail` constants.
- `ProblemDetailsFactory`: builds a body with `title` = reason phrase and no `type`.
- `ApiExceptionHandler`: `@RestControllerAdvice extends ResponseEntityExceptionHandler`.
  - It overrides `handleExceptionInternal`, so every framework error gets the fixed `detail` for its status.
  - `MethodArgumentNotValidException` and `HandlerMethodValidationException` → 400 with `errors[{field, message}]`.
  - The catch-all → 500, logged at ERROR.
- `ProblemDetailsAuthenticationEntryPoint`: 401, `WWW-Authenticate: Bearer`, logs the reason at DEBUG (exception class + `OAuth2Error` description, never the token).
- `ProblemDetailsAuthenticationFailureHandler`:
  - `AuthenticationServiceException` → 503, WARN, exception class and message of the Nimbus cause only (URL failure text, no token);
  - anything else → the entry point.
- `ProblemDetailsAccessDeniedHandler`: 403, INFO.

`user/`
- `User` (entity), `UserRepository` (`findByFirebaseUid`, native insert `on conflict (firebase_uid) do nothing`).
- `UserProvisioning`: pure functions with the ADR-006 rules:
  - `email(claim)`: null if absent, > 320 code points or contains NUL.
  - `displayName(nameClaim, storedEmail)`: strip; blank → part of the stored email before its last `@` (the whole value if it has no `@`); blank or no email → `User`; NUL removed; cut to 100 code points without splitting a pair.
- `UserService.resolve(Jwt)`, `@Transactional`: find, else insert-on-conflict + select; update when changed; returns `CurrentUser`.
- `CurrentUser`: record (`id`, `email`, `displayName`).
- `CurrentUserArgumentResolver`: reads the `Jwt` from the `SecurityContext` and calls `UserService`.
- `UserWebConfig`: `WebMvcConfigurer` that registers the resolver.
- `MeController`: `GET /api/me(CurrentUser)` → `MeResponse(id, email, displayName)`.

**Created (test)**

`support/`
- `TestJwt`: key pairs, token builder, HS256 / `alg: none` variants.
- `FakeJwksRetriever`: a `ResourceRetriever` that serves a configurable test JWK Set only for `JWK_SET_URL` and fails any other URL. It counts requests and can be switched to throw `IOException`.
- `ApiTest` base: `@SpringBootTest`, MockMvc, Testcontainers, `@TestBean` for `firebaseJwksRetriever`.

Test classes:
- `TokenValidationTest`, `FirebaseValidatorsTest`, `FirebaseJwtDecoderTest`, `JwksAvailabilityTest`, `JwksCacheTimingTest`;
- `UserProvisioningTest`, `MeEndpointTest`;
- `ProblemDetailsTest` + `ProblemDetailsTestController` (test sources, `/api/test/...`), `ProblemDetailsAccessDeniedHandlerTest`.

## How the production decoder is checked without the network
The decoder bean is the production bean. Only `firebaseJwksRetriever` is replaced.
- **URL:** the fake answers only `JWK_SET_URL`, so a valid token gives 200 only if the URL is right.
- **RS256:** tested with HS256 and `alg: none` tokens.
- **Issuer/audience from the property:** a factory test with `other-project`, plus a context check that the property is `reshima-1`.
- **No fetch at startup:** 0 requests after context start and after `build()`. The first `decode` makes 1 request.

## Tests (names carry ADR-005, ADR-006, FR-01, NFR-03)
**TokenValidationTest:** unchanged from revision 1, with three differences:
- the body asserted is the exact ADR-005 401 body (`title` "Unauthorized", `detail` "Authentication is required.", no `type`);
- `sub` length is counted in code points;
- a new case: unknown path without a token → 401.

**Wrong claim types** (new). Each case asserts 401, the fixed body, no 5xx, and that the fake made no JWKS fetch where Nimbus rejects before key selection. Each also proves its own reason: the same token with that claim as the right type → 200.
- `iat` as a String (`"1700000000"`), `exp` as a String, `nbf` as a String;
- `auth_time` as a numeric String, as a non-numeric String (`"abc"`), as a boolean;
- `sub` as a Number (`12345`);
- `aud` as an object (`{"x":"reshima-1"}`);
- `iss` as a Number.

Every case also proves its own reason (the same token with only that claim fixed → 200).

Unit tests in `FirebaseValidatorsTest`: each of our validators gets `Jwt` objects with `auth_time` of every odd type, and `sub` missing from the raw payload or an unparsable token value. Each returns a failure result and never throws (`assertDoesNotThrow`).

**FirebaseJwtDecoderTest:** URL; no fetch at build; issuer/audience from the property; and the JWK source:
- rotation: a token with a new `kid` → the second fetch returns the new key → accepted (fetch 2 of the window);
- rate limit: a third unknown `kid` in the window → 401 `BadJwtException`, and the fake counted no third request;
- cache: the same `kid` again → no new fetch.

**JwksAvailabilityTest (ADR-005 503, ADR-006 rate limit vs. outage):** every 503 asserts `application/problem+json`, `title` "Service Unavailable", `detail` "Authentication is temporarily unavailable.", and no exception text, URL or token in the body. Every case also asserts the fake's fetch count.

Through MockMvc with the production bean:
- (a) **Outage from the start, longer than two fetches.** The retriever always throws `IOException`. Four valid-token requests → all 503. The fake counts exactly 2 fetches: the 3rd and 4th requests are rate-limited without a fetch, and are still 503.
- (b) **Recovery inside the same window.** After (a), the retriever recovers. A request is still 503 with no fetch, because the window is used up. Recovery after the window is tested in (d), which avoids a 30 s wait.
- (c) **Unknown `kid` with an unexpired cached set.**
  - A valid token loads the set: 1 fetch.
  - Unknown-`kid` token 1 → 401 (2nd fetch, the key is still absent).
  - Unknown-`kid` token 2 → 401, and the fake counts no 3rd fetch (rate-limited → 401).
  - A valid token with the known `kid` → 200 (from the cache).
- (c2) **Unexpired cache, unknown `kid`, fetch fails.** → 503.

Through the factory with a short cache (TTL 2 s, interval 1 s, `Thread.sleep`, no network):
- (d) **Expired cache plus outage longer than two fetches.**
  - Load the set: fetch 1.
  - Sleep past the TTL, then make the retriever fail.
  - Three decodes → each throws `JwtException` that is not `BadJwtException`, so it would be 503. The fake counts 2 more fetches, and the 3rd decode makes no fetch.
  - Then wait for a new window, recover the retriever, decode → success.
- (e) Rate-limited unknown `kid` with a valid short cache → `BadJwtException` (401). This is the same as (c) at the decoder level.
- (f) The constants are `CACHE_TTL` = 5 min and `RATE_LIMIT_INTERVAL` = 30 s, and the public factory passes them. With the production factory, the 3rd fetch inside one window is refused.

These short timings are the only `sleep` in the suite. Their margins are at least 0.5 s. Cases (d)–(f) are in their own class, `JwksCacheTimingTest` (a unit test with no Spring context). After green, that class runs 5 times in a row (`-Dtest=… -Dsurefire.rerunFailingTestsCount=0`, five separate runs). The report gives each run's result and the measured margins: the time between the last decode and the window/TTL edge, logged by the test.

**UserProvisioningTest (unit):**
- name: stripped; blank or absent → email part before the last `@` (`a@b@c.com` → `a@b`); email without `@` → whole value;
- email-based fallbacks: email part blank (`@x.com`) → `User`; no email → `User`; email over 320 → null and display name `User`; email with NUL → null;
- name with NUL → NUL removed;
- length: 101 code points → 100; a surrogate pair at position 100 is not split; email of exactly 320 code points with supplementary characters is kept.

**MeEndpointTest:**
- first call creates the row; second creates nothing; changed `name`/`email` update the row;
- fallbacks, NUL and email-too-long end to end (DB values checked);
- two concurrent first requests → both 200, one row;
- an unknown path with a token → 404 and no `users` row (the resolver did not run).

**ProblemDetailsTest:** every case asserts the exact ADR-005 `title` and `detail` and `application/problem+json`:
- validation 400 with `errors[{field, message}]` and no rejected value;
- unreadable JSON, a float for `int` and a wrong type → 400 **without** `errors`;
- 415; 405; 404 with a token;
- a controller `RuntimeException("secret-message")` → 500, the text absent from the body.

**ProblemDetailsAccessDeniedHandlerTest:** 403 body.

**Mutations (ADR-016), after green:** remove one at a time `FirebaseSubjectValidator`, `FirebaseTimesValidator`, `JwtAudienceValidator`, `JwtIssuerValidator` (each → 200 instead of 401). New, for the JWK source. Each line names the test that must fail and how:

| Mutation | Test that must fail | Effect |
|---|---|---|
| Remove the `RateLimitAsNoKeyJwkSource` wrapper | (c) | 503 instead of 401 |
| Remove the distinction: on `RateLimitReachedException`, always `return List.of()` (skip the cache check) | (a), 3rd/4th request; (d) | 401 instead of 503 |
| Inverted check: always rethrow | (c) | 503 instead of 401 |
| `.rateLimited(false)` | (a) and (c) | a 3rd fetch is counted |

For the claim checks:

| Mutation | Test that must fail | Effect |
|---|---|---|
| Remove the converter wrapper that drops the `iat` Spring fills in | "`iat` missing" | 200 instead of 401 |
| Remove `setAllowEmptyExpiryClaim(false)` | "`exp` missing" | 200 instead of 401 |
| Remove the raw-type check in `FirebaseSubjectValidator` (use `jwt.getSubject()`) | "`sub` as a Number" | 200 instead of 401 |

Restore and confirm with `git diff`.

## After approval
1. Implement. I do not write `prompts/1b-plan.md`; the developer copies this file.
2. Run `.\mvnw.cmd -B verify` in `backend/` and fix failures.
3. Run the timing class 5 times.
4. Run the mutations.
5. Write `prompts/1b-report.md`, including the timing margins and every mutation result.

No commit or push.

## Open questions
None.
- The ADRs decide all outcomes.
- R3 (mechanism) is settled by the wrapper design above.
- The mechanism details are implementation choices and do not change behaviour:
  - the cast checked at startup;
  - the test-only package-private overload;
  - 50 KB = 51 200 bytes;
  - the raw `sub` re-parse;
  - `auth_time` only as a JSON number.
- Please confirm on review:
  - a numeric-string `auth_time` gets 401, the same as a numeric-string `iat`, which Nimbus rejects;
  - the extra `sub` mutation.

