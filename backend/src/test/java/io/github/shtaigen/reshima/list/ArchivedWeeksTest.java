package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * {@code GET /api/groups/{groupId}/lists/archived} (ADR-007 History API; FR-18, BR-01, BR-11, NFR-05): the
 * group's archived weeks, newest first, with the number of items left NEEDED.
 */
class ArchivedWeeksTest extends HistoryApiTest {

    static final Instant FOURTH_CLOSE = Instant.parse("2027-01-02T20:00:00Z");

    void assertWeeks(MvcResult result, String expectedJson) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(expectedJson, body(result), true);
    }

    void assertNotFound(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(ListETagTest.headers(result)).isEqualTo(ListETagTest.problemHeaders());
    }

    @Test
    void fr18_newGroup_200_emptyArray() throws Exception {
        Owner o = owner("Mom");

        assertWeeks(getWeeks(o.user(), o.group()), "[]");
    }

    @Test
    void fr18_nfr05_threeClosedWeeks_newestFirst_exactFields_activeNeverIncluded() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");                                                    // week 1: 1 NEEDED
        long week2 = closeAt(o.group(), FIRST_CLOSE);
        long bread = addedItemBy(o.user(), o.group(), week2, "Bread");           // week 2: 1 BOUGHT
        markBought(o.user(), o.group(), week2, bread);
        long week3 = closeAt(o.group(), SECOND_CLOSE);                           // week 3: empty
        long active = closeAt(o.group(), THIRD_CLOSE);

        MvcResult result = getWeeks(o.user(), o.group());

        assertWeeks(result, weeksJson(week3, 0, week2, 0, o.list(), 1));
        assertThat(instant("select closed_at from week_lists where id = ?", o.list())).isEqualTo(FIRST_CLOSE);
        List<Map<String, Object>> weeks = JsonPath.read(body(result), "$");
        for (Map<String, Object> week : weeks) {
            assertThat(week).containsOnlyKeys("id", "startedAt", "closesAt", "closedAt", "notBoughtCount");
        }
        List<Number> ids = JsonPath.read(body(result), "$[*].id");
        assertThat(ids).extracting(Number::longValue).doesNotContain(active);
    }

    @Test
    void fr18_br11_notBoughtCount_neededOnly_emptyWeek0_onlyBought0_deletedItemNotCounted() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");                                                    // week 1: 2 NEEDED + 1 BOUGHT
        addedItem(o, "Eggs");
        long tea = addedItem(o, "Tea");
        markBought(o.user(), o.group(), o.list(), tea);
        long week2 = closeAt(o.group(), FIRST_CLOSE);                            // week 2: no items
        long week3 = closeAt(o.group(), SECOND_CLOSE);                           // week 3: only BOUGHT
        long soap = addedItemBy(o.user(), o.group(), week3, "Soap");
        markBought(o.user(), o.group(), week3, soap);
        long week4 = closeAt(o.group(), THIRD_CLOSE);                            // week 4: 2 added, 1 deleted
        addedItemBy(o.user(), o.group(), week4, "Rice");
        long salt = addedItemBy(o.user(), o.group(), week4, "Salt");
        deleteItem(o.user(), o.group(), week4, salt).andExpect(status().isNoContent());
        closeAt(o.group(), FOURTH_CLOSE);

        assertWeeks(getWeeks(o.user(), o.group()), weeksJson(week4, 1, week3, 0, week2, 0, o.list(), 2));
    }

    /** NFR-05: equal {@code closes_at} → the higher id first; a later {@code closes_at} beats a higher id. */
    @Test
    void nfr05_equalClosesAt_idDesc() throws Exception {
        Owner o = owner("Mom");
        Instant start = DEFAULT_NOW.minus(Duration.ofDays(21));
        long later = insertArchived(o.group(), start, DEFAULT_NOW.minus(Duration.ofDays(7)),
                DEFAULT_NOW.minus(Duration.ofDays(7)));
        Instant tie = DEFAULT_NOW.minus(Duration.ofDays(14));
        long first = insertArchived(o.group(), start, tie, tie);
        long second = insertArchived(o.group(), start, tie, tie.plusSeconds(30));

        assertWeeks(getWeeks(o.user(), o.group()), weeksJson(later, 0, second, 0, first, 0));
    }

    @Test
    void br01_nonMember_and_missingGroup_sameFull404_memberAdded_200() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);
        TestUser outsider = newUser("Outsider");

        assertNotFound(getWeeks(outsider, o.group()));
        assertNotFound(getWeeks(o.user(), o.group() + 1_000_000));

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertWeeks(getWeeks(outsider, o.group()), weeksJson(o.list(), 0));
    }

    @Test
    void adr005_nonNumericGroupId_400() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = getWeeks(o.user(), "abc");

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
        assertWeeks(getWeeks(o.user(), o.group()), "[]");
    }

    @Test
    void adr006_noToken_401() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = mvc.perform(get(archivedPath(o.group()))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        JSONAssert.assertEquals(ListETagTest.UNAUTHORIZED, body(result), true);
        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertWeeks(getWeeks(o.user(), o.group()), "[]");
    }
}
