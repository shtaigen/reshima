package io.github.shtaigen.shoppinglist.ui.navigation

/**
 * A Navigation 3 result (`ResultEventBus`): the group screen was closed because the caller left or the
 * group is gone, so "My groups" loads its list again (ADR-012 step 2c-1). Plain back sends nothing.
 */
data object GroupsChanged
