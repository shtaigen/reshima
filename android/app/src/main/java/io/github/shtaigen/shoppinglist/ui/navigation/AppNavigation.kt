package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.shtaigen.shoppinglist.feature.groups.MyGroupsScreen
import io.github.shtaigen.shoppinglist.feature.settings.SettingsScreen

/** Navigation 3 (ADR-012): each entry gets its own ViewModelStore, so `hiltViewModel()` is scoped to it. */
@Composable
fun AppNavigation() {
    val backStack = rememberNavBackStack(MyGroupsKey)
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
