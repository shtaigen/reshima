package io.github.shtaigen.reshima.support;

import static org.assertj.core.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for API tests that work with group data: users with fresh {@code sub}s (ids from {@code /api/me}),
 * groups, memberships written directly, the Problem Details bodies of ADR-005, {@code state(..)} for "the
 * database did not change", and the deterministic lock tests: a {@link LockHolder} takes a conflicting lock,
 * the request runs on a pool thread, and the test waits until PostgreSQL reports the request's session as
 * blocked by the holder ({@code pg_blocking_pids}). No sleep is the signal; every wait is bounded.
 */
public abstract class DataApiTest extends ApiTest {

    public static final String NOT_FOUND = """
            {"title":"Not Found","status":404,"detail":"Not found."}""";
    public static final String FORBIDDEN = """
            {"title":"Forbidden","status":403,"detail":"Access is denied."}""";
    public static final String BAD_REQUEST = """
            {"title":"Bad Request","status":400,"detail":"The request is invalid."}""";
    public static final String INTERNAL_ERROR = """
            {"title":"Internal Server Error","status":500,"detail":"An unexpected error occurred."}""";

    public static final JsonMapper JSON = JsonMapper.builder().build();

    public static final long WAIT_SECONDS = 10;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected DataSource dataSource;

    private ExecutorService pool;
    private ExecutorService background;

    public record TestUser(String token, long id, String displayName) {
    }

    @AfterEach
    void stopPool() {
        CLOSE_PROBE.reset();
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
        if (background != null) {
            background.shutdownNow();
            background = null;
        }
    }

    protected TestUser newUser(String displayName) throws Exception {
        String token = TestJwt.valid().claim("name", displayName).build();
        String body = mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new TestUser(token, ((Number) JsonPath.read(body, "$.id")).longValue(), displayName);
    }

    protected long createGroup(TestUser user, String name) throws Exception {
        String body = createGroupRequest(user, json(Map.of("name", name)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    protected ResultActions createGroupRequest(TestUser user, String jsonBody) throws Exception {
        return mvc.perform(bearer(post("/api/groups"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody));
    }

    /** A membership written directly, with any role and time (the join endpoint always writes MEMBER, now). */
    protected void addMember(long groupId, TestUser user, Role role, Instant joinedAt) {
        jdbc.update("insert into memberships (group_id, user_id, role, joined_at) values (?, ?, ?, ?)",
                groupId, user.id(), role.name(), Timestamp.from(joinedAt));
    }

    protected static String json(Object value) {
        return JSON.writeValueAsString(value);
    }

    protected static String body(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Everything of the group: the group row, its memberships, its lists, its invites and the items of its
     * lists; for "the database did not change".
     */
    protected List<List<Map<String, Object>>> state(long groupId) {
        return List.of(
                jdbc.queryForList("select * from groups where id = ?", groupId),
                jdbc.queryForList("select * from memberships where group_id = ? order by id", groupId),
                jdbc.queryForList("select * from week_lists where group_id = ? order by id", groupId),
                jdbc.queryForList("select * from invites where group_id = ? order by id", groupId),
                jdbc.queryForList("""
                        select i.* from items i join week_lists l on l.id = i.list_id
                        where l.group_id = ? order by i.id
                        """, groupId));
    }

    protected int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    protected Instant instant(String sql, Object... args) {
        OffsetDateTime value = jdbc.queryForObject(sql, OffsetDateTime.class, args);
        return value == null ? null : value.toInstant();
    }

    // --- deterministic lock tests ---

    /** A new holder transaction; close it with try-with-resources. */
    protected LockHolder holder() throws SQLException {
        return new LockHolder(dataSource);
    }

    /** Runs the request on a pool thread. */
    protected Future<MvcResult> submit(RequestBuilder request) {
        if (pool == null) {
            pool = Executors.newSingleThreadExecutor();
        }
        return pool.submit(() -> mvc.perform(request).andReturn());
    }

    protected static MvcResult result(Future<MvcResult> request) throws Exception {
        try {
            return request.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return fail("The request did not complete within " + WAIT_SECONDS + " s");
        }
    }

    /** Polls until a session is blocked by the holder's backend; fails after {@link #WAIT_SECONDS}. */
    protected void awaitBlockedBy(LockHolder holder) throws InterruptedException {
        awaitBlockedBy(holder.pid());
    }

    /**
     * Polls until a session is blocked by the backend {@code pid} (a holder, or a weekly close paused by
     * {@link ApiTest#CLOSE_PROBE}); fails after {@link #WAIT_SECONDS}.
     */
    protected void awaitBlockedBy(int pid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (count("select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))", pid) > 0) {
                return;
            }
            Thread.sleep(20);
        }
        fail("No session was blocked by backend " + pid + " within " + WAIT_SECONDS + " s");
    }

    /**
     * Runs {@code task} (for example the weekly close) on a thread of its own, so it can wait for a lock or a
     * probe while requests run through {@link #submit}.
     */
    protected <T> Future<T> runInBackground(Callable<T> task) {
        if (background == null) {
            background = Executors.newCachedThreadPool();
        }
        return background.submit(task);
    }

    /** The task's result, waiting at most {@link #WAIT_SECONDS}. */
    protected static <T> T awaitResult(Future<T> task) throws Exception {
        try {
            return task.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return fail("The task did not complete within " + WAIT_SECONDS + " s");
        }
    }
}
