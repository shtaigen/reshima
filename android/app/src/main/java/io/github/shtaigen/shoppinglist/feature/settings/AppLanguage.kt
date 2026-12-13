package io.github.shtaigen.shoppinglist.feature.settings

/**
 * The in-app language choice (ADR-013, NFR-07). [tag] is the BCP 47 list passed to AppCompat;
 * an empty list means "System default". Hebrew uses the legacy code `iw`, like the `values-iw` folder.
 */
enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    HEBREW("iw"),
    RUSSIAN("ru"),
    ;

    companion object {
        /**
         * Maps the stored application locales (comma-separated language tags) back to a choice.
         * The framework may report Hebrew as `he` or `iw`; any language we do not offer counts as
         * "System default".
         */
        fun fromLanguageTags(tags: String): AppLanguage {
            val language = tags.substringBefore(',').substringBefore('-').trim().lowercase()
            return when (language) {
                "" -> SYSTEM
                "en" -> ENGLISH
                "iw", "he" -> HEBREW
                "ru" -> RUSSIAN
                else -> SYSTEM
            }
        }
    }
}
