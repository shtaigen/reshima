package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.stat.SessionStatistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * ADR-004 / ADR-007 add: the locking statement is the first to put anything list-related into the persistence
 * context, and it loads only the {@code WeekList}; the items are not loaded until {@code addItem} reads them,
 * in a new statement after the lock. So no stale list or item can come from the persistence context.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ItemLoadTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    WeekListRepository weekLists;

    @PersistenceContext
    EntityManager entityManager;

    @Test
    void adr007_lockLoadsOnlyTheList_itemsLoadAfterTheLock() {
        long user = jdbc.queryForObject("""
                insert into users (firebase_uid, email, display_name, created_at)
                values ('uid-load-' || gen_random_uuid(), null, 'Mom', now()) returning id
                """, Long.class);
        long group = jdbc.queryForObject("""
                insert into groups (name, close_day_of_week, close_local_time, time_zone, created_at)
                values ('Family', 'SATURDAY', '22:00', 'Asia/Jerusalem', now()) returning id
                """, Long.class);
        jdbc.update("insert into memberships (group_id, user_id, role, joined_at) values (?, ?, 'ADMIN', now())",
                group, user);
        long list = jdbc.queryForObject("""
                insert into week_lists (group_id, status, started_at, closes_at)
                values (?, 'ACTIVE', now(), now() + interval '1 day') returning id
                """, Long.class, group);
        jdbc.update("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                                   added_by_name, created_at, updated_at)
                values (?, 'Milk', 'milk', 1, 'PCS', 'DAIRY_EGGS', 'NEEDED', 'Mom', now(), now())
                """, list);
        SessionStatistics statistics = entityManager.unwrap(Session.class).getStatistics();
        assertThat(statistics.getEntityCount()).isZero();

        WeekList locked = weekLists.lockForCaller(list, group, user).orElseThrow();

        assertThat(statistics.getEntityCount()).isEqualTo(1);
        assertThat(Hibernate.isInitialized(locked.getItems())).isFalse();

        locked.addItem(new NewItem("Bread", "bread", new BigDecimal("1.00"), Unit.PCS, Category.BAKERY, null),
                null, user, "Mom", java.time.Instant.now());

        assertThat(Hibernate.isInitialized(locked.getItems())).isTrue();
        assertThat(locked.getItems()).extracting(Item::getName).containsExactly("Milk", "Bread");
        assertThat(statistics.getEntityCount()).isEqualTo(2); // the list and the loaded item; Bread is not persisted yet
    }
}
