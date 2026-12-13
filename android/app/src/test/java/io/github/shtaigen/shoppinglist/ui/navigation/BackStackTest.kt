package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-012 navigation: back never empties the back stack (NavDisplay rejects an empty one). */
class BackStackTest {
    @Test
    fun `ADR-012 back from Settings returns to My groups`() {
        val backStack = mutableListOf<NavKey>(MyGroupsKey, SettingsKey)
        assertTrue(backStack.popUnlessRoot())
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
    }

    @Test
    fun `ADR-012 back on My groups keeps it on the stack`() {
        val backStack = mutableListOf<NavKey>(MyGroupsKey)
        assertFalse(backStack.popUnlessRoot())
        assertFalse(backStack.popUnlessRoot())
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
    }
}
