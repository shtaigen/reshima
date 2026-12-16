package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.result.ResultEffect
import androidx.navigation3.runtime.result.rememberResultEventBus
import androidx.navigation3.runtime.result.rememberResultEventBusNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import io.github.shtaigen.shoppinglist.feature.groups.GroupScreen
import io.github.shtaigen.shoppinglist.feature.groups.GroupViewModel
import io.github.shtaigen.shoppinglist.feature.groups.MyGroupsScreen
import io.github.shtaigen.shoppinglist.feature.groups.MyGroupsViewModel
import io.github.shtaigen.shoppinglist.feature.settings.SettingsScreen
import io.github.shtaigen.shoppinglist.feature.signin.SignInScreen

/**
 * Navigation 3 (ADR-012): each entry gets its own ViewModelStore, so `hiltViewModel()` is scoped to it.
 * The root follows the Firebase session; screens never navigate on sign-in or sign-out themselves.
 * Results to an entry below (for example [GroupsChanged]) go through the Navigation 3 `ResultEventBus`.
 */
@Composable
fun AppNavigation(sessionViewModel: SessionViewModel = hiltViewModel()) {
    val session by sessionViewModel.session.collectAsStateWithLifecycle()
    val signedIn = session == SessionState.SignedIn
    // The initial key is used once; a restored back stack is corrected by followSession below.
    val backStack = rememberNavBackStack(if (signedIn) MyGroupsKey else SignInKey)
    LaunchedEffect(signedIn) { backStack.followSession(signedIn) }
    val results = rememberResultEventBus()
    NavDisplay(
        backStack = backStack,
        onBack = { backStack.popUnlessRoot() },
        entryDecorators =
            listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
                rememberResultEventBusNavEntryDecorator(results),
            ),
        entryProvider =
            entryProvider {
                entry<SignInKey> {
                    SignInScreen(viewModel = hiltViewModel())
                }
                entry<MyGroupsKey> {
                    val viewModel: MyGroupsViewModel = hiltViewModel()
                    // The group screen was closed after leaving or a 404: load the list again.
                    ResultEffect<GroupsChanged>(results) { viewModel.onGroupsChanged() }
                    MyGroupsScreen(
                        viewModel = viewModel,
                        onOpenSettings = { backStack.add(SettingsKey) },
                        onOpenGroup = { groupId -> backStack.push(GroupKey(groupId)) },
                    )
                }
                entry<GroupKey> { key ->
                    GroupScreen(
                        viewModel =
                            hiltViewModel<GroupViewModel, GroupViewModel.Factory>(
                                creationCallback = { factory -> factory.create(key.groupId) },
                            ),
                        onBack = { backStack.popUnlessRoot() },
                        onClosed = {
                            // Once only, also if the dialog's OK and its dismissal both arrive.
                            if (backStack.lastOrNull() == key) {
                                results.sendResult(GroupsChanged)
                                backStack.popUnlessRoot()
                            }
                        },
                    )
                }
                entry<SettingsKey> {
                    SettingsScreen(
                        viewModel = hiltViewModel(),
                        onBack = { backStack.popUnlessRoot() },
                    )
                }
            },
    )
}
