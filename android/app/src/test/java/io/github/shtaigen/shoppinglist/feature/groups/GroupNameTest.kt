package io.github.shtaigen.shoppinglist.feature.groups

import org.junit.Assert.assertEquals
import org.junit.Test

/** BR-16 on the client: the server's rules (Java `strip()`, 50 code points), never stricter (NFR-04). */
class GroupNameTest {
    @Test
    fun `BR-16 surrounding whitespace is stripped, inner spaces are kept`() {
        assertEquals("Home  sweet", GroupName.strip(" \t Home  sweet \n"))
        assertEquals(NameCheck.OK, GroupName.check("  Home  "))
    }

    @Test
    fun `BR-16 a name of whitespace only is blank`() {
        assertEquals(NameCheck.BLANK, GroupName.check(""))
        assertEquals(NameCheck.BLANK, GroupName.check("   \t\n"))
        assertEquals(NameCheck.BLANK, GroupName.check(" 　")) // em space, ideographic space
    }

    @Test
    fun `BR-16 NFR-04 a no-break space is not whitespace for Java strip, so the name is valid`() {
        assertEquals(" ", GroupName.strip(" "))
        assertEquals(NameCheck.OK, GroupName.check(" "))
        assertEquals(NameCheck.OK, GroupName.check(" "))
    }

    @Test
    fun `BR-16 50 code points are allowed, 51 are too long`() {
        val fifty = "😀".repeat(50) // 100 UTF-16 chars
        assertEquals(100, fifty.length)
        assertEquals(NameCheck.OK, GroupName.check(fifty))
        assertEquals(NameCheck.TOO_LONG, GroupName.check(fifty + "a"))
        assertEquals(NameCheck.OK, GroupName.check("  " + "a".repeat(50) + "  "))
    }

    @Test
    fun `BR-16 the counter counts code points of the stripped name`() {
        assertEquals(2, GroupName.length("  😀a  "))
        assertEquals(0, GroupName.length("   "))
    }
}
