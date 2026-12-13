package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.navigation3.runtime.NavKey

/**
 * Removes the top key unless it is the only one, and returns whether it did.
 *
 * NavDisplay rejects an empty back stack. On the start screen it disables its own back handler
 * (no previous entries), so the system handles back and the app leaves; this guard covers the
 * direct calls from the toolbar arrow.
 */
fun MutableList<NavKey>.popUnlessRoot(): Boolean {
    if (size <= 1) return false
    removeAt(lastIndex)
    return true
}
