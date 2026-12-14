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
import androidx.navigation3.ui.NavDisplay
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import io.github.shtaigen.shoppinglist.feature.groups.MyGroupsScreen
import io.github.shtaigen.shoppinglist.feature.settings.SettingsScreen
import io.github.shtaigen.shoppinglist.feature.signin.SignInScreen

/**
 * Navigation 3 (ADR-012): each entry gets its own ViewModelStore, so `hiltViewModel()` is scoped to it.
 * The root follows the Firebase session; screens never navigate on sign-in or sign-out themselves.
 */
@Composable
fun AppNavigation(sessionViewModel: SessionViewModel = hiltViewModel()) {
    val session by sessionViewModel.session.collectAsStateWithLifecycle()
    val signedIn = session == SessionState.SignedIn
    // The initial key is used once; a restored back stack is corrected by followSession below.
    val backStack = rememberNavBackStack(if (signedIn) MyGroupsKey else SignInKey)
    LaunchedEffect(signedIn) { backStack.followSession(signedIn) }
    NavDisplay(
        backStack = backStack,
        onBack = { backStack.popUnlessRoot() },
        entryDecorators =
            listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
        entryProvider =
            entryProvider {
                entry<SignInKey> {
                    SignInScreen(viewModel = hiltViewModel())
                }
                entry<MyGroupsKey> {
                    MyGroupsScreen(
                        viewModel = hiltViewModel(),
                        onOpenSettings = { backStack.add(SettingsKey) },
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
