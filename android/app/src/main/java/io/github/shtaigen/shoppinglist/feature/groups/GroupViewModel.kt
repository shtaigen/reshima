package io.github.shtaigen.shoppinglist.feature.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.shtaigen.shoppinglist.data.groups.Group
import io.github.shtaigen.shoppinglist.data.groups.GroupRole
import io.github.shtaigen.shoppinglist.data.groups.GroupsRepository
import io.github.shtaigen.shoppinglist.data.groups.Member
import io.github.shtaigen.shoppinglist.data.me.MeRepository
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.ConflictCodes
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface GroupUiState {
    data object Loading : GroupUiState

    data class Error(val kind: LoadError) : GroupUiState

    /** 404 (BR-01): the caller was removed or the group was deleted. The screen shows the text, then returns. */
    data object Gone : GroupUiState

    /** The caller has left (FR-10): the screen returns to "My groups" at once. */
    data object Left : GroupUiState

    data class Content(
        val group: Group,
        val rows: List<MemberRow>,
        /** An action or the refresh after it is running: menus and "Leave group" are disabled. */
        val busy: Boolean = false,
        val dialog: GroupDialog? = null,
        val message: GroupMessage? = null,
    ) : GroupUiState {
        /** BR-03: leaving as the only member deletes the group. */
        val onlyMember: Boolean get() = rows.size == 1
    }
}

data class MemberRow(val member: Member, val isMe: Boolean, val actions: List<MemberAction>)

enum class MemberAction { MAKE_ADMIN, MAKE_MEMBER, REMOVE }

/** Confirmations before remove, leave and self-demotion (ADR-012 step 2c-1). */
sealed interface GroupDialog {
    data class ConfirmRemove(val member: Member) : GroupDialog

    data class ConfirmLeave(val onlyMember: Boolean) : GroupDialog

    data object ConfirmSelfDemotion : GroupDialog
}

/** Results of a failed action, shown as a snackbar (ADR-012 step 2c-1). */
enum class GroupMessage { LAST_ADMIN, NOT_ADMIN, UNAVAILABLE, NO_CONNECTION, OTHER }

/**
 * The group screen (FR-08, FR-09, FR-10; BR-02, BR-03; ADR-012 step 2c-1). The server decides every
 * rule (NFR-04); the menus only hide what it would refuse.
 */
@HiltViewModel(assistedFactory = GroupViewModel.Factory::class)
class GroupViewModel @AssistedInject constructor(
    @Assisted private val groupId: Long,
    private val groups: GroupsRepository,
    private val me: MeRepository,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Long): GroupViewModel
    }

    private val _uiState = MutableStateFlow<GroupUiState>(GroupUiState.Loading)
    val uiState: StateFlow<GroupUiState> = _uiState.asStateFlow()

    /** The caller's `users.id` from `GET /api/me`, set by the last full load. */
    private var myId: Long? = null

    init {
        load()
    }

    fun onRetry() = load()

    /** The group, the members and `/api/me` together; any failure is one error with "Retry". */
    private fun load() {
        _uiState.value = GroupUiState.Loading
        viewModelScope.launch {
            val (group, members, id) =
                coroutineScope {
                    val group = async { groups.group(groupId) }
                    val members = async { groups.members(groupId) }
                    val id = async { me.myId() }
                    Triple(group.await(), members.await(), id.await())
                }
            _uiState.value =
                when {
                    group is ApiResult.Failure -> loadFailure(group.error)
                    members is ApiResult.Failure -> loadFailure(members.error)
                    id is ApiResult.Failure -> loadFailure(id.error)
                    else -> {
                        val myId = (id as ApiResult.Success).value
                        this@GroupViewModel.myId = myId
                        content(
                            (group as ApiResult.Success).value,
                            (members as ApiResult.Success).value,
                            myId,
                        )
                    }
                }
        }
    }

    /** A menu item on a row; only actions the row offers are run. */
    fun onAction(userId: Long, action: MemberAction) {
        val state = idleContent() ?: return
        val row = state.rows.firstOrNull { it.member.userId == userId } ?: return
        if (action !in row.actions) return
        when (action) {
            MemberAction.MAKE_ADMIN -> changeRole(userId, GroupRole.ADMIN)
            MemberAction.MAKE_MEMBER ->
                if (row.isMe) {
                    _uiState.value = state.copy(dialog = GroupDialog.ConfirmSelfDemotion)
                } else {
                    changeRole(userId, GroupRole.MEMBER)
                }
            MemberAction.REMOVE -> _uiState.value = state.copy(dialog = GroupDialog.ConfirmRemove(row.member))
        }
    }

    fun onLeaveClick() {
        val state = idleContent() ?: return
        _uiState.value = state.copy(dialog = GroupDialog.ConfirmLeave(onlyMember = state.onlyMember))
    }

    fun onDialogDismiss() {
        _uiState.update { state -> if (state is GroupUiState.Content) state.copy(dialog = null) else state }
    }

    fun onDialogConfirm() {
        val state = idleContent() ?: return
        val dialog = state.dialog ?: return
        when (dialog) {
            is GroupDialog.ConfirmRemove -> remove(dialog.member.userId)
            is GroupDialog.ConfirmLeave -> leave()
            GroupDialog.ConfirmSelfDemotion -> myId?.let { changeRole(it, GroupRole.MEMBER) }
        }
    }

    /** The snackbar for [shown] has been shown; a newer message is kept. */
    fun onMessageShown(shown: GroupMessage) {
        _uiState.update { state ->
            if (state is GroupUiState.Content && state.message == shown) state.copy(message = null) else state
        }
    }

    private fun changeRole(userId: Long, role: GroupRole) =
        runAction(
            call = { groups.changeRole(groupId, userId, role) },
            // A role change can change the caller's own role (self-demotion): reload the group too.
            onSuccess = { refresh(includeGroup = true) },
        )

    private fun remove(userId: Long) =
        runAction(
            call = { groups.removeMember(groupId, userId) },
            onSuccess = { refresh(includeGroup = false) },
        )

    private fun leave() {
        val id = myId ?: return
        runAction(
            call = { groups.removeMember(groupId, id) },
            onSuccess = { _uiState.value = GroupUiState.Left },
        )
    }

    private fun runAction(call: suspend () -> ApiResult<*>, onSuccess: suspend () -> Unit) {
        val state = idleContent() ?: return
        _uiState.value = state.copy(busy = true, dialog = null, message = null)
        viewModelScope.launch {
            when (val result = call()) {
                is ApiResult.Success -> onSuccess()
                is ApiResult.Failure -> actionFailure(result.error)
            }
        }
    }

    private suspend fun actionFailure(error: ApiError) {
        when (error) {
            ApiError.NOT_FOUND -> _uiState.value = GroupUiState.Gone
            // The caller was demoted meanwhile: say so and show the screen as it is now.
            ApiError.FORBIDDEN -> refresh(includeGroup = true, message = GroupMessage.NOT_ADMIN)
            // The session has ended; navigation replaces this screen with sign-in.
            ApiError.UNAUTHORIZED -> updateContent { copy(busy = false) }
            ApiError.UNAVAILABLE -> updateContent { copy(busy = false, message = GroupMessage.UNAVAILABLE) }
            ApiError.NO_CONNECTION -> updateContent { copy(busy = false, message = GroupMessage.NO_CONNECTION) }
            is ApiError.Conflict -> {
                val message =
                    if (error.code == ConflictCodes.LAST_ADMIN) GroupMessage.LAST_ADMIN else GroupMessage.OTHER
                updateContent { copy(busy = false, message = message) }
            }
            ApiError.BAD_REQUEST, ApiError.OTHER -> updateContent { copy(busy = false, message = GroupMessage.OTHER) }
        }
    }

    /** Reloads the members (and the group) after an action, keeping the screen; no `Loading` flash. */
    private suspend fun refresh(includeGroup: Boolean, message: GroupMessage? = null) {
        val current = _uiState.value as? GroupUiState.Content ?: return
        val myId = myId ?: return
        val (group, members) =
            coroutineScope {
                val group = if (includeGroup) async { groups.group(groupId) } else null
                val members = async { groups.members(groupId) }
                (group?.await() ?: ApiResult.Success(current.group)) to members.await()
            }
        _uiState.value =
            when {
                group is ApiResult.Failure -> loadFailure(group.error)
                members is ApiResult.Failure -> loadFailure(members.error)
                else ->
                    content(
                        (group as ApiResult.Success).value,
                        (members as ApiResult.Success).value,
                        myId,
                        message,
                    )
            }
    }

    private fun idleContent(): GroupUiState.Content? = (_uiState.value as? GroupUiState.Content)?.takeIf { !it.busy }

    private fun updateContent(change: GroupUiState.Content.() -> GroupUiState.Content) {
        _uiState.update { state -> if (state is GroupUiState.Content) state.change() else state }
    }

    private fun loadFailure(error: ApiError): GroupUiState =
        when (error) {
            // The session has ended; navigation replaces this screen with sign-in.
            ApiError.UNAUTHORIZED -> GroupUiState.Loading
            ApiError.NOT_FOUND -> GroupUiState.Gone
            ApiError.UNAVAILABLE -> GroupUiState.Error(LoadError.UNAVAILABLE)
            ApiError.NO_CONNECTION -> GroupUiState.Error(LoadError.NO_CONNECTION)
            ApiError.BAD_REQUEST, ApiError.FORBIDDEN, is ApiError.Conflict, ApiError.OTHER ->
                GroupUiState.Error(LoadError.OTHER)
        }

    private fun content(group: Group, members: List<Member>, myId: Long, message: GroupMessage? = null) =
        GroupUiState.Content(
            group = group,
            rows = members.map { member -> row(member, isMe = member.userId == myId, callerRole = group.role) },
            message = message,
        )

    /**
     * BR-02 menus, ADMIN only: another member gets the role it does not have and "Remove"; the own row gets
     * "Make member" (self-demotion, ADR-007).
     */
    private fun row(member: Member, isMe: Boolean, callerRole: GroupRole): MemberRow {
        val actions =
            when {
                callerRole != GroupRole.ADMIN -> emptyList()
                isMe -> if (member.role == GroupRole.ADMIN) listOf(MemberAction.MAKE_MEMBER) else emptyList()
                member.role == GroupRole.ADMIN -> listOf(MemberAction.MAKE_MEMBER, MemberAction.REMOVE)
                else -> listOf(MemberAction.MAKE_ADMIN, MemberAction.REMOVE)
            }
        return MemberRow(member, isMe, actions)
    }
}
