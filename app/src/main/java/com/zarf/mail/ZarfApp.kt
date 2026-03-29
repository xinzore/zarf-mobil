package com.zarf.mail

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.zarf.mail.ui.i18n.LocaleManager
import com.zarf.mail.worker.EmailSyncWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class ZarfApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        LocaleManager.applySavedLocale(this)
        EmailSyncWorker.createNotificationChannel(this)
        EmailSyncWorker.enqueuePeriodicSync(this)
    }
}
