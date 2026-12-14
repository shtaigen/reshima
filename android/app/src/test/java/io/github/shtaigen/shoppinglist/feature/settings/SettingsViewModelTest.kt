package io.github.shtaigen.shoppinglist.feature.settings

import io.github.shtaigen.shoppinglist.data.auth.FakeAuthRepository
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import io.github.shtaigen.shoppinglist.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** ADR-013: the Settings screen state and what it hands to AppCompat; FR-02 sign out. */
class SettingsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val auth = FakeAuthRepository(initial = SessionState.SignedIn)

    private fun SettingsViewModel.ready() = uiState.value as SettingsUiState.Ready

    @Test
    fun `ADR-013 the initial state shows the stored Hebrew choice`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings(stored = "iw"), auth)
        assertEquals(AppLanguage.HEBREW, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 with no stored choice System default is selected`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings(stored = ""), auth)
        assertEquals(AppLanguage.SYSTEM, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 the options are System default, English, Hebrew and Russian in this order`() {
        val viewModel = SettingsViewModel(FakeAppLocaleSettings(), auth)
        assertEquals(
            listOf(AppLanguage.SYSTEM, AppLanguage.ENGLISH, AppLanguage.HEBREW, AppLanguage.RUSSIAN),
            viewModel.ready().options,
        )
    }

    @Test
    fun `ADR-013 selecting Russian applies ru and updates the state`() {
        val settings = FakeAppLocaleSettings()
        val viewModel = SettingsViewModel(settings, auth)
        viewModel.onLanguageSelected(AppLanguage.RUSSIAN)
        assertEquals(listOf("ru"), settings.applied)
        assertEquals(AppLanguage.RUSSIAN, viewModel.ready().selected)
    }

    @Test
    fun `ADR-013 selecting System default applies an empty list`() {
        val settings = FakeAppLocaleSettings(stored = "iw")
        val viewModel = SettingsViewModel(settings, auth)
        viewModel.onLanguageSelected(AppLanguage.SYSTEM)
        assertEquals(listOf(""), settings.applied)
        assertEquals(AppLanguage.SYSTEM, viewModel.ready().selected)
    }

    @Test
    fun `FR-02 sign out signs out once, with no confirmation`() =
        runTest {
            val viewModel = SettingsViewModel(FakeAppLocaleSettings(), auth)
            viewModel.onSignOut()
            testScheduler.advanceUntilIdle()
            assertEquals(1, auth.signOutCalls)
            assertEquals(SessionState.SignedOut(expired = false), auth.session.value)
        }
}
