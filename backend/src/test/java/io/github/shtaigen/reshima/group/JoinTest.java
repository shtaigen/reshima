package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/**
 * FR-07 join (ADR-007): the code is checked first (unknown, expired and revoked are one 404), then a member
 * gets 200 with their role and nothing is written, anyone else becomes a MEMBER.
 */
class JoinTest extends GroupApiTest {

    static final Duration MICRO = Duration.ofNanos(1_000);

    record Fixture(long group, TestUser admin, TestUser member, String code, long inviteId) {
    }

    /** An ADMIN, a MEMBER and one invite created now (expires at {@code DEFAULT_NOW} + 7 days). */
    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        long group = createGroup(admin, "Home");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        CreatedInvite invite = createInvite(admin, group);
        return new Fixture(group, admin, member, invite.code(), invite.id());
    }

    String groupJson(Fixture f, Role role) {
        return "{\"id\":" + f.group() + ",\"name\":\"Home\",\"role\":\"" + role.name() + "\","
                + DEFAULT_SCHEDULE_JSON + "}";
    }

    // --- success ---

    @Test
    void fr07_newUserJoins_200_groupAsMember_membershipJoinedNow() throws Exception {
        Fixture f = fixture();
        TestUser joiner = newUser("Joiner");
        CLOCK.set(DEFAULT_NOW.plusSeconds(300).plusNanos(123_456_789));

        join(joiner, f.code()).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json(groupJson(f, Role.MEMBER), JsonCompareMode.STRICT));

        assertThat(roleOf(f.group(), joiner)).isEqualTo("MEMBER");
        assertThat(instant("select joined_at from memberships where group_id = ? and user_id = ?", f.group(), joiner.id()))
                .isEqualTo(DEFAULT_NOW.plusSeconds(300).plusNanos(123_456_000));
        getGroup(joiner, f.group()).andExpect(status().isOk());
    }

    /** ADR-007: spaces and hyphens removed, upper case, I and L read as 1, O as 0. */
    @Test
    void adr007_codeTypedInLowerCaseWithHyphenAndLookalikes_works() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        String rest = randomCode().substring(3);
        String code = "011" + rest;                     // stored form: digits 0 and 1
        CODES.force(code);
        createInvite(admin, group);
        TestUser first = newUser("First");
        TestUser second = newUser("Second");

        join(first, "oil" + rest.substring(0, 2).toLowerCase(Locale.ROOT) + "-" + rest.substring(2).toLowerCase(Locale.ROOT))
                .andExpect(status().isOk());
        join(second, " O L I " + rest.substring(0, 2) + " - " + rest.substring(2) + " ").andExpect(status().isOk());

        assertThat(roleOf(group, first)).isEqualTo("MEMBER");
        assertThat(roleOf(group, second)).isEqualTo("MEMBER");
    }

    /** BR-15: an invite can be used many times. */
    @Test
    void br15_twoUsersJoinWithOneCode() throws Exception {
        Fixture f = fixture();
        TestUser first = newUser("First");
        TestUser second = newUser("Second");

        join(first, f.code()).andExpect(status().isOk());
        join(second, f.code()).andExpect(status().isOk());

        assertThat(roleOf(f.group(), first)).isEqualTo("MEMBER");
        assertThat(roleOf(f.group(), second)).isEqualTo("MEMBER");
        assertThat(count("select count(*) from memberships where group_id = ?", f.group())).isEqualTo(4);
    }

    /** FR-07: joining a group one already belongs to changes nothing; an ADMIN stays ADMIN. */
    @Test
    void fr07_adminAndMemberJoinAgain_200WithTheirOwnRole_nothingWritten() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());
        CLOCK.set(DEFAULT_NOW.plusSeconds(600));

        join(f.admin(), f.code()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f, Role.ADMIN), JsonCompareMode.STRICT));
        join(f.member(), f.code()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f, Role.MEMBER), JsonCompareMode.STRICT));

        assertThat(state(f.group())).isEqualTo(before);
    }

    // --- 404: one answer for unknown, expired and revoked (ADR-007, ADR-005) ---

    @Test
    void adr007_unknownRevokedExpired_identical404_noMembership_eachSucceedsWithoutItsCause() throws Exception {
        Fixture f = fixture();
        TestUser joiner = newUser("Joiner");
        String unknown = randomCode();
        String revoked = randomCode();
        long revokedId = insertInvite(f.group(), revoked, DEFAULT_NOW, DEFAULT_NOW.plus(Duration.ofDays(8)),
                DEFAULT_NOW.minusSeconds(1));
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofDays(7)));   // exactly expires_at of f.code(): expired
        List<List<Map<String, Object>>> before = state(f.group());

        List<String> bodies = new ArrayList<>();
        bodies.add(notFound(join(joiner, unknown)));
        bodies.add(notFound(join(joiner, revoked)));
        bodies.add(notFound(join(joiner, f.code())));
        assertThat(new HashSet<>(bodies)).as("byte-identical bodies").hasSize(1);
        assertThat(state(f.group())).isEqualTo(before);
        assertThat(membershipsOf(joiner)).isZero();

        // Each cause removed alone: the code exists, the invite is not revoked, the clock is 1 µs earlier.
        insertInvite(f.group(), unknown, DEFAULT_NOW, DEFAULT_NOW.plus(Duration.ofDays(8)), null);
        join(joiner, unknown).andExpect(status().isOk());
        TestUser second = newUser("Second");
        jdbc.update("update invites set revoked_at = null where id = ?", revokedId);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofDays(7)).minus(MICRO));
        join(second, revoked).andExpect(status().isOk());
        TestUser third = newUser("Third");
        join(third, f.code()).andExpect(status().isOk());
    }

    /** The code is checked before membership (ADR-007): an expired code is 404 for a member too. */
    @Test
    void adr007_memberWithAnExpiredCode_404_sameMemberWithAUsableCode200() throws Exception {
        Fixture f = fixture();
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofDays(7)));
        List<List<Map<String, Object>>> before = state(f.group());

        assertThat(notFound(join(f.member(), f.code()))).isEqualTo(notFound(join(f.member(), randomCode())));
        assertThat(state(f.group())).isEqualTo(before);

        CLOCK.set(DEFAULT_NOW.plus(Duration.ofDays(7)).minus(MICRO));
        join(f.member(), f.code()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f, Role.MEMBER), JsonCompareMode.STRICT));
    }

    /** A NUL never reaches PostgreSQL (it would be a 500): 404 without a query. */
    @Test
    void adr007_codeWithNul_404_theCodeWithoutItSucceeds() throws Exception {
        Fixture f = fixture();
        TestUser joiner = newUser("Joiner");
        List<List<Map<String, Object>>> before = state(f.group());

        notFound(join(joiner, f.code().substring(0, 5) + "\0" + f.code().substring(5)));
        notFound(join(joiner, f.code().substring(0, 9) + "\0"));
        assertThat(state(f.group())).isEqualTo(before);

        join(joiner, f.code()).andExpect(status().isOk());
    }

    // --- 400 (ADR-007, ADR-005) ---

    @Test
    void adr007_missingOrNullCode_400WithoutErrors_aCodeSucceeds() throws Exception {
        Fixture f = fixture();
        TestUser joiner = newUser("Joiner");
        List<List<Map<String, Object>>> before = state(f.group());

        badRequest(joinJson(joiner, "{}"));
        badRequest(joinJson(joiner, "{\"code\":null}"));
        assertThat(state(f.group())).isEqualTo(before);
        assertThat(membershipsOf(joiner)).isZero();

        join(joiner, f.code()).andExpect(status().isOk());
    }

    /**
     * ADR-005 "Wrong JSON types": a code that is not a JSON string is 400. The usable code here is all
     * digits, so a number that Jackson coerced to text would join the group.
     */
    @Test
    void adr005_codeNotAJsonString_400_theSameCodeAsAStringSucceeds() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        String digits = randomDigits();
        CODES.force(digits);
        createInvite(admin, group);
        TestUser joiner = newUser("Joiner");
        List<List<Map<String, Object>>> before = state(group);

        badRequest(joinJson(joiner, "{\"code\":" + digits + "}"));
        badRequest(joinJson(joiner, "{\"code\":true}"));
        badRequest(joinJson(joiner, "{\"code\":1.5}"));
        badRequest(joinJson(joiner, "{\"code\":{}}"));
        badRequest(joinJson(joiner, "{\"code\":[\"" + digits + "\"]}"));
        assertThat(state(group)).isEqualTo(before);
        assertThat(membershipsOf(joiner)).isZero();

        joinJson(joiner, "{\"code\":\"" + digits + "\"}").andExpect(status().isOk());
        assertThat(roleOf(group, joiner)).isEqualTo("MEMBER");
    }

    /** Ten digits, the first not 0 (a valid JSON number), all in the alphabet. */
    static String randomDigits() {
        StringBuilder digits = new StringBuilder();
        digits.append(ThreadLocalRandom.current().nextInt(1, 10));
        for (int i = 1; i < InviteCode.LENGTH; i++) {
            digits.append(ThreadLocalRandom.current().nextInt(10));
        }
        return digits.toString();
    }

    /** Asserts the fixed 404 body (STRICT) and returns the raw body for a byte comparison. */
    private static String notFound(ResultActions actions) throws Exception {
        return body(actions.andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(NOT_FOUND, JsonCompareMode.STRICT))
                .andReturn());
    }

    private static void badRequest(ResultActions actions) throws Exception {
        actions.andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
    }
}
