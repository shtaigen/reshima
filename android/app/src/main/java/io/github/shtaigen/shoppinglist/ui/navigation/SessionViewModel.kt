package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.shtaigen.shoppinglist.data.auth.AuthRepository
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/** Activity-scoped: the session that decides the root screen (ADR-012 step 2b). */
@HiltViewModel
class SessionViewModel @Inject constructor(auth: AuthRepository) : ViewModel() {
    val session: StateFlow<SessionState> = auth.session
}
