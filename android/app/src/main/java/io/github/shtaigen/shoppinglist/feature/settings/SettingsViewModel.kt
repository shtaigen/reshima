package io.github.shtaigen.shoppinglist.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.shtaigen.shoppinglist.data.auth.AuthRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SettingsUiState {
    data class Ready(val selected: AppLanguage, val options: List<AppLanguage>) : SettingsUiState
}

/** Settings screen (requirements section 6): the app language (ADR-013) and sign out (FR-02). */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val localeSettings: AppLocaleSettings,
    private val auth: AuthRepository,
) : ViewModel() {
    private val _uiState =
        MutableStateFlow<SettingsUiState>(
            SettingsUiState.Ready(
                selected = AppLanguage.fromLanguageTags(localeSettings.currentTags()),
                options = AppLanguage.entries,
            ),
        )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    /** Applying a language recreates the Activity; this ViewModel lives in the entry's store and survives it. */
    fun onLanguageSelected(language: AppLanguage) {
        localeSettings.apply(language.tag)
        _uiState.value = SettingsUiState.Ready(selected = language, options = AppLanguage.entries)
    }

    /** FR-02, no confirmation (ADR-012 step 2b). Navigation follows the session to the sign-in screen. */
    fun onSignOut() {
        viewModelScope.launch { auth.signOut() }
    }
}
