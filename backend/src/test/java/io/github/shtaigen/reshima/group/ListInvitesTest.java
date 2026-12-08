package io.github.shtaigen.reshima.group;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;

/** FR-06 list (ADR-007): only usable invites of this group, newest first. */
class ListInvitesTest extends GroupApiTest {

    static final Duration DAY = Duration.ofDays(1);
    static final Duration MICRO = Duration.ofNanos(1_000);

    @Test
    void fr06_list_onlyUsableInvitesOfThisGroup_orderedCreatedAtDescIdDesc() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        long other = createGroup(admin, "Other");
        Instant now = DEFAULT_NOW;

        Row a = invite(group, now.minus(DAY.multipliedBy(3)), now.plus(DAY.multipliedBy(4)), null);
        Row b = invite(group, now.minus(DAY), now.plus(DAY.multipliedBy(6)), null);
        Row c = invite(group, now.minus(DAY), now.plus(DAY.multipliedBy(6)), null); // same created_at, larger id
        // expires_at > now: one microsecond later than now is usable, exactly now is not.
        Row justUsable = invite(group, now.minus(DAY.multipliedBy(7)).plus(MICRO), now.plus(MICRO), null);
        invite(group, now.minus(DAY.multipliedBy(7)), now, null);
        invite(group, now.minus(DAY), now.plus(DAY.multipliedBy(6)), now.minusSeconds(3600)); // revoked
        invite(other, now, now.plus(DAY.multipliedBy(7)), null);                               // other group

        listInvites(admin, group).andExpect(status().isOk())
                .andExpect(content().json("[" + String.join(",", c.json(), b.json(), a.json(), justUsable.json()) + "]",
                        JsonCompareMode.STRICT));
    }

    @Test
    void fr06_list_noUsableInvites_emptyArray() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        invite(group, DEFAULT_NOW.minus(DAY.multipliedBy(8)), DEFAULT_NOW.minus(DAY), null);

        listInvites(admin, group).andExpect(status().isOk()).andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    void fr06_createdInvitesAreListed_newestFirst() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        CreatedInvite first = createInvite(admin, group);
        CLOCK.set(DEFAULT_NOW.plusSeconds(60));
        CreatedInvite second = createInvite(admin, group);

        listInvites(admin, group).andExpect(status().isOk())
                .andExpect(content().json("[{\"id\":" + second.id() + ",\"code\":\"" + second.code() + "\"},"
                        + "{\"id\":" + first.id() + ",\"code\":\"" + first.code() + "\"}]", JsonCompareMode.LENIENT));
    }

    record Row(long id, String code, Instant createdAt, Instant expiresAt) {
        String json() {
            return "{\"id\":" + id + ",\"code\":\"" + code + "\",\"createdAt\":\"" + createdAt
                    + "\",\"expiresAt\":\"" + expiresAt + "\"}";
        }
    }

    private Row invite(long group, Instant createdAt, Instant expiresAt, Instant revokedAt) {
        String code = randomCode();
        return new Row(insertInvite(group, code, createdAt, expiresAt, revokedAt), code, createdAt, expiresAt);
    }
}
