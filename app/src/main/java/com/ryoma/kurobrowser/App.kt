package com.ryoma.kurobrowser

import android.app.Application
import com.ryoma.kurobrowser.data.HistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        Theme.apply(Theme.mode(this))
        super.onCreate()
        appScope.launch {
            runCatching { HistoryRepository(this@App).sweep() }
        }
    }
}
