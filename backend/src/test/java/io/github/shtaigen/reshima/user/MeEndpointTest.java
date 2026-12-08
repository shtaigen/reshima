package io.github.shtaigen.reshima.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.support.ApiTest;
import io.github.shtaigen.reshima.support.TestJwt;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code GET /api/me} and user provisioning end to end (ADR-006, FR-01). */
class MeEndpointTest extends ApiTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void fr01_firstCall_createsTheUser_andReturnsIt() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("name", "Alice Example").claim("email", "alice@example.com");

        mvc.perform(bearer(get("/api/me"), token.build()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.displayName").value("Alice Example"));

        Map<String, Object> row = row(token.sub());
        assertThat(row.get("email")).isEqualTo("alice@example.com");
        assertThat(row.get("display_name")).isEqualTo("Alice Example");
        assertThat(row.get("created_at")).isNotNull();
    }

    @Test
    void fr01_secondCall_createsNothing() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        long firstId = id(token.build());
        long secondId = id(token.build());

        assertThat(secondId).isEqualTo(firstId);
        assertThat(count(token.sub())).isEqualTo(1);
    }

    @Test
    void adr006_changedNameAndEmail_updateTheRow() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("name", "Old Name").claim("email", "old@example.com");
        long id = id(token.build());

        mvc.perform(bearer(get("/api/me"), token.claim("name", "New Name").claim("email", "new@example.com").build()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.email").value("new@example.com"))
                .andExpect(jsonPath("$.displayName").value("New Name"));

        Map<String, Object> row = row(token.sub());
        assertThat(row.get("email")).isEqualTo("new@example.com");
        assertThat(row.get("display_name")).isEqualTo("New Name");
    }

    @Test
    void adr006_fallbacks_endToEnd() throws Exception {
        TestJwt.Builder noName = TestJwt.valid().without("name").claim("email", "carol@example.com");
        id(noName.build());
        assertThat(row(noName.sub()).get("display_name")).isEqualTo("carol");

        TestJwt.Builder nothing = TestJwt.valid().without("name").without("email");
        id(nothing.build());
        assertThat(row(nothing.sub()).get("display_name")).isEqualTo("User");
        assertThat(row(nothing.sub()).get("email")).isNull();

        TestJwt.Builder blankName = TestJwt.valid().claim("name", "   ").claim("email", "dave@example.com");
        id(blankName.build());
        assertThat(row(blankName.sub()).get("display_name")).isEqualTo("dave");
    }

    @Test
    void adr006_nulCutAndTooLongEmail_endToEnd() throws Exception {
        TestJwt.Builder nul = TestJwt.valid().claim("name", "Ev\0e").claim("email", "e\0ve@example.com");
        id(nul.build());
        assertThat(row(nul.sub()).get("display_name")).isEqualTo("Eve");
        assertThat(row(nul.sub()).get("email")).isNull();

        String longName = "x".repeat(99) + "😀" + "y";
        TestJwt.Builder cut = TestJwt.valid().claim("name", longName);
        id(cut.build());
        assertThat(row(cut.sub()).get("display_name")).isEqualTo("x".repeat(99) + "😀");

        TestJwt.Builder tooLong = TestJwt.valid().without("name").claim("email", "f".repeat(310) + "@example.com");
        id(tooLong.build());
        assertThat(row(tooLong.sub()).get("email")).isNull();
        assertThat(row(tooLong.sub()).get("display_name")).isEqualTo("User");

        String email320 = "😀".repeat(308) + "@example.com";
        TestJwt.Builder supplementary = TestJwt.valid().claim("email", email320);
        id(supplementary.build());
        assertThat(row(supplementary.sub()).get("email")).isEqualTo(email320);
    }

    @Test
    void adr006_concurrentFirstRequests_all200_oneRow() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        String jwt = token.build();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return mvc.perform(bearer(get("/api/me"), jwt)).andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(count(token.sub())).isEqualTo(1);
    }

    @Test
    void adr006_unknownPathWithToken_404_resolverDoesNotRun() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        mvc.perform(bearer(get("/api/does-not-exist"), token.build())).andExpect(status().isNotFound());
        assertThat(count(token.sub())).isZero();
    }

    @Test
    void adr006_apiDocs_open_withoutTheCurrentUserParameter() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/me'].get").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(docs).doesNotContain("CurrentUser", "currentUser");
    }

    private long id(String token) throws Exception {
        String body = mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();
    }

    private Map<String, Object> row(String firebaseUid) {
        return jdbc.queryForMap("select * from users where firebase_uid = ?", firebaseUid);
    }

    private int count(String firebaseUid) {
        Integer count = jdbc.queryForObject("select count(*) from users where firebase_uid = ?", Integer.class,
                firebaseUid);
        return count == null ? 0 : count;
    }
}
