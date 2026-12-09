package io.github.shtaigen.reshima.support;

import io.github.shtaigen.reshima.list.CloseProbe;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The test {@link CloseProbe} (ADR-011 races): armed with {@link #pauseAt} for one group, the close of that
 * group stops right after step 2, while it holds the group lock and the list lock. It first records the
 * close's backend pid ({@code pg_backend_pid()} through {@code JdbcTemplate}, which runs on the close
 * transaction's own connection), so a test can wait until a request is blocked by exactly that backend
 * ({@link DataApiTest#awaitBlockedBy(int)}). Every wait is bounded; a close that is never released throws, so
 * it rolls back and the test fails. Not armed, it does nothing, as in production.
 */
public final class PausingCloseProbe implements CloseProbe {

    private volatile Long groupId;
    private volatile JdbcTemplate jdbc;
    private volatile CountDownLatch entered = new CountDownLatch(1);
    private volatile CountDownLatch release = new CountDownLatch(1);
    private volatile int pid;

    /** Arms the probe for the next close of {@code groupId} only. */
    public void pauseAt(long groupId, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.entered = new CountDownLatch(1);
        this.release = new CountDownLatch(1);
        this.pid = 0;
        this.groupId = groupId;
    }

    /** Disarms the probe and lets a paused close go on. */
    public void reset() {
        groupId = null;
        release.countDown();
    }

    @Override
    public void listLocked(long groupId) {
        Long armed = this.groupId;
        if (armed == null || armed != groupId) {
            return;
        }
        this.groupId = null; // one pause only
        Integer backend = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        pid = backend == null ? 0 : backend;
        entered.countDown();
        try {
            if (!release.await(DataApiTest.WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The paused close was not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while paused", e);
        }
    }

    /** Waits until the armed close holds both locks; returns its backend pid. */
    public int awaitPaused() throws InterruptedException {
        if (!entered.await(DataApiTest.WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("The close did not reach the probe within " + DataApiTest.WAIT_SECONDS + " s");
        }
        return pid;
    }

    /** Lets the paused close go on (archive, flush, insert, commit). */
    public void release() {
        release.countDown();
    }
}
