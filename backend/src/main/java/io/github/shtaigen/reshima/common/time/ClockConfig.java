package io.github.shtaigen.reshima.common.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The application clock (ADR-007: "Time comes from a Clock bean"). Tests replace it with a settable clock.
 * Token checks do not use it: they keep {@code Clock.systemUTC()} (ADR-006), so a test clock never
 * affects authentication.
 */
@Configuration(proxyBeanMethods = false)
class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
