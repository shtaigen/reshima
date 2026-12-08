package io.github.shtaigen.reshima.support;

import io.github.shtaigen.reshima.group.InviteCodeGenerator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The invite code generator of all API tests ({@link ApiTest#CODES}): codes a test forced first, in order,
 * then random codes from the real generator. Emptied before each test.
 */
public final class ForcedInviteCodes extends InviteCodeGenerator {

    private final Queue<String> forced = new ConcurrentLinkedQueue<>();

    /** The next {@code next()} calls return these codes, in this order. */
    public void force(String... codes) {
        forced.addAll(List.of(codes));
    }

    public void reset() {
        forced.clear();
    }

    @Override
    public String next() {
        String code = forced.poll();
        return code != null ? code : super.next();
    }
}
