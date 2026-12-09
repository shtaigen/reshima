package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Logs of the weekly close (ADR-011, NFR-02): ids and instants only, no names; nothing when nothing is due. */
@ExtendWith(OutputCaptureExtension.class)
class WeeklyCloseLogTest extends ListApiTest {

    @Test
    void nfr02_closeInfoLine_idsOnly_noGroupName(CapturedOutput output) throws Exception {
        String name = "family-" + UUID.randomUUID();
        TestUser user = newUser("user-" + UUID.randomUUID());
        long group = createGroup(user, name);
        long list = activeListId(group);

        runCloseAt(FIRST_CLOSE);

        long next = activeListId(group);
        String line = "Weekly close: group " + group + " list " + list + " archived, new list " + next
                + " closes at " + SECOND_CLOSE;
        assertThat(Pattern.compile("INFO.*" + Pattern.quote(line) + "\\R").matcher(output.getAll()).find()).isTrue();
        assertThat(output.getAll()).doesNotContain(name).doesNotContain(user.displayName());
    }

    /**
     * The job runs every minute: a run with nothing due writes no line at all, also at DEBUG. So a group whose
     * list is not due is not even visited (no "skipped" line): the candidates are only the due lists.
     */
    @Test
    void adr011_nothingDue_writesNothing_evenAtDebug(CapturedOutput output) throws Exception {
        owner("Mom");
        runCloseAt(FIRST_CLOSE); // closes whatever is due at this moment, also lists of other test classes
        Logger jobLog = (Logger) LoggerFactory.getLogger(WeeklyCloseJob.class);
        Level level = jobLog.getLevel();
        jobLog.setLevel(Level.DEBUG);
        int before = output.getAll().length();
        try {
            closeJob.run();
        } finally {
            jobLog.setLevel(level);
        }

        assertThat(output.getAll().substring(before)).isEmpty();
    }
}
