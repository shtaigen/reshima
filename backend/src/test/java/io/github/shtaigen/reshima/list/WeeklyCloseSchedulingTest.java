package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.shtaigen.reshima.common.scheduling.SchedulingConfig;
import io.github.shtaigen.reshima.support.ApiTest;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Scheduling of the weekly close (ADR-011): with {@code reshima.scheduling.enabled} on (or missing) the job's
 * {@code run} is registered with a fixed delay of one minute; with it off, and in the tests' shared context,
 * nothing is scheduled. Registration is read from Spring's {@link ScheduledTaskHolder}, without waiting a minute.
 * The small contexts hold only {@link SchedulingConfig} and the job with mocked collaborators: the first run
 * starts at once (no initial delay) and finds no candidates.
 */
class WeeklyCloseSchedulingTest extends ApiTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class)
            .withBean(WeeklyCloseJob.class, () -> new WeeklyCloseJob(
                    mock(WeekListRepository.class), mock(WeekListCloser.class), Clock.systemUTC()));

    @Autowired
    ApplicationContext context;

    @Test
    void adr011_propertyOn_taskRegistered_fixedDelayOneMinute() {
        runner.withPropertyValues("reshima.scheduling.enabled=true").run(WeeklyCloseSchedulingTest::assertRegistered);
    }

    @Test
    void adr011_propertyMissing_onByDefault_taskRegistered() {
        runner.run(WeeklyCloseSchedulingTest::assertRegistered);
    }

    @Test
    void adr011_propertyOff_noTask() {
        runner.withPropertyValues("reshima.scheduling.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ScheduledTaskHolder.class));
    }

    /** The tests' default ({@code config/application.yml}): no background run with the test clock. */
    @Test
    void adr011_testsDefault_schedulingOff() {
        assertThat(context.getBeanNamesForType(ScheduledTaskHolder.class)).isEmpty();
        assertThat(context.getBean(WeeklyCloseJob.class)).isNotNull();
    }

    private static void assertRegistered(AssertableApplicationContext ctx) {
        assertThat(ctx).hasSingleBean(ScheduledTaskHolder.class);
        assertThat(ctx.getBean(ScheduledTaskHolder.class).getScheduledTasks()).singleElement().satisfies(task -> {
            assertThat(task.getTask()).isInstanceOf(FixedDelayTask.class);
            assertThat(((FixedDelayTask) task.getTask()).getIntervalDuration()).isEqualTo(Duration.ofMinutes(1));
            // Task wraps the runnable; its toString() is ScheduledMethodRunnable's "<class>.<method>" (Spring 7.1).
            assertThat(task.getTask().getRunnable()).hasToString(WeeklyCloseJob.class.getName() + ".run");
        });
    }
}
