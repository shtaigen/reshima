package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-012 navigation: the back stack never empties (NavDisplay rejects an empty one); the root follows the session. */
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

    /** Fails as soon as any single change leaves the list empty. */
    private class NeverEmptyBackStack(vararg keys: NavKey) : ArrayList<NavKey>(keys.toList()) {
        override fun removeAt(index: Int): NavKey = super.removeAt(index).also { check(isNotEmpty()) { "emptied" } }
    }

    @Test
    fun `ADR-012 resetTo leaves only the key and never empties the stack`() {
        val backStack = NeverEmptyBackStack(MyGroupsKey, SettingsKey)
        backStack.resetTo(SignInKey)
        assertEquals(listOf<NavKey>(SignInKey), backStack)
    }

    @Test
    fun `ADR-012 resetTo with a single key works and with the same key changes nothing`() {
        val backStack = NeverEmptyBackStack(SignInKey)
        backStack.resetTo(MyGroupsKey)
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
        backStack.resetTo(MyGroupsKey)
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
    }

    @Test
    fun `FR-02 signing out from Settings leaves only the sign-in screen`() {
        val backStack = NeverEmptyBackStack(MyGroupsKey, SettingsKey)
        backStack.followSession(signedIn = false)
        assertEquals(listOf<NavKey>(SignInKey), backStack)
    }

    @Test
    fun `FR-01 signing in replaces the sign-in screen with My groups`() {
        val backStack = NeverEmptyBackStack(SignInKey)
        backStack.followSession(signedIn = true)
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
    }

    @Test
    fun `ADR-012 a stack that already matches the session is kept`() {
        val signedIn = NeverEmptyBackStack(MyGroupsKey, SettingsKey)
        signedIn.followSession(signedIn = true)
        assertEquals(listOf<NavKey>(MyGroupsKey, SettingsKey), signedIn)
        val signedOut = NeverEmptyBackStack(SignInKey)
        signedOut.followSession(signedIn = false)
        assertEquals(listOf<NavKey>(SignInKey), signedOut)
    }

    @Test
    fun `ADR-012 push adds a group screen, and a double tap does not stack it twice`() {
        val backStack = mutableListOf<NavKey>(MyGroupsKey)
        backStack.push(GroupKey(7))
        backStack.push(GroupKey(7))
        assertEquals(listOf(MyGroupsKey, GroupKey(7)), backStack)
        backStack.push(GroupKey(8))
        assertEquals(listOf(MyGroupsKey, GroupKey(7), GroupKey(8)), backStack)
    }

    @Test
    fun `ADR-012 back from the group screen returns to My groups`() {
        val backStack = mutableListOf<NavKey>(MyGroupsKey, GroupKey(7))
        assertTrue(backStack.popUnlessRoot())
        assertEquals(listOf<NavKey>(MyGroupsKey), backStack)
    }
}
