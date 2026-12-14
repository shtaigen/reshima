package io.github.shtaigen.shoppinglist.feature.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.shtaigen.shoppinglist.data.auth.AuthRepository
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import io.github.shtaigen.shoppinglist.data.auth.SignInHost
import io.github.shtaigen.shoppinglist.data.auth.SignInResult
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SignInMessage { EXPIRED, NO_GOOGLE_ACCOUNT, NO_CONNECTION, FAILED }

sealed interface SignInUiState {
    data class Idle(val message: SignInMessage?) : SignInUiState

    data object InProgress : SignInUiState
}

/** Sign in with Google (FR-01, ADR-012 step 2b). After a success, navigation follows the session. */
@HiltViewModel
class SignInViewModel @Inject constructor(
    private val auth: AuthRepository,
) : ViewModel() {
    private val _uiState =
        MutableStateFlow<SignInUiState>(
            SignInUiState.Idle(
                message =
                    if (auth.session.value == SessionState.SignedOut(expired = true)) SignInMessage.EXPIRED else null,
            ),
        )
    val uiState: StateFlow<SignInUiState> = _uiState.asStateFlow()

    fun onSignInClick(host: SignInHost) {
        if (_uiState.value == SignInUiState.InProgress) return
        _uiState.value = SignInUiState.InProgress
        viewModelScope.launch {
            val message =
                when (auth.signInWithGoogle(host)) {
                    SignInResult.Success, SignInResult.Cancelled -> null
                    SignInResult.NoGoogleAccount -> SignInMessage.NO_GOOGLE_ACCOUNT
                    SignInResult.NoConnection -> SignInMessage.NO_CONNECTION
                    SignInResult.Failed -> SignInMessage.FAILED
                }
            _uiState.value = SignInUiState.Idle(message)
        }
    }
}
