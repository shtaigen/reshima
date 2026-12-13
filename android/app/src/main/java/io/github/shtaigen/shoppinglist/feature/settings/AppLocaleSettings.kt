package io.github.shtaigen.shoppinglist.feature.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import javax.inject.Inject

/** The app's own locales, as comma-separated language tags; an empty string means "System default". */
interface AppLocaleSettings {
    fun currentTags(): String

    fun apply(tags: String)
}

/**
 * The per-app language API (ADR-013): on Android 13+ AppCompat hands the choice to the system
 * LocaleManager; below that it stores it itself (AppLocalesMetadataHolderService in the manifest).
 */
class AppCompatLocaleSettings @Inject constructor() : AppLocaleSettings {
    override fun currentTags(): String = AppCompatDelegate.getApplicationLocales().toLanguageTags()

    override fun apply(tags: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
    }
}
