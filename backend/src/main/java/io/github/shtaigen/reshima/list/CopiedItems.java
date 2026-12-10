package io.github.shtaigen.reshima.list;

import java.util.List;

/** The result of {@link WeekList#copyItems}: entities, mapped to {@link CopyItemsResponse} by the service. */
record CopiedItems(List<Item> created, List<Item> increased) {
}
