package io.github.shtaigen.reshima.common.error;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Test-only endpoints that trigger each error ADR-005 covers. Lives in test sources only. */
@RestController
@RequestMapping("/api/test/problems")
class ProblemDetailsTestController {

    record ValidatedBody(@Size(max = 3) String name, @NotNull Integer count) {
    }

    record CountBody(int count) {
    }

    @PostMapping("/validated")
    void validated(@Valid @RequestBody ValidatedBody body) {
    }

    @PostMapping("/count")
    int count(@RequestBody CountBody body) {
        return body.count();
    }

    @GetMapping("/typed")
    int typed(@RequestParam int n) {
        return n;
    }

    @GetMapping("/positive")
    int positive(@RequestParam @Min(1) int n) {
        return n;
    }

    @PostMapping(value = "/json", consumes = MediaType.APPLICATION_JSON_VALUE)
    void json(@RequestBody Map<String, Object> body) {
    }

    @GetMapping("/boom")
    void boom() {
        throw new IllegalStateException("secret-message");
    }
}
