package io.github.shtaigen.shoppinglist.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR-013: the Settings screen state and what it hands to AppCompat. */
class SettingsViewModelTest {
    private fun SettingsViewModel.ready() = uiState.value as SettingsUiState.Ready

    @Test
    fun `ADR-013 the initial state shows the stored Hebrew choice`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings(stored = "iw"))
        assertEquals(AppLanguage.HEBREW, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 with no stored choice System default is selected`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings(stored = ""))
        assertEquals(AppLanguage.SYSTEM, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 the options are System default, English, Hebrew and Russian in this order`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings())
        assertEquals(
            listOf(AppLanguage.SYSTEM, AppLanguage.ENGLISH, AppLanguage.HEBREW, AppLanguage.RUSSIAN),
            viewModel.ready().options,
        )
    }

    @Test
    fun `ADR-013 selecting Russian applies ru and updates the state`() {
        val settings = FakeAppLocaleSettings()
        val viewModel = SettingsViewModel(settings)
        viewModel.onLanguageSelected(AppLanguage.RUSSIAN)
        assertEquals(listOf("ru"), settings.applied)
        assertEquals(AppLanguage.RUSSIAN, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 selecting System default applies an empty list`() {
        val settings = FakeAppLocaleSettings(stored = "iw")
        val viewModel = SettingsViewModel(settings)
        viewModel.onLanguageSelected(AppLanguage.SYSTEM)
        assertEquals(listOf(""), settings.applied)
        assertEquals(AppLanguage.SYSTEM, viewModel.ready().selected)
    }
}
