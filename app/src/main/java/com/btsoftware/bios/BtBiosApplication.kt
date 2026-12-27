package com.btsoftware.bios

import android.app.Application
import com.btsoftware.bios.service.WatchdogWorker
import kotlinx.coroutines.launch

class BtBiosApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.notifications.ensureChannels()
        WatchdogWorker.enqueue(this)
        container.scope.launch {
            runCatching { container.execution.onRecovery() }
        }
    }
}
