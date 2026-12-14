package io.github.shtaigen.shoppinglist.data.groups

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class GroupsModule {
    @Binds
    abstract fun bindGroupsRepository(impl: NetworkGroupsRepository): GroupsRepository
}
