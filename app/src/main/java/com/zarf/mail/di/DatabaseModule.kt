package com.zarf.mail.di

import android.content.Context
import androidx.room.Room
import com.zarf.mail.data.local.ZarfDatabase
import com.zarf.mail.data.local.dao.AccountDao
import com.zarf.mail.data.local.dao.EmailDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ZarfDatabase {
        return Room.databaseBuilder(
            context,
            ZarfDatabase::class.java,
            "zarf_mail.db"
        )
            .addMigrations(
                ZarfDatabase.MIGRATION_1_2,
                ZarfDatabase.MIGRATION_3_4,
                ZarfDatabase.MIGRATION_4_5,
                ZarfDatabase.MIGRATION_5_6,
                ZarfDatabase.MIGRATION_6_7,
                ZarfDatabase.MIGRATION_7_8
            )
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideEmailDao(database: ZarfDatabase): EmailDao = database.emailDao()

    @Provides
    fun provideAccountDao(database: ZarfDatabase): AccountDao = database.accountDao()
}
