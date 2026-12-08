package io.github.shtaigen.reshima.support;

import com.nimbusds.jose.util.ResourceRetriever;
import io.github.shtaigen.reshima.TestcontainersConfiguration;
import io.github.shtaigen.reshima.group.InviteCodeGenerator;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Base for API tests: the whole application with MockMvc and PostgreSQL in Testcontainers.
 * The {@code JwtDecoder} is the production bean (production factory, URL and property); only the
 * {@code firebaseJwksRetriever} it fetches with is replaced by {@link FakeJwksRetriever}, so no test
 * uses the network. The application {@code clock} is replaced by {@link #CLOCK}, which every test starts
 * at {@link #DEFAULT_NOW}, and the {@code inviteCodeGenerator} by {@link #CODES}, emptied before each
 * test. All subclasses share one cached context, one fake, one clock and one code generator.
 *
 * <p>Token checks do not use the application clock (ADR-006), and {@link TestJwt} uses real time, so
 * setting {@link #CLOCK} never affects authentication.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class ApiTest {

    public static final FakeJwksRetriever JWKS = new FakeJwksRetriever();

    /** Tuesday; {@code Asia/Jerusalem} is UTC+2 then. */
    public static final Instant DEFAULT_NOW = Instant.parse("2026-12-08T10:00:00Z");
    public static final MutableClock CLOCK = new MutableClock(DEFAULT_NOW);

    /** Invite codes: forced ones first (collisions), then the real generator; emptied before each test. */
    public static final ForcedInviteCodes CODES = new ForcedInviteCodes();

    @TestBean(name = "firebaseJwksRetriever", methodName = "fakeJwksRetriever")
    ResourceRetriever firebaseJwksRetriever;

    @TestBean(name = "clock", methodName = "testClock")
    Clock clock;

    @TestBean(name = "inviteCodeGenerator", methodName = "testInviteCodes")
    InviteCodeGenerator inviteCodeGenerator;

    @Autowired
    protected MockMvc mvc;

    static ResourceRetriever fakeJwksRetriever() {
        return JWKS;
    }

    static Clock testClock() {
        return CLOCK;
    }

    static InviteCodeGenerator testInviteCodes() {
        return CODES;
    }

    @BeforeEach
    void resetClockAndCodes() {
        CLOCK.set(DEFAULT_NOW);
        CODES.reset();
    }

    protected static <T extends MockHttpServletRequestBuilder> T bearer(T request, String token) {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return request;
    }
}
