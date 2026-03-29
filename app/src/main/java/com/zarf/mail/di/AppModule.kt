package com.zarf.mail.di

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    // Repositories, providers and auth managers are constructor-injected.
    // No additional providers needed at this time
}
