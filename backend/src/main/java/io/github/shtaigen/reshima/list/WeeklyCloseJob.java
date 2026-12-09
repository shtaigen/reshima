package io.github.shtaigen.reshima.list;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The weekly close (ADR-011 "Close job", FR-20, LS-02): every minute (fixed delay, so runs never overlap),
 * every ACTIVE list with {@code closes_at <= now} is archived and the next empty one started, one transaction
 * per group ({@link WeekListCloser}). Scheduled only when {@code reshima.scheduling.enabled} is on
 * ({@code common/scheduling/SchedulingConfig}); tests call {@link #run()} directly.
 *
 * <p>Logs (ADR-011, NFR-02): INFO per closed group, ERROR with the stack trace per failed group, DEBUG per
 * skipped group, nothing for a run with nothing due. Ids and instants only, never names.
 */
@Component
public class WeeklyCloseJob {

    private static final Logger log = LoggerFactory.getLogger(WeeklyCloseJob.class);

    private final WeekListRepository weekLists;
    private final WeekListCloser closer;
    private final Clock clock;

    WeeklyCloseJob(WeekListRepository weekLists, WeekListCloser closer, Clock clock) {
        this.weekLists = weekLists;
        this.closer = closer;
        this.clock = clock;
    }

    /**
     * One run: one {@code now} from the {@code Clock} bean, truncated to microseconds (ADR-003); the due groups
     * read without a lock; then each group closed in its own transaction. A failing group rolls back alone and
     * does not stop the run; the next run retries it.
     */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void run() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (long groupId : weekLists.findDueGroupIds(now)) {
            try {
                switch (closer.close(groupId, now)) {
                    case CloseResult.Closed closed -> log.info(
                            "Weekly close: group {} list {} archived, new list {} closes at {}",
                            closed.groupId(), closed.archivedListId(), closed.newListId(), closed.newClosesAt());
                    case CloseResult.Skipped skipped -> log.debug(
                            "Weekly close skipped group {}: {}", skipped.groupId(), skipped.reason());
                }
            } catch (RuntimeException e) {
                log.error("Weekly close failed for group {}", groupId, e);
            }
        }
    }
}
