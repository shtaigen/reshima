package io.github.shtaigen.reshima.support;

import com.nimbusds.jose.util.ResourceRetriever;
import io.github.shtaigen.reshima.TestcontainersConfiguration;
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
 * uses the network. All subclasses share one cached context and one fake.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class ApiTest {

    public static final FakeJwksRetriever JWKS = new FakeJwksRetriever();

    @TestBean(name = "firebaseJwksRetriever", methodName = "fakeJwksRetriever")
    ResourceRetriever firebaseJwksRetriever;

    @Autowired
    protected MockMvc mvc;

    static ResourceRetriever fakeJwksRetriever() {
        return JWKS;
    }

    protected static <T extends MockHttpServletRequestBuilder> T bearer(T request, String token) {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return request;
    }
}
