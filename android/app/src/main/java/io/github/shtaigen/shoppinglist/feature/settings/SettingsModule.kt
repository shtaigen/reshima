package io.github.shtaigen.shoppinglist.feature.settings

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsModule {
    @Binds
    abstract fun bindAppLocaleSettings(impl: AppCompatLocaleSettings): AppLocaleSettings
}
