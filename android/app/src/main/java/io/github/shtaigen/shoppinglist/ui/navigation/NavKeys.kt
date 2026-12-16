package io.github.shtaigen.shoppinglist.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// Keys are @Serializable so the back stack survives the Activity recreation after a language change.

@Serializable
data object SignInKey : NavKey

@Serializable
data object MyGroupsKey : NavKey

@Serializable
data object SettingsKey : NavKey

/** The group screen (ADR-012 step 2c-1); one entry per group id. */
@Serializable
data class GroupKey(val groupId: Long) : NavKey
