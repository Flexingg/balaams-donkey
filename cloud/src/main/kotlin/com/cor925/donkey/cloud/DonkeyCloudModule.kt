package com.cor925.donkey.cloud

import com.cor925.donkey.core.CloudLlmClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DonkeyCloudModule {
    @Binds
    @Singleton
    abstract fun cloudClient(impl: DefaultCloudLlmClient): CloudLlmClient
}
