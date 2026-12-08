package io.github.shtaigen.reshima.user;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/me}: the caller, created on the first call (ADR-006, FR-01). */
@RestController
class MeController {

    @GetMapping("/api/me")
    MeResponse me(@Parameter(hidden = true) CurrentUser user) {
        return new MeResponse(user.id(), user.email(), user.displayName());
    }
}
