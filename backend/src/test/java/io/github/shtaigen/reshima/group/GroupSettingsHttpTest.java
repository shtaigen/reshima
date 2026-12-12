package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * HTTP details of {@code PUT /api/groups/{groupId}} (ADR-007 "Group settings"): the statements it runs (the
 * Hibernate SQL log, the approach of step 1f), the 405 of other methods on the path, the media type.
 */
class GroupSettingsHttpTest extends GroupApiTest {

    static final String METHOD_NOT_ALLOWED = """
            {"title":"Method Not Allowed","status":405,"detail":"Method not allowed."}""";

    private static final Pattern USERS = Pattern.compile("\\bfrom users\\b");

    interface Step {
        void run() throws Exception;
    }

    /** Every Hibernate statement of one request except the {@code CurrentUser} lookup. */
    List<String> statements(Step request) throws Exception {
        Logger sql = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = sql.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        sql.addAppender(appender);
        sql.setLevel(Level.DEBUG);
        try {
            request.run();
        } finally {
            sql.setLevel(before);
            sql.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(statement -> !USERS.matcher(statement).find()).toList();
    }

    /** A change: the lock, the role read again, the group, one update of all updatable columns. */
    @Test
    void adr007_change_sqlLog_lockRoleGroupUpdate() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");

        List<String> statements = statements(() -> assertThat(putSettings(admin, group,
                settingsJson("New", "MONDAY", "07:30", "UTC")).andReturn().getResponse().getStatus()).isEqualTo(200));

        assertThat(statements).hasSize(4);
        assertThat(statements.get(0)).contains("from memberships m join groups g", "for update of g");
        assertThat(statements.get(1)).contains("select m.role from memberships m where")
                .doesNotContain("for update");
        assertThat(statements.get(2)).contains("from groups g1_0", "where g1_0.id=?").doesNotContain("for update");
        assertThat(statements.get(3)).startsWith("update groups set")
                .contains("close_day_of_week=?", "close_local_time=?", "name=?", "time_zone=?", "version=?",
                        "where id=?")
                .doesNotContain("created_at", "version=version", "and version");
    }

    /** The same values: the same three reads, no update. */
    @Test
    void adr007_sameValues_sqlLog_noUpdate() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");

        List<String> statements = statements(() -> assertThat(putSettings(admin, group, defaultsJson("Home"))
                .andReturn().getResponse().getStatus()).isEqualTo(200));

        assertThat(statements).hasSize(3);
        assertThat(statements.get(0)).contains("for update of g");
        assertThat(statements.get(1)).contains("select m.role from memberships m where");
        assertThat(statements.get(2)).contains("from groups g1_0");
    }

    /** A field error runs no statement at all (field checks before any query). */
    @Test
    void adr007_fieldError_sqlLog_noStatement() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");

        List<String> statements = statements(() -> assertThat(putSettings(admin, group,
                settingsJson("Home", "MONDAY", "7:30", "UTC")).andReturn().getResponse().getStatus()).isEqualTo(400));

        assertThat(statements).isEmpty();
    }

    @Test
    void adr007_200_isJson() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");

        MvcResult result = putSettings(admin, group, defaultsJson("Home")).andReturn();

        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
                .isEqualTo(MediaType.APPLICATION_JSON);
    }

    /**
     * {@code DELETE} and {@code POST} on the group path: 405 with the fixed body and exactly the observed
     * {@code Allow} methods {@code GET} and {@code PUT}.
     */
    @Test
    void adr005_otherMethodsOnTheGroupPath_405_allowGetPut() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");

        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                delete("/api/groups/" + group), post("/api/groups/" + group)}) {
            MvcResult result = mvc.perform(bearer(request, admin.token())).andReturn();

            assertThat(result.getResponse().getStatus()).isEqualTo(405);
            JSONAssert.assertEquals(METHOD_NOT_ALLOWED, body(result), true);
            // Observed at step 1g-4: one line "PUT, GET"; no HEAD, no OPTIONS. The order is not pinned (Spring
            // collects the methods in a set).
            assertThat(result.getResponse().getHeaders(HttpHeaders.ALLOW)).hasSize(1);
            assertThat(allowed(result)).isEqualTo(Set.of("GET", "PUT"));
        }
    }

    private static Set<String> allowed(MvcResult result) {
        return result.getResponse().getHeaders(HttpHeaders.ALLOW).stream()
                .flatMap(line -> Arrays.stream(line.split(",")))
                .map(String::trim).filter(method -> !method.isEmpty()).collect(Collectors.toSet());
    }
}
