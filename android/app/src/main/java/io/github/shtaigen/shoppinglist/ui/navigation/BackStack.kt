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

/**
 * Adds [key] unless it is already on top, so a double tap does not stack the same screen twice
 * (ADR-012 step 2c-1; equal keys would also share one content key in NavDisplay).
 */
fun MutableList<NavKey>.push(key: NavKey) {
    if (lastOrNull() != key) add(key)
}

/**
 * Makes [key] the only entry. The new key is added before the others are removed, so the stack is
 * never empty, not even between two changes (NavDisplay rejects an empty back stack).
 */
fun MutableList<NavKey>.resetTo(key: NavKey) {
    if (size == 1 && first() == key) return
    add(key)
    while (size > 1) removeAt(0)
}

/**
 * Navigation follows the Firebase session (ADR-012 step 2b): signed out → only the sign-in screen;
 * signed in while the sign-in screen is the root → "My groups". Otherwise the stack is kept.
 */
fun MutableList<NavKey>.followSession(signedIn: Boolean) {
    val onSignIn = firstOrNull() == SignInKey
    when {
        signedIn && onSignIn -> resetTo(MyGroupsKey)
        !signedIn && !onSignIn -> resetTo(SignInKey)
    }
}
