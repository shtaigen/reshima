package io.github.shtaigen.shoppinglist.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR-013, NFR-07: the language choice and the locale list passed to AppCompat. */
class AppLanguageTest {
    @Test
    fun `ADR-013 System default passes an empty locale list`() {
        assertEquals("", AppLanguage.SYSTEM.tag)
    }

    @Test
    fun `ADR-013 English Hebrew and Russian pass en iw and ru`() {
        assertEquals("en", AppLanguage.ENGLISH.tag)
        assertEquals("iw", AppLanguage.HEBREW.tag)
        assertEquals("ru", AppLanguage.RUSSIAN.tag)
    }

    @Test
    fun `ADR-013 an empty list reads back as System default`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTags(""))
    }

    @Test
    fun `ADR-013 Hebrew reads back from iw, he and a tag with a region`() {
        assertEquals(AppLanguage.HEBREW, AppLanguage.fromLanguageTags("iw"))
        assertEquals(AppLanguage.HEBREW, AppLanguage.fromLanguageTags("he"))
        assertEquals(AppLanguage.HEBREW, AppLanguage.fromLanguageTags("iw-IL"))
    }

    @Test
    fun `ADR-013 English and Russian read back, also with a region and a second locale`() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLanguageTags("en"))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromLanguageTags("ru-RU"))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromLanguageTags("ru,en"))
    }

    @Test
    fun `ADR-013 a language we do not offer reads back as System default`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTags("fr-FR"))
    }

    @Test
    fun `ADR-013 every choice survives the round trip through its tag`() {
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromLanguageTags(it.tag)) }
    }
}
