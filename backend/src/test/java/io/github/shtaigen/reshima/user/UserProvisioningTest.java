package io.github.shtaigen.reshima.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** ADR-006 provisioning rules (FR-01) as pure functions. Lengths are code points. */
class UserProvisioningTest {

    // --- display_name ---

    @Test
    void adr006_displayName_nameIsStripped() {
        assertThat(UserProvisioning.displayName("  Alice Example \t", "a@x.com")).isEqualTo("Alice Example");
    }

    @Test
    void adr006_displayName_blankOrAbsentName_emailPartBeforeLastAt() {
        assertThat(UserProvisioning.displayName("   ", "alice@example.com")).isEqualTo("alice");
        assertThat(UserProvisioning.displayName(null, "alice@example.com")).isEqualTo("alice");
        assertThat(UserProvisioning.displayName(null, "a@b@c.com")).isEqualTo("a@b");
    }

    @Test
    void adr006_displayName_emailWithoutAt_wholeValue() {
        assertThat(UserProvisioning.displayName(null, "no-at-sign")).isEqualTo("no-at-sign");
    }

    @Test
    void adr006_displayName_blankEmailPartOrNoEmail_User() {
        assertThat(UserProvisioning.displayName(null, "@example.com")).isEqualTo("User");
        assertThat(UserProvisioning.displayName("  ", "  @example.com")).isEqualTo("User");
        assertThat(UserProvisioning.displayName(null, null)).isEqualTo("User");
        assertThat(UserProvisioning.displayName("", null)).isEqualTo("User");
    }

    @Test
    void adr006_displayName_fallbackUsesTheStoredEmail() {
        String tooLong = "a".repeat(310) + "@example.com"; // 322 code points: stored as null
        String stored = UserProvisioning.email(tooLong);
        assertThat(stored).isNull();
        assertThat(UserProvisioning.displayName(null, stored)).isEqualTo("User");

        String withNul = "ali\0ce@example.com";
        assertThat(UserProvisioning.displayName(null, UserProvisioning.email(withNul))).isEqualTo("User");
    }

    @Test
    void adr006_displayName_nulRemoved() {
        assertThat(UserProvisioning.displayName("Al\0ice", null)).isEqualTo("Alice");
        assertThat(UserProvisioning.displayName("\0 \0", "bob@example.com")).isEqualTo("bob");
    }

    @Test
    void adr006_displayName_cutTo100CodePoints() {
        assertThat(UserProvisioning.displayName("x".repeat(101), null)).isEqualTo("x".repeat(100));
        assertThat(UserProvisioning.displayName("x".repeat(100), null)).isEqualTo("x".repeat(100));
    }

    @Test
    void adr006_displayName_surrogatePairAtTheBoundaryIsNotSplit() {
        // 99 'x' + an emoji (code points 100) + 'y' (101): the cut keeps the whole emoji.
        String name = "x".repeat(99) + "😀" + "y";
        String result = UserProvisioning.displayName(name, null);
        assertThat(result).isEqualTo("x".repeat(99) + "😀");
        assertThat(result.codePointCount(0, result.length())).isEqualTo(100);
        assertThat(Character.isHighSurrogate(result.charAt(result.length() - 1))).isFalse();

        // 100 emojis + 1: 200 chars kept, 100 code points.
        String emojis = "😀".repeat(101);
        String cut = UserProvisioning.displayName(emojis, null);
        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(100);
        assertThat(cut).isEqualTo("😀".repeat(100));
    }

    // --- email ---

    @Test
    void adr006_email_asGiven() {
        assertThat(UserProvisioning.email("Alice@Example.com")).isEqualTo("Alice@Example.com");
    }

    @Test
    void adr006_email_absent_null() {
        assertThat(UserProvisioning.email(null)).isNull();
    }

    @Test
    void adr006_email_320CodePointsKept_321Null() {
        String email320 = "a".repeat(308) + "@example.com";
        assertThat(email320.codePointCount(0, email320.length())).isEqualTo(320);
        assertThat(UserProvisioning.email(email320)).isEqualTo(email320);
        assertThat(UserProvisioning.email("a" + email320)).isNull();
    }

    @Test
    void adr006_email_320CodePointsWithSupplementaryCharacters_kept() {
        String email = "😀".repeat(308) + "@example.com"; // 320 code points, 628 chars
        assertThat(email.length()).isGreaterThan(320);
        assertThat(UserProvisioning.email(email)).isEqualTo(email);
    }

    @Test
    void adr006_email_withNul_null() {
        assertThat(UserProvisioning.email("alice\0@example.com")).isNull();
    }
}
