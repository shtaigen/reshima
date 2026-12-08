package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** ADR-005, ADR-007, NFR-02: an invite code is never logged, like a token. */
@ExtendWith(OutputCaptureExtension.class)
class InviteLogTest extends GroupApiTest {

    @Test
    void adr005_theCodeIsNotLogged_createJoinAnd404(CapturedOutput output) throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        String code = randomCode();
        String unknown = randomCode();
        CODES.force(code);

        createInvite(admin, group);
        join(newUser("Joiner"), code).andExpect(status().isOk());
        join(newUser("Other"), unknown).andExpect(status().isNotFound());

        assertThat(output.getAll()).doesNotContain(code).doesNotContain(unknown);
    }

    /** The 500 after three collisions is logged with its stack trace (ADR-005), without the codes tried. */
    @Test
    void adr005_theCodesAreNotLogged_in500AfterCollisions(CapturedOutput output) throws Exception {
        TestUser admin = newUser("Admin");
        long other = createGroup(admin, "Other");
        long group = createGroup(admin, "Home");
        String taken = randomCode();
        CODES.force(taken);
        createInvite(admin, other);
        CODES.force(taken, taken, taken);

        createInviteRequest(admin, group).andExpect(status().isInternalServerError());

        assertThat(output.getAll()).contains("500: unhandled exception").doesNotContain(taken);
    }
}
