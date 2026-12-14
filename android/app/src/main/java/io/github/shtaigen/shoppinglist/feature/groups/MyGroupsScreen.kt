package io.github.shtaigen.shoppinglist.feature.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.shtaigen.shoppinglist.R
import io.github.shtaigen.shoppinglist.data.groups.Group
import io.github.shtaigen.shoppinglist.data.groups.GroupRole

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyGroupsScreen(viewModel: MyGroupsViewModel, onOpenSettings: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val createState by viewModel.createState.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.my_groups_title)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                },
            )
        },
        floatingActionButton = {
            if (uiState != MyGroupsUiState.Loading) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.create_group)) },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    onClick = viewModel::onCreateClick,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when (val state = uiState) {
                MyGroupsUiState.Loading -> {
                    val loading = stringResource(R.string.loading)
                    CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = loading })
                }
                MyGroupsUiState.Empty ->
                    Text(
                        text = stringResource(R.string.my_groups_empty),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                is MyGroupsUiState.Content -> GroupList(state.groups)
                is MyGroupsUiState.Error -> ErrorWithRetry(state.kind, onRetry = viewModel::onRetry)
            }
        }
    }
    (createState as? CreateGroupUiState.Editing)?.let { state ->
        CreateGroupDialog(
            state = state,
            onNameChange = viewModel::onNameChange,
            onConfirm = viewModel::onCreateConfirm,
            onDismiss = viewModel::onCreateDismiss,
        )
    }
}

@Composable
private fun GroupList(groups: List<Group>) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(groups, key = { it.id }) { group ->
            // Tapping a group does nothing yet: the list screen is step 2d.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = stringResource(group.role.textRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ErrorWithRetry(kind: LoadError, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(kind.textRes()),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

private fun GroupRole.textRes(): Int =
    when (this) {
        GroupRole.ADMIN -> R.string.role_admin
        GroupRole.MEMBER -> R.string.role_member
    }

private fun LoadError.textRes(): Int =
    when (this) {
        LoadError.UNAVAILABLE -> R.string.error_server_unavailable
        LoadError.NO_CONNECTION -> R.string.error_no_connection
        LoadError.OTHER -> R.string.error_general
    }
