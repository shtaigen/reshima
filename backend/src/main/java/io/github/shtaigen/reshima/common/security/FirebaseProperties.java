package io.github.shtaigen.reshima.common.security;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Firebase project the backend accepts tokens for (ADR-006). Issuer and audience derive from the id.
 *
 * @param projectId Firebase project id, {@code reshima-1}
 */
@Validated
@ConfigurationProperties("reshima.firebase")
public record FirebaseProperties(@NotBlank String projectId) {
}
