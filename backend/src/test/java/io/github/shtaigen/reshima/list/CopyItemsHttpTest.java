package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
 * ADR-007 Copy API over HTTP: 405 with {@code Allow: POST} for the other methods, the exact headers of the 200, the
 * active list's ETag after a copy (ADR-010), and the statements a copy runs (ADR-007 steps 1 to 4).
 */
class CopyItemsHttpTest extends CopyApiTest {

    /** Only POST is mapped on the copy path, so GET, PUT and DELETE are 405 with {@code Allow: POST} exactly. */
    @Test
    void adr007_getPutDeleteOnCopy_405_allowPost() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);
        List<?> before = state(o.group());
        String path = copyPath(o.group(), activeListId(o.group()));

        for (MockHttpServletRequestBuilder request : List.of(get(path), put(path), delete(path))) {
            MvcResult result = mvc.perform(bearer(request, o.user().token())).andReturn();

            assertThat(result.getResponse().getStatus()).isEqualTo(405);
            JSONAssert.assertEquals(METHOD_NOT_ALLOWED, body(result), true);
            assertThat(result.getResponse().getHeaders(HttpHeaders.ALLOW)).containsExactly("POST");
        }
        assertThat(state(o.group())).isEqualTo(before);
    }

    /** The 200: Spring Security's default headers (no {@code Cache-Control} from the controller), no ETag. */
    @Test
    void adr007_copy200_exactHeaders() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);

        MvcResult result = copy(o, o.list(), milk);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(ListETagTest.headers(result)).isEqualTo(HistoryHttpTest.okHeaders());
    }

    /** ADR-010: a copy raises {@code revision}, so polling with the previous ETag gets 200 with the new body. */
    @Test
    void adr010_afterCopy_pollWithPreviousEtag_200NewBodyNewEtag() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), FIRST_CLOSE);
        MvcResult first = mvc.perform(bearer(get(ListETagTest.activePath(o.group())), o.user().token()))
                .andReturn();
        String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isEqualTo(ListETagTest.weak(active, 0));

        assertThat(copy(o, o.list(), milk, bread).getResponse().getStatus()).isEqualTo(200);
        MvcResult poll = mvc.perform(bearer(get(ListETagTest.activePath(o.group())), o.user().token())
                .header(HttpHeaders.IF_NONE_MATCH, etag)).andReturn();

        assertThat(poll.getResponse().getStatus()).isEqualTo(200);
        assertThat(poll.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(ListETagTest.weak(active, 1));
        List<Map<String, Object>> rows = itemRows(active);
        assertThat(rows).hasSize(2);
        assertThat(body(poll)).contains("\"revision\":1", "\"name\":\"Milk\"", "\"name\":\"Bread\"");
    }

    // --- the statements of a copy (Hibernate SQL log, the approach of step 1f) ---

    private static final Pattern USERS = Pattern.compile("\\bfrom users\\b");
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

    /**
     * ADR-007 Copy API steps: the target locked, the source read (no lock), the source items, the target items,
     * the insert of the created item, the revision, the raised item. Nothing is written for the source.
     */
    @Test
    void adr007_copy_sqlLog_lockSourceItemsInsertRevisionRaise() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), FIRST_CLOSE);
        addedItemBy(o.user(), o.group(), active, "Bread");

        List<String> statements = statements(() -> assertThat(copy(o, o.list(), milk, bread).getResponse()
                .getStatus()).isEqualTo(200));

        assertThat(statements).hasSize(7);
        assertThat(statements.get(0)).contains("from week_lists l", "join memberships m", "l.id = ?",
                "for update of l");
        assertThat(statements.get(1)).contains("from week_lists l", "join memberships m", "l.id = ?",
                "l.status = 'ARCHIVED'").doesNotContain("for update");
        assertThat(statements.get(2)).containsPattern(ITEM_ROWS).contains("list_id=?");
        assertThat(statements.get(3)).containsPattern(ITEM_ROWS).contains("list_id=?");
        assertThat(statements.get(4)).startsWith("insert into items");
        assertThat(statements.get(5)).startsWith("update week_lists");
        assertThat(statements.get(6)).startsWith("update items");
    }

    /** A 409: the lock, the source and its items; the target's items are never read and nothing is written. */
    @Test
    void br12_copy409_sqlLog_noTargetItemsNoWrite() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long stale = closeAt(o.group(), FIRST_CLOSE);
        closeAt(o.group(), SECOND_CLOSE);

        List<String> statements = statements(() -> assertThat(copy(o.user(), o.group(), stale,
                copyJson(o.list(), milk)).getResponse().getStatus()).isEqualTo(409));

        assertThat(statements).hasSize(3);
        assertThat(statements.get(0)).contains("for update of l");
        assertThat(statements.get(1)).contains("l.status = 'ARCHIVED'");
        assertThat(statements.get(2)).containsPattern(ITEM_ROWS);
    }
}
