package com.btsoftware.bios

import android.app.Application

class BtBiosApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Do not open Room, start WorkManager, or start a foreground service from
        // Application.onCreate. The container moves all of that work off the
        // main thread and keeps a failed optional task from killing the app.
        container.start()
    }
}
