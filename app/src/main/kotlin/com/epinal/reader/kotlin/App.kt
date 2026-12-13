package com.epinal.reader.kotlin

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.epinal.reader.kotlin.data.Library

class App : Application() {
    lateinit var library: Library
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        library = Library(this)
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                getString(R.string.telecharger_les_chapitres),
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "epinal-downloads"
        lateinit var instance: App
            private set
    }
}
