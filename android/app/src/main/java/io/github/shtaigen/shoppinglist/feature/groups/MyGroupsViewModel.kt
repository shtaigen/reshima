package io.github.shtaigen.shoppinglist.feature.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.shtaigen.shoppinglist.data.groups.Group
import io.github.shtaigen.shoppinglist.data.groups.GroupsRepository
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LoadError { UNAVAILABLE, NO_CONNECTION, OTHER }

sealed interface MyGroupsUiState {
    data object Loading : MyGroupsUiState

    data object Empty : MyGroupsUiState

    data class Content(val groups: List<Group>) : MyGroupsUiState

    data class Error(val kind: LoadError) : MyGroupsUiState
}

enum class CreateError { NAME_INVALID, UNAVAILABLE, NO_CONNECTION, OTHER }

sealed interface CreateGroupUiState {
    data object Hidden : CreateGroupUiState

    data class Editing(
        val name: String,
        val inProgress: Boolean = false,
        val error: CreateError? = null,
    ) : CreateGroupUiState {
        val check: NameCheck get() = GroupName.check(name)

        /** Code points of the stripped name, the same value [check] uses (BR-16). */
        val length: Int get() = GroupName.length(name)

        val canCreate: Boolean get() = check == NameCheck.OK && !inProgress
    }
}

/** "My groups" (FR-05) and "Create group" (FR-04, BR-16); ADR-012 step 2b. */
@HiltViewModel
class MyGroupsViewModel @Inject constructor(
    private val groups: GroupsRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow<MyGroupsUiState>(MyGroupsUiState.Loading)
    val uiState: StateFlow<MyGroupsUiState> = _uiState.asStateFlow()

    private val _createState = MutableStateFlow<CreateGroupUiState>(CreateGroupUiState.Hidden)
    val createState: StateFlow<CreateGroupUiState> = _createState.asStateFlow()

    init {
        load()
    }

    fun onRetry() = load()

    /** The group screen reported a left or deleted group (a Navigation 3 result, ADR-012 step 2c-1). */
    fun onGroupsChanged() = load()

    private fun load() {
        _uiState.value = MyGroupsUiState.Loading
        viewModelScope.launch {
            _uiState.value =
                when (val result = groups.myGroups()) {
                    is ApiResult.Success ->
                        if (result.value.isEmpty()) MyGroupsUiState.Empty else MyGroupsUiState.Content(result.value)
                    is ApiResult.Failure ->
                        when (result.error) {
                            // The session has ended; navigation replaces this screen with sign-in.
                            ApiError.UNAUTHORIZED -> MyGroupsUiState.Loading
                            ApiError.UNAVAILABLE -> MyGroupsUiState.Error(LoadError.UNAVAILABLE)
                            ApiError.NO_CONNECTION -> MyGroupsUiState.Error(LoadError.NO_CONNECTION)
                            // Step 2b behaviour: 404, 403 and 409 are the general error here.
                            ApiError.BAD_REQUEST,
                            ApiError.NOT_FOUND,
                            ApiError.FORBIDDEN,
                            is ApiError.Conflict,
                            ApiError.OTHER,
                            -> MyGroupsUiState.Error(LoadError.OTHER)
                        }
                }
        }
    }

    fun onCreateClick() {
        _createState.value = CreateGroupUiState.Editing(name = "")
    }

    fun onNameChange(name: String) {
        _createState.update { state ->
            if (state is CreateGroupUiState.Editing && !state.inProgress) {
                state.copy(name = name, error = null)
            } else {
                state
            }
        }
    }

    fun onCreateDismiss() {
        val state = _createState.value
        if (state is CreateGroupUiState.Editing && state.inProgress) return
        _createState.value = CreateGroupUiState.Hidden
    }

    fun onCreateConfirm() {
        val state = _createState.value as? CreateGroupUiState.Editing ?: return
        if (!state.canCreate) return
        _createState.value = state.copy(inProgress = true, error = null)
        viewModelScope.launch {
            when (val result = groups.create(GroupName.strip(state.name))) {
                is ApiResult.Success -> {
                    _createState.value = CreateGroupUiState.Hidden
                    load()
                }
                is ApiResult.Failure -> {
                    val error =
                        when (result.error) {
                            // The session has ended; navigation replaces this screen with sign-in.
                            ApiError.UNAUTHORIZED -> null
                            ApiError.BAD_REQUEST -> CreateError.NAME_INVALID
                            ApiError.UNAVAILABLE -> CreateError.UNAVAILABLE
                            ApiError.NO_CONNECTION -> CreateError.NO_CONNECTION
                            // Step 2b behaviour: 404, 403 and 409 are the general error here.
                            ApiError.NOT_FOUND,
                            ApiError.FORBIDDEN,
                            is ApiError.Conflict,
                            ApiError.OTHER,
                            -> CreateError.OTHER
                        }
                    _createState.value = state.copy(inProgress = false, error = error)
                }
            }
        }
    }
}
