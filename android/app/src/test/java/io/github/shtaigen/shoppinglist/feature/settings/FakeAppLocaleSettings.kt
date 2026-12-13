package io.github.shtaigen.shoppinglist.feature.settings

class FakeAppLocaleSettings(var stored: String = "") : AppLocaleSettings {
    val applied = mutableListOf<String>()

    override fun currentTags(): String = stored

    override fun apply(tags: String) {
        applied += tags
        stored = tags
    }
}
