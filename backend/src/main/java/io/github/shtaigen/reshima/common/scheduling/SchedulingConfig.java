package io.github.shtaigen.reshima.common.scheduling;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scheduling (ADR-011): on by default, off when {@code reshima.scheduling.enabled} is {@code false}. Tests turn
 * it off in {@code src/test/resources/config/application.yml}: a background run with the tests' clock would
 * archive lists in the middle of other tests. Without {@code @EnableScheduling} there is no
 * {@code ScheduledAnnotationBeanPostProcessor}, so no {@code @Scheduled} method runs and Boot creates no
 * scheduler.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "reshima.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
