package io.github.shtaigen.shoppinglist.feature.groups

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.shtaigen.shoppinglist.R

/**
 * The group screen (FR-08..FR-10, ADR-012 step 2c-1). [onBack] pops without a result; [onClosed] is
 * called after leaving or a 404, and makes "My groups" load its list again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(viewModel: GroupViewModel, onBack: () -> Unit, onClosed: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val content = uiState as? GroupUiState.Content

    val message = content?.message
    val messageText = message?.let { stringResource(it.textRes()) }
    LaunchedEffect(message) {
        if (message != null && messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            viewModel.onMessageShown(message)
        }
    }
    LaunchedEffect(uiState) {
        if (uiState == GroupUiState.Left) onClosed()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = content?.group?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        // AutoMirrored: points the other way in RTL (ADR-013).
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when (val state = uiState) {
                GroupUiState.Loading, GroupUiState.Left -> {
                    val loading = stringResource(R.string.loading)
                    CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = loading })
                }
                is GroupUiState.Error -> ErrorWithRetry(state.kind, onRetry = viewModel::onRetry)
                GroupUiState.Gone -> GoneDialog(onClosed)
                is GroupUiState.Content ->
                    Members(
                        state = state,
                        onAction = viewModel::onAction,
                        onLeave = viewModel::onLeaveClick,
                    )
            }
        }
    }

    content?.dialog?.let { dialog ->
        ConfirmDialog(
            dialog = dialog,
            onConfirm = viewModel::onDialogConfirm,
            onDismiss = viewModel::onDialogDismiss,
        )
    }
}

@Composable
private fun Members(
    state: GroupUiState.Content,
    onAction: (Long, MemberAction) -> Unit,
    onLeave: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                text = stringResource(R.string.group_your_role, stringResource(state.group.role.textRes())),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            Text(
                text = stringResource(R.string.group_members),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        items(state.rows, key = { it.member.userId }) { row ->
            MemberRowItem(row = row, enabled = !state.busy, onAction = onAction)
            HorizontalDivider()
        }
        item {
            TextButton(
                onClick = onLeave,
                enabled = !state.busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.action_leave_group))
            }
        }
    }
}

@Composable
private fun MemberRowItem(row: MemberRow, enabled: Boolean, onAction: (Long, MemberAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The name and "(you)" are separate texts, so their directions never mix (ADR-013).
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.member.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 16.dp),
            )
            if (row.isMe) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.member_you),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = stringResource(row.member.role.textRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (row.actions.isNotEmpty()) {
            MemberMenu(row = row, enabled = enabled, onAction = onAction)
        } else {
            // The end gap of a row without a menu (the MEMBER view).
            Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
private fun MemberMenu(row: MemberRow, enabled: Boolean, onAction: (Long, MemberAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            // MoreVert has no direction, so it is not mirrored.
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.member_actions, isolated(row.member.displayName)),
            )
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            row.actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(action.textRes())) },
                    onClick = {
                        expanded = false
                        onAction(row.member.userId, action)
                    },
                )
            }
        }
    }
}

@Composable
private fun ConfirmDialog(dialog: GroupDialog, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val title: String
    val text: String
    val confirm: String
    when (dialog) {
        is GroupDialog.ConfirmRemove -> {
            title = stringResource(R.string.remove_member_title)
            text = stringResource(R.string.remove_member_text, isolated(dialog.member.displayName))
            confirm = stringResource(R.string.action_remove)
        }
        is GroupDialog.ConfirmLeave -> {
            title = stringResource(R.string.leave_group_title)
            // BR-03: the only member's leave deletes the group with its lists and invites.
            text =
                stringResource(
                    if (dialog.onlyMember) R.string.leave_group_only_member_text else R.string.leave_group_text,
                )
            confirm = stringResource(R.string.action_leave)
        }
        GroupDialog.ConfirmSelfDemotion -> {
            title = stringResource(R.string.demote_self_title)
            text = stringResource(R.string.demote_self_text)
            confirm = stringResource(R.string.action_make_member)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** BR-01: the group is gone for the caller; the text, then back to "My groups" (ADR-012 step 2c-1). */
@Composable
private fun GoneDialog(onClosed: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClosed,
        text = { Text(stringResource(R.string.error_group_gone)) },
        confirmButton = { TextButton(onClick = onClosed) { Text(stringResource(R.string.action_ok)) } },
    )
}

@StringRes
private fun MemberAction.textRes(): Int =
    when (this) {
        MemberAction.MAKE_ADMIN -> R.string.action_make_admin
        MemberAction.MAKE_MEMBER -> R.string.action_make_member
        MemberAction.REMOVE -> R.string.action_remove_member
    }

@StringRes
private fun GroupMessage.textRes(): Int =
    when (this) {
        GroupMessage.LAST_ADMIN -> R.string.error_last_admin
        GroupMessage.NOT_ADMIN -> R.string.error_not_admin
        GroupMessage.UNAVAILABLE -> R.string.error_server_unavailable
        GroupMessage.NO_CONNECTION -> R.string.error_no_connection
        GroupMessage.OTHER -> R.string.error_general
    }
