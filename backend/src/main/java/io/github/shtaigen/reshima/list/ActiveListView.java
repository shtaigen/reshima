package io.github.shtaigen.reshima.list;

/**
 * The result of the active list view (ADR-010): the current ETag, and the body only when the client's
 * {@code If-None-Match} did not match. Built in one read-only transaction by {@link ListService#active}.
 */
sealed interface ActiveListView {

    ListETag etag();

    /** 304: the items were not read. */
    record NotModified(ListETag etag) implements ActiveListView {
    }

    /** 200: the body and the ETag come from the same list row. */
    record Modified(ListETag etag, ActiveListResponse body) implements ActiveListView {
    }
}
