package io.github.shtaigen.shoppinglist.feature.groups

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Loading and error states come with the network in step 2b. */
sealed interface MyGroupsUiState {
    data object Empty : MyGroupsUiState
}

@HiltViewModel
class MyGroupsViewModel @Inject constructor() : ViewModel() {
    private val _uiState = MutableStateFlow<MyGroupsUiState>(MyGroupsUiState.Empty)
    val uiState: StateFlow<MyGroupsUiState> = _uiState.asStateFlow()
}
