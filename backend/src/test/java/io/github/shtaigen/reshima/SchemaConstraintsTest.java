package io.github.shtaigen.reshima;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rules the database holds (ADR-003), checked with plain SQL. Each rejection asserts the name of the
 * constraint that must fire, so a test cannot pass because of a different constraint.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class SchemaConstraintsTest {

    @Autowired
    JdbcTemplate jdbc;

    // --- ADR-011: one ACTIVE list per group ---

    @Test
    void adr011_secondActiveListForGroup_rejected() {
        long group = insertGroup();
        insertList(group, "ACTIVE");

        assertRejectedBy("uq_week_lists_one_active_per_group", () -> insertList(group, "ACTIVE"));
    }

    @Test
    void adr011_severalArchivedListsForGroup_allowed() {
        long group = insertGroup();
        insertList(group, "ACTIVE");

        assertThatCode(() -> {
            insertList(group, "ARCHIVED");
            insertList(group, "ARCHIVED");
        }).doesNotThrowAnyException();
        assertThat(count("select count(*) from week_lists where group_id = ?", group)).isEqualTo(3);
    }

    // --- Memberships (section 5) ---

    @Test
    void membership_sameUserTwiceInGroup_rejected() {
        long group = insertGroup();
        long user = insertUser("uid-1");
        insertMembership(group, user, "ADMIN");

        assertRejectedBy("uq_memberships_group_user", () -> insertMembership(group, user, "MEMBER"));
    }

    // --- BR-05: quantity ---

    @Test
    void br05_quantityZero_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_quantity_range", () -> insertItem(list, "milk", new BigDecimal("0"), "PCS", "DAIRY_EGGS"));
    }

    @Test
    void br05_quantityNegative_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_quantity_range", () -> insertItem(list, "milk", new BigDecimal("-1"), "PCS", "DAIRY_EGGS"));
    }

    @Test
    void br05_quantityAbove9999_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_quantity_range", () -> insertItem(list, "milk", new BigDecimal("9999.01"), "PCS", "DAIRY_EGGS"));
    }

    /** numeric(6,2) rounds instead of rejecting, so "at most 2 decimals" is a service rule (ADR-003, NFR-04). */
    @Test
    void br05_quantity1_234_storedAs1_23_twoDecimalsIsServiceRule() {
        long list = insertList(insertGroup(), "ACTIVE");
        long item = insertItem(list, "milk", new BigDecimal("1.234"), "PCS", "DAIRY_EGGS");

        BigDecimal stored = jdbc.queryForObject("select quantity from items where id = ?", BigDecimal.class, item);
        assertThat(stored).isEqualByComparingTo("1.23");
    }

    // --- Enum-like columns (ADR-003) ---

    @Test
    void unknownUnit_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_unit", () -> insertItem(list, "milk", BigDecimal.ONE, "BOX", "DAIRY_EGGS"));
    }

    @Test
    void unknownCategory_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_category", () -> insertItem(list, "milk", BigDecimal.ONE, "PCS", "TOYS"));
    }

    @Test
    void unknownRole_rejected() {
        long group = insertGroup();
        long user = insertUser("uid-1");
        assertRejectedBy("ck_memberships_role", () -> insertMembership(group, user, "OWNER"));
    }

    @Test
    void unknownListStatus_rejected() {
        long group = insertGroup();
        assertRejectedBy("ck_week_lists_status", () -> insertList(group, "CLOSED"));
    }

    // Unknown values are shorter than the varchar length, so the CHECK fires, not the length limit.
    @Test
    void unknownItemStatus_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_status", () -> jdbc.update("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                                   added_by_name, created_at, updated_at)
                values (?, 'milk', 'milk', 1, 'PCS', 'DAIRY_EGGS', 'GONE', 'Mom', now(), now())
                """, list));
    }

    @Test
    void unknownDayOfWeek_rejected() {
        assertRejectedBy("ck_groups_close_day_of_week", () -> jdbc.update("""
                insert into groups (name, close_day_of_week, close_local_time, time_zone, created_at)
                values ('Family', 'SAT', '22:00', 'Asia/Jerusalem', now())
                """));
    }

    // --- ADR-003: bought fields set exactly when BOUGHT ---

    @Test
    void adr003_boughtWithoutBoughtAt_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_bought_at_iff_bought",
                () -> insertItemWithStatus(list, "BOUGHT", "Dad", false));
    }

    @Test
    void adr003_neededWithBoughtAt_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_bought_at_iff_bought",
                () -> insertItemWithStatus(list, "NEEDED", null, true));
    }

    @Test
    void adr003_boughtWithoutBoughtByName_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_bought_by_name_iff_bought",
                () -> insertItemWithStatus(list, "BOUGHT", null, true));
    }

    @Test
    void adr003_neededWithBoughtByName_rejected() {
        long list = insertList(insertGroup(), "ACTIVE");
        assertRejectedBy("ck_items_bought_by_name_iff_bought",
                () -> insertItemWithStatus(list, "NEEDED", "Dad", false));
    }

    // --- ADR-003: week list consistency ---

    @Test
    void adr003_archivedWithoutClosedAt_rejected() {
        long group = insertGroup();
        assertRejectedBy("ck_week_lists_closed_at_iff_archived", () -> jdbc.update("""
                insert into week_lists (group_id, status, started_at, closes_at, closed_at)
                values (?, 'ARCHIVED', now(), now() + interval '7 days', null)
                """, group));
    }

    @Test
    void adr003_activeWithClosedAt_rejected() {
        long group = insertGroup();
        assertRejectedBy("ck_week_lists_closed_at_iff_archived", () -> jdbc.update("""
                insert into week_lists (group_id, status, started_at, closes_at, closed_at)
                values (?, 'ACTIVE', now(), now() + interval '7 days', now())
                """, group));
    }

    @Test
    void adr003_closesAtNotAfterStartedAt_rejected() {
        long group = insertGroup();
        assertRejectedBy("ck_week_lists_closes_after_start", () -> jdbc.update("""
                insert into week_lists (group_id, status, started_at, closes_at)
                values (?, 'ACTIVE', now(), now())
                """, group));
    }

    // --- BR-15: invite codes ---

    @Test
    void br15_inviteCodeShorterThan8_rejected() {
        long group = insertGroup();
        assertRejectedBy("ck_invites_code_length", () -> insertInvite(group, null, "ABCDEFG"));
    }

    @Test
    void br15_duplicateInviteCode_rejected() {
        long group = insertGroup();
        insertInvite(group, null, "ABCDEFGHJK");
        assertRejectedBy("uq_invites_code", () -> insertInvite(insertGroup(), null, "ABCDEFGHJK"));
    }

    // --- BR-08: a deleted user's items keep the stored name ---

    @Test
    void br08_deleteUser_itemKeepsAddedByName_addedByNull() {
        long group = insertGroup();
        long user = insertUser("uid-mom");
        insertMembership(group, user, "ADMIN");
        long list = insertList(group, "ACTIVE");
        long item = jdbc.queryForObject("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                                   added_by, added_by_name, created_at, updated_at)
                values (?, 'milk', 'milk', 1, 'PCS', 'DAIRY_EGGS', 'NEEDED', ?, 'Mom', now(), now())
                returning id
                """, Long.class, list, user);

        jdbc.update("delete from users where id = ?", user);

        Map<String, Object> row = jdbc.queryForMap("select added_by, added_by_name from items where id = ?", item);
        assertThat(row.get("added_by")).isNull();
        assertThat(row.get("added_by_name")).isEqualTo("Mom");
        assertThat(count("select count(*) from memberships where user_id = ?", user)).isZero();
    }

    // --- FR-03 / ADR-003: deleting a group is one statement ---

    @Test
    void fr03_deleteGroup_removesMembershipsInvitesListsItems() {
        long group = insertGroup();
        long user = insertUser("uid-1");
        insertMembership(group, user, "ADMIN");
        insertInvite(group, user, "ABCDEFGHJK");
        long active = insertList(group, "ACTIVE");
        long archived = insertList(group, "ARCHIVED");
        insertItem(active, "milk", BigDecimal.ONE, "PCS", "DAIRY_EGGS");
        insertItem(archived, "bread", BigDecimal.ONE, "PCS", "BAKERY");

        jdbc.update("delete from groups where id = ?", group);

        assertThat(count("select count(*) from memberships where group_id = ?", group)).isZero();
        assertThat(count("select count(*) from invites where group_id = ?", group)).isZero();
        assertThat(count("select count(*) from week_lists where group_id = ?", group)).isZero();
        assertThat(count("select count(*) from items where list_id in (?, ?)", active, archived)).isZero();
        assertThat(count("select count(*) from users where id = ?", user)).isEqualTo(1);
    }

    // --- helpers ---

    private void assertRejectedBy(String constraint, ThrowingCallable insert) {
        assertThatThrownBy(insert)
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(NestedExceptionUtils.getMostSpecificCause(e).getMessage())
                        .contains("\"" + constraint + "\""));
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private long insertUser(String firebaseUid) {
        return jdbc.queryForObject("""
                insert into users (firebase_uid, email, display_name, created_at)
                values (?, null, 'Test User', now()) returning id
                """, Long.class, firebaseUid);
    }

    private long insertGroup() {
        return jdbc.queryForObject("""
                insert into groups (name, close_day_of_week, close_local_time, time_zone, created_at)
                values ('Family', 'SATURDAY', '22:00', 'Asia/Jerusalem', now()) returning id
                """, Long.class);
    }

    private void insertMembership(long group, long user, String role) {
        jdbc.update("""
                insert into memberships (group_id, user_id, role, joined_at) values (?, ?, ?, now())
                """, group, user, role);
    }

    private void insertInvite(long group, Long createdBy, String code) {
        jdbc.update("""
                insert into invites (group_id, code, created_by, created_at, expires_at)
                values (?, ?, ?, now(), now() + interval '7 days')
                """, group, code, createdBy);
    }

    /** ARCHIVED lists get closed_at, ACTIVE lists none, so only the constraint under test can fail. */
    private long insertList(long group, String status) {
        return jdbc.queryForObject("""
                insert into week_lists (group_id, status, started_at, closes_at, closed_at)
                values (?, ?, now() - interval '7 days', now() + interval '1 day',
                        case when ? = 'ARCHIVED' then now() end)
                returning id
                """, Long.class, group, status, status);
    }

    private long insertItem(long list, String name, BigDecimal quantity, String unit, String category) {
        return jdbc.queryForObject("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                                   added_by_name, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'NEEDED', 'Mom', now(), now())
                returning id
                """, Long.class, list, name, name, quantity, unit, category);
    }

    private void insertItemWithStatus(long list, String status, String boughtByName, boolean withBoughtAt) {
        jdbc.update("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                                   added_by_name, created_at, updated_at, bought_by_name, bought_at)
                values (?, 'milk', 'milk', 1, 'PCS', 'DAIRY_EGGS', ?, 'Mom', now(), now(), ?,
                        case when ? then now() end)
                """, list, status, boughtByName, withBoughtAt);
    }
}
