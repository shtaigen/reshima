package io.github.shtaigen.reshima.list;

import org.springframework.stereotype.Component;

/** The production {@link CloseProbe}: does nothing. */
@Component("closeProbe")
class NoCloseProbe implements CloseProbe {

    @Override
    public void listLocked(long groupId) {
        // nothing in production
    }
}
