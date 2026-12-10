package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * ADR-007 History API over HTTP: routing next to {@code /lists/active}, 405 with {@code Allow}, HEAD, the exact
 * headers of both 200s (no ETag, Spring Security's cache headers, ADR-010), and the statements each request runs.
 */
class HistoryHttpTest extends HistoryApiTest {

    /** Both 200s: Spring Security's defaults (no {@code Cache-Control} from the controller), no {@code ETag}. */
    static Map<String, List<String>> okHeaders() {
        Map<String, List<String>> headers = ListETagTest.securityHeaders();
        headers.put("Content-Type", List.of("application/json"));
        headers.put("Cache-Control", List.of(ListETagTest.SECURITY_CACHE_CONTROL));
        headers.put("Pragma", List.of("no-cache"));
        headers.put("Expires", List.of("0"));
        return headers;
    }

    /** F1: the literal {@code active} still wins over {@code {listId}}: the view with its ETag and revision. */
    @Test
    void adr007_activeLiteralStillRoutesToView_withEtag() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = mvc.perform(bearer(get("/api/groups/" + o.group() + "/lists/active"), o.user().token()))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo("W/\"" + o.list() + "-0\"");
        assertThat(((Number) JsonPath.read(body(result), "$.revision")).longValue()).isZero();
        assertThat(((Number) JsonPath.read(body(result), "$.id")).longValue()).isEqualTo(o.list());
    }

    /** F3: only GET is mapped on these paths, so PUT and DELETE are 405 with {@code Allow: GET} exactly. */
    @Test
    void adr007_putAndDeleteOnListPaths_405_allowGet() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);
        List<?> before = state(o.group());

        for (String path : List.of(weekPath(o.group(), o.list()), archivedPath(o.group()))) {
            for (MockHttpServletRequestBuilder request : List.of(put(path), delete(path))) {
                MvcResult result = mvc.perform(bearer(request, o.user().token())).andReturn();

                assertThat(result.getResponse().getStatus()).as(path).isEqualTo(405);
                JSONAssert.assertEquals(METHOD_NOT_ALLOWED, body(result), true);
                assertThat(result.getResponse().getHeaders(HttpHeaders.ALLOW)).as(path).containsExactly("GET");
            }
        }
        assertThat(state(o.group())).isEqualTo(before);
    }

    /**
     * F4, F7: HEAD runs the GET handler: the same status and headers. MockMvc has no connector and keeps the bytes
     * the handler writes (Tomcat drops them, step 1f); they equal the GET body.
     */
    @Test
    void adr007_head_bothPaths_200_sameHeadersAndBytesAsGet() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);

        for (String path : List.of(archivedPath(o.group()), weekPath(o.group(), o.list()))) {
            MvcResult headResult = mvc.perform(bearer(head(path), o.user().token())).andReturn();
            MvcResult getResult = mvc.perform(bearer(get(path), o.user().token())).andReturn();

            assertThat(headResult.getResponse().getStatus()).as(path).isEqualTo(200);
            assertThat(ListETagTest.headers(headResult)).as(path).isEqualTo(okHeaders());
            assertThat(body(headResult)).as(path).isEqualTo(body(getResult));
        }
    }

    /** F5 (ADR-007, ADR-010): the exact header set of both 200s. */
    @Test
    void adr010_bothOk_exactHeaders_securityDefaults_noEtag() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);

        assertThat(ListETagTest.headers(getWeeks(o.user(), o.group()))).isEqualTo(okHeaders());
        assertThat(ListETagTest.headers(getWeek(o.user(), o.group(), o.list()))).isEqualTo(okHeaders());
    }

    // --- the statements of each request (Hibernate SQL log, the approach of step 1f) ---

    private static final Pattern USERS = Pattern.compile("\\bfrom users\\b");
    private static final Pattern ITEMS = Pattern.compile("\\bfrom items\\b");
    private static final Pattern ITEM_ROWS = Pattern.compile("\\bfrom items i1_0\\b");

    /** Every Hibernate statement of one request except the {@code CurrentUser} lookup. */
    List<String> statements(ListETagTest.ThrowingStep request) throws Exception {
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

    /** The role statement, then the weeks statement with the count subquery; no rows of {@code items}. */
    @Test
    void adr007_archivedWeeks_sqlLog_roleThenWeeks_noItemsRows() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);

        List<String> statements = statements(() -> assertThat(getWeeks(o.user(), o.group()).getResponse()
                .getStatus()).isEqualTo(200));

        assertThat(statements).hasSize(2);
        assertThat(statements.get(0)).contains("from memberships m", "m.group_id = ?", "m.user_id = ?")
                .doesNotContain("week_lists");
        assertThat(statements.get(1)).contains("from week_lists l",
                "join memberships m on m.group_id = l.group_id", "m.user_id = ?", "l.status = 'ARCHIVED'",
                "(select count(*) from items i", "order by l.closes_at desc, l.id desc");
        assertThat(statements).noneMatch(statement -> ITEM_ROWS.matcher(statement).find());
    }

    /** The joined ARCHIVED list statement, then the items. */
    @Test
    void adr007_archivedWeek_sqlLog_listThenItems() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);

        List<String> statements = statements(() -> assertThat(getWeek(o.user(), o.group(), o.list())
                .getResponse().getStatus()).isEqualTo(200));

        assertThat(statements).hasSize(2);
        assertThat(statements.get(0)).contains("from week_lists l",
                "join memberships m on m.group_id = l.group_id", "m.user_id = ?", "l.id = ?",
                "l.status = 'ARCHIVED'");
        assertThat(statements.get(1)).containsPattern(ITEMS).contains("list_id=?");
    }
}
