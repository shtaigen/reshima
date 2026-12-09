package io.github.shtaigen.reshima.list;

/**
 * Called by {@link WeekListCloser} right after close step 2, while the close holds the group lock and the list
 * lock (ADR-011). In production it does nothing ({@link NoCloseProbe}); tests replace it to stop the close
 * there, so the races "an item change waits for the close" and "the leave waits for the close" are
 * deterministic.
 */
public interface CloseProbe {

    void listLocked(long groupId);
}
