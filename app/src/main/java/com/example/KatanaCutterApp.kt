package com.example

import android.app.Application
import android.util.Log
import androidx.work.Configuration
import com.example.data.local.KatanaDatabase
import com.example.data.preferences.SettingsDataStore
import com.example.data.repository.KatanaRepository
import com.example.data.services.HardwareMonitor
import com.example.data.services.KatanaLogger
import com.example.data.services.TempManager
import com.example.data.services.UpdaterService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Application) {
    private val database by lazy { KatanaDatabase.getInstance(context) }
    private val settingsDataStore by lazy { SettingsDataStore(context) }
    val logger by lazy { KatanaLogger(context) }
    val tempManager by lazy { TempManager(context) }
    val hardwareMonitor by lazy { HardwareMonitor(context) }
    val updaterService by lazy { UpdaterService() }

    val repository by lazy {
        KatanaRepository(
            context = context,
            database = database,
            settingsStore = settingsDataStore,
            logger = logger,
            tempManager = tempManager
        )
    }
}

class KatanaCutterApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.repository.initializeDefaults()
        }
    }
}
