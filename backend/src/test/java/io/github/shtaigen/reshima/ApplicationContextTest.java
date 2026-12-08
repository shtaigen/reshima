package io.github.shtaigen.reshima;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The context starts against postgres:18.7, Flyway applies V1 and {@code ddl-auto: validate} passes (ADR-003).
 * Since step 1b validate compares the {@code User} entity with the {@code users} table; since step 1c also
 * {@code Group}, {@code Membership} and {@code WeekList} with their tables.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ApplicationContextTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void contextStarts_flywayAppliesV1_ddlValidatePasses() {
        Boolean v1Success = jdbc.queryForObject(
                "select success from flyway_schema_history where version = '1'", Boolean.class);
        assertThat(v1Success).isTrue();

        List<String> tables = jdbc.queryForList("""
                select table_name from information_schema.tables
                where table_schema = 'public' and table_name <> 'flyway_schema_history'
                order by table_name
                """, String.class);
        assertThat(tables).containsExactly("groups", "invites", "items", "memberships", "users", "week_lists");
    }
}
