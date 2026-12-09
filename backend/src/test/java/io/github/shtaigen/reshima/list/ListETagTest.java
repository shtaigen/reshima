package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * ADR-010 (NFR-06, FR-17): {@code ETag}, {@code If-None-Match} and 304 on
 * {@code GET /api/groups/{groupId}/lists/active}. Every negative case is paired with the request that differs
 * only by its cause and gets the other answer.
 */
class ListETagTest extends ListApiTest {

    static final String UNAUTHORIZED = """
            {"title":"Unauthorized","status":401,"detail":"Authentication is required."}""";

    static final String SECURITY_CACHE_CONTROL = "no-cache, no-store, max-age=0, must-revalidate";

    // --- requests and assertions ---

    static String activePath(long groupId) {
        return "/api/groups/" + groupId + "/lists/active";
    }

    /** The view with zero, one or several {@code If-None-Match} lines, each sent as its own header line. */
    static MockHttpServletRequestBuilder withLines(MockHttpServletRequestBuilder request, String... lines) {
        if (lines.length > 0) {
            request.header(HttpHeaders.IF_NONE_MATCH, (Object[]) lines);
        }
        return request;
    }

    MvcResult view(TestUser user, long groupId, String... lines) throws Exception {
        return mvc.perform(withLines(bearer(get(activePath(groupId)), user.token()), lines)).andReturn();
    }

    MvcResult view(Owner o, String... lines) throws Exception {
        return view(o.user(), o.group(), lines);
    }

    static String weak(long listId, long revision) {
        return "W/\"" + listId + "-" + revision + "\"";
    }

    /** Every response header, name → values. */
    static Map<String, List<String>> headers(MvcResult result) {
        MockHttpServletResponse response = result.getResponse();
        Map<String, List<String>> headers = new TreeMap<>();
        for (String name : response.getHeaderNames()) {
            headers.put(name, response.getHeaders(name));
        }
        return headers;
    }

    static Map<String, List<String>> securityHeaders() {
        Map<String, List<String>> headers = new TreeMap<>();
        headers.put("X-Content-Type-Options", List.of("nosniff"));
        headers.put("X-XSS-Protection", List.of("0"));
        headers.put("X-Frame-Options", List.of("DENY"));
        return headers;
    }

    /** ADR-010: the exact headers of a 304. */
    static Map<String, List<String>> notModifiedHeaders(String etag) {
        Map<String, List<String>> headers = securityHeaders();
        headers.put("ETag", List.of(etag));
        headers.put("Cache-Control", List.of("no-store"));
        return headers;
    }

    /** ADR-010: the exact headers of a 200: those of the 304 plus {@code Content-Type}. */
    static Map<String, List<String>> okHeaders(String etag) {
        Map<String, List<String>> headers = notModifiedHeaders(etag);
        headers.put("Content-Type", List.of("application/json"));
        return headers;
    }

    /** A Problem Details error of this endpoint: Spring Security's default cache headers, no {@code ETag}. */
    static Map<String, List<String>> problemHeaders() {
        Map<String, List<String>> headers = securityHeaders();
        headers.put("Content-Type", List.of("application/problem+json"));
        headers.put("Cache-Control", List.of(SECURITY_CACHE_CONTROL));
        headers.put("Pragma", List.of("no-cache"));
        headers.put("Expires", List.of("0"));
        return headers;
    }

    String activeJson(long listId, String itemsJson) {
        Instant startedAt = instant("select started_at from week_lists where id = ?", listId);
        Instant closesAt = instant("select closes_at from week_lists where id = ?", listId);
        return """
                {"id":%d,"startedAt":"%s","closesAt":"%s","revision":%d,"items":%s}"""
                .formatted(listId, startedAt, closesAt, revision(listId), itemsJson);
    }

    /** 200, the full body STRICT, the exact headers, and the ETag of the list's current revision. */
    void assertOk(MvcResult result, long listId, String itemsJson) throws Exception {
        String etag = weak(listId, revision(listId));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(activeJson(listId, itemsJson), body(result), true);
        assertThat(headers(result)).isEqualTo(okHeaders(etag));
    }

    /** 304, an empty body, no {@code Content-Type}, the exact headers with the list's current ETag. */
    void assertNotModified(MvcResult result, long listId) {
        assertThat(result.getResponse().getStatus()).isEqualTo(304);
        assertThat(result.getResponse().getContentAsByteArray()).isEmpty();
        assertThat(result.getResponse().getContentType()).isNull();
        assertThat(headers(result)).isEqualTo(notModifiedHeaders(weak(listId, revision(listId))));
    }

    void assertNotFound(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(headers(result)).isEqualTo(problemHeaders());
    }

    // --- the ETag and 304 ---

    @Test
    void adr010_newGroup_200_etagW0_noStore_matchesBodyIdAndRevision() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = view(o);

        assertOk(result, o.list(), "[]");
        assertThat(result.getResponse().getHeader("ETag")).isEqualTo("W/\"" + o.list() + "-0\"");
        String body = body(result);
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        long revision = ((Number) JsonPath.read(body, "$.revision")).longValue();
        assertThat(result.getResponse().getHeader("ETag")).isEqualTo(weak(id, revision));
    }

    @Test
    void adr010_sameEtag_304_emptyBody_noContentType_currentEtag_noStore_headerSetsCompared() throws Exception {
        Owner o = owner("Mom");
        MvcResult ok = view(o);
        String etag = ok.getResponse().getHeader("ETag");

        MvcResult notModified = view(o, etag);

        assertNotModified(notModified, o.list());
        Map<String, List<String>> okWithoutContent = headers(ok);
        okWithoutContent.remove("Content-Type");
        assertThat(headers(notModified)).isEqualTo(okWithoutContent);
    }

    @Test
    void adr010_weakComparison_tagWithoutW_304() throws Exception {
        Owner o = owner("Mom");

        assertNotModified(view(o, "\"" + o.list() + "-0\""), o.list());

        assertOk(view(o, "\"" + o.list() + "-1\""), o.list(), "[]"); // the counter case: another revision
    }

    @Test
    void adr010_otherRevisionSameList_200() throws Exception {
        Owner o = owner("Mom");

        assertOk(view(o, weak(o.list(), 7)), o.list(), "[]");

        assertNotModified(view(o, weak(o.list(), 0)), o.list());
    }

    @Test
    void adr010_listInOneLine_304() throws Exception {
        Owner o = owner("Mom");

        assertNotModified(view(o, "\"x\", " + weak(o.list(), 0)), o.list());

        assertOk(view(o, "\"x\", " + weak(o.list(), 9)), o.list(), "[]");
    }

    @Test
    void adr010_listInTwoLines_304() throws Exception {
        Owner o = owner("Mom");

        assertNotModified(view(o, "\"x\"", weak(o.list(), 0)), o.list());

        assertOk(view(o, "\"x\"", weak(o.list(), 9)), o.list(), "[]");
    }

    @Test
    void adr010_star_304() throws Exception {
        Owner o = owner("Mom");

        assertNotModified(view(o, "*"), o.list());

        assertOk(view(o), o.list(), "[]");
    }

    /** {@code %s} stands for {@code <listId>-<revision>}. */
    static Stream<Arguments> malformed() {
        return Stream.of(
                Arguments.of("unquoted", "%s", "\"%s\""),
                Arguments.of("star with a tag", "*, W/\"%s\"", "W/\"%s\""),
                Arguments.of("broken quote", "W/\"%s", "W/\"%s\""),
                Arguments.of("valid tag, then junk", "W/\"%s\", junk", "W/\"%s\""),
                Arguments.of("valid tag, junk after the quote", "W/\"%s\"junk", "W/\"%s\""),
                Arguments.of("empty header", "", "W/\"%s\""));
    }

    /**
     * A malformed header is absent → 200 with the full body and the current ETag; the well-formed value → 304.
     * "valid tag, then junk" also proves that Spring MVC does not decide again: its lenient {@code ETag.parse}
     * would match the valid tag and answer 304.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("malformed")
    void adr010_malformed_treatedAsAbsent_200_wellFormed304(String reason, String malformed, String wellFormed)
            throws Exception {
        Owner o = owner("Mom");
        String tag = o.list() + "-0";

        assertOk(view(o, malformed.formatted(tag)), o.list(), "[]");

        assertNotModified(view(o, wellFormed.formatted(tag)), o.list());
    }

    // --- what raises the ETag ---

    @Test
    void adr010_everyChangeRaisesEtag_addDeltaStatusEditDelete() throws Exception {
        Owner o = owner("Mom");
        long[] item = new long[1];
        List<ThrowingStep> changes = List.of(
                () -> item[0] = addedItem(o, "Milk"),
                () -> assertThat(changeQuantity(o, item[0], deltaJson("1")).andReturn().getResponse().getStatus())
                        .isEqualTo(200),
                () -> assertThat(setStatus(o, item[0], statusJson("BOUGHT")).andReturn().getResponse().getStatus())
                        .isEqualTo(200),
                () -> assertThat(edit(o, item[0], editJson("Milk 3%", "L", "DAIRY_EGGS", null, 0)).andReturn()
                        .getResponse().getStatus()).isEqualTo(200),
                () -> assertThat(deleteItem(o, item[0]).andReturn().getResponse().getStatus()).isEqualTo(204));

        for (int i = 0; i < changes.size(); i++) {
            String previous = weak(o.list(), i);
            assertNotModified(view(o, previous), o.list());

            changes.get(i).run();

            assertThat(revision(o.list())).isEqualTo(i + 1);
            MvcResult result = view(o, previous);
            boolean deleted = i == changes.size() - 1;
            assertOk(result, o.list(), deleted ? "[]" : "[" + itemJson(item[0]) + "]");
            assertThat(result.getResponse().getHeader("ETag")).isEqualTo(weak(o.list(), i + 1));
        }
    }

    @Test
    void adr010_repeatedStatusPut_noWrite_previousEtagStill304() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "Milk");
        assertThat(setStatus(o, item, statusJson("BOUGHT")).andReturn().getResponse().getStatus()).isEqualTo(200);
        String etag = weak(o.list(), 2);

        assertThat(setStatus(o, item, statusJson("BOUGHT")).andReturn().getResponse().getStatus()).isEqualTo(200);

        assertThat(revision(o.list())).isEqualTo(2);
        assertNotModified(view(o, etag), o.list());

        // The counter case: a real change raises the revision, so the same ETag gets 200.
        assertThat(setStatus(o, item, statusJson("NEEDED")).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertOk(view(o, etag), o.list(), "[" + itemJson(item) + "]");
    }

    /**
     * LS-02: the next week's list starts again at revision 0; the list id in the ETag tells them apart. The old
     * ETag is the one the server sent, as a client sends it back.
     */
    @Test
    void ls02_newWeek_sameRevision0_oldEtag_200_newListIdInBodyAndEtag() throws Exception {
        Owner o = owner("Mom");
        String old = view(o).getResponse().getHeader("ETag");

        long newList = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        MvcResult result = view(o, old);
        assertOk(result, newList, "[]");
        assertThat(result.getResponse().getHeader("ETag")).isEqualTo(weak(newList, 0));
        assertNotModified(view(o, weak(newList, 0)), newList);
    }

    @Test
    void ls02_newWeek_sameNonZeroRevision_oldEtag_200_newListIdInBodyAndEtag() throws Exception {
        Owner o = owner("Mom");
        jdbc.update("update week_lists set revision = 3 where id = ?", o.list());
        String old = view(o).getResponse().getHeader("ETag");
        assertThat(view(o, old).getResponse().getStatus()).isEqualTo(304); // before the close

        long newList = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        jdbc.update("update week_lists set revision = 3 where id = ?", newList);

        MvcResult result = view(o, old);
        assertOk(result, newList, "[]");
        assertThat(result.getResponse().getHeader("ETag")).isEqualTo(weak(newList, 3));
        assertNotModified(view(o, weak(newList, 3)), newList);
    }

    // --- access and order: 401 → 400 → 404 → 304 or 200 ---

    /** BR-01: membership is checked before the condition, so a 304 never confirms the list to a non-member. */
    @Test
    void br01_nonMemberWithCurrentEtagOrStar_404_memberWithSameHeader_304() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        String current = weak(o.list(), 0);

        assertNotFound(view(outsider, o.group(), current));
        assertNotFound(view(outsider, o.group(), "*"));

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertNotModified(view(outsider, o.group(), current), o.list());
        assertNotModified(view(outsider, o.group(), "*"), o.list());
    }

    @Test
    void br01_missingGroupWithStar_404_existingGroup304() throws Exception {
        Owner o = owner("Mom");

        assertNotFound(view(o.user(), o.group() + 1_000_000, "*"));

        assertNotModified(view(o, "*"), o.list());
    }

    @Test
    void adr005_nonNumericGroupIdWithStar_400() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = mvc.perform(withLines(bearer(get("/api/groups/abc/lists/active"), o.user().token()), "*"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
        assertThat(headers(result)).isEqualTo(problemHeaders());
        assertNotModified(view(o, "*"), o.list());
    }

    @Test
    void adr006_noTokenWithStar_401() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = mvc.perform(withLines(get(activePath(o.group())), "*")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        JSONAssert.assertEquals(UNAUTHORIZED, body(result), true);
        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(result.getResponse().getHeader("ETag")).isNull();
        assertNotModified(view(o, "*"), o.list());
    }

    // --- HEAD ---

    /**
     * ADR-010 "HEAD": the same rule, status and headers as the GET. The 304 has no body here already. For the 200
     * the handler acts exactly as for the GET; dropping the body of a HEAD is the container's job (Tomcat 11.0.27
     * {@code Http11Processor.prepareResponse} adds its {@code VOID_FILTER} for HEAD; Servlet 6
     * {@code HttpServlet.doHead} calls {@code doGet} with the real response). MockMvc has no connector, so it
     * keeps the bytes; they are asserted equal to the GET body, so HEAD differs from GET only where Tomcat acts.
     */
    @Test
    void adr010_head_sameRule_sameStatusAndHeaders() throws Exception {
        Owner o = owner("Mom");
        String current = weak(o.list(), 0);
        String other = weak(o.list(), 5);

        MvcResult notModified = mvc.perform(withLines(bearer(head(activePath(o.group())), o.user().token()), current))
                .andReturn();
        MvcResult ok = mvc.perform(withLines(bearer(head(activePath(o.group())), o.user().token()), other))
                .andReturn();

        assertThat(notModified.getResponse().getStatus()).isEqualTo(304);
        assertThat(notModified.getResponse().getContentAsByteArray()).isEmpty();
        assertThat(headers(notModified)).isEqualTo(notModifiedHeaders(current));
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(headers(ok)).isEqualTo(okHeaders(current));
        assertThat(body(ok)).isEqualTo(body(view(o, other)));
    }

    // --- the 304 reads no items (Hibernate SQL log) ---

    private static final Pattern LIST_OR_ITEMS = Pattern.compile("\\b(week_lists|items)\\b");
    private static final Pattern ITEMS = Pattern.compile("\\bfrom items\\b");

    /**
     * The statements of one request that touch {@code week_lists} or {@code items}, from the
     * {@code org.hibernate.SQL} logger raised to DEBUG for this request only. Hibernate checks the level on every
     * statement, so the shared Spring context is reused.
     */
    List<String> listAndItemStatements(ThrowingStep request) throws Exception {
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
                .filter(statement -> LIST_OR_ITEMS.matcher(statement).find()).toList();
    }

    static void assertViewStatement(String statement) {
        assertThat(statement).contains("from week_lists l", "join memberships m on m.group_id = l.group_id",
                "m.user_id = ?", "l.status = 'ACTIVE'");
    }

    @Test
    void adr010_304ReadsNoItems_sqlLog() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        String current = weak(o.list(), 1);

        List<String> statements = listAndItemStatements(() -> assertNotModified(view(o, current), o.list()));

        assertThat(statements).hasSize(1);
        assertViewStatement(statements.getFirst());
        assertThat(statements).noneMatch(statement -> ITEMS.matcher(statement).find());
    }

    @Test
    void adr010_200ReadsListThenItems_sqlLog() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "Milk");
        String old = weak(o.list(), 0);

        List<String> statements = listAndItemStatements(() -> assertOk(view(o, old), o.list(),
                "[" + itemJson(item) + "]"));

        // The test's own itemJson/revision reads go through JdbcTemplate, not Hibernate: only the request's two.
        assertThat(statements).hasSize(2);
        assertViewStatement(statements.get(0));
        assertThat(statements.get(1)).containsPattern(ITEMS).contains("list_id=?");
    }

    @FunctionalInterface
    interface ThrowingStep {
        void run() throws Exception;
    }
}
