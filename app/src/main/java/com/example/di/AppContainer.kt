package com.example.di

import android.content.Context
import com.example.data.AppDatabase
import com.example.network.sync.LanDiscoveryManager
import com.example.repository.PairedDeviceRepository
import com.example.repository.SettingsRepository
import com.example.repository.VaultRepository
import com.example.security.CryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

class AppContainer(private val context: Context) {
    val cryptoManager: CryptoManager by lazy {
        CryptoManager(settingsRepository)
    }
    
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(context)
    }
    
    val appDatabase: AppDatabase by lazy {
        AppDatabase.getDatabase(context)
    }
    
    val vaultRepository: VaultRepository by lazy {
        VaultRepository(appDatabase.vaultDao(), cryptoManager, appDatabase)
    }
    
    val autofillDiagnosticsRepository: com.example.repository.AutofillDiagnosticsRepository by lazy {
        com.example.repository.AutofillDiagnosticsRepository()
    }

    /** Passwords autofill generated (and the ones they replaced), encrypted, on this device only. */
    val autofillHistoryRepository: com.example.repository.AutofillHistoryRepository by lazy {
        com.example.repository.AutofillHistoryRepository(settingsRepository, cryptoManager)
    }

    val vaultSessionManager: com.example.security.VaultSessionManager by lazy {
        com.example.security.VaultSessionManager.getInstance(settingsRepository, cryptoManager, vaultRepository)
    }

    /** Process-wide scope for work that outlives screens (update check, download, install). */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Copies secrets and clears them after the user's delay, even if the process dies first. */
    val clipboardClearScheduler: com.example.security.ClipboardClearScheduler by lazy {
        com.example.security.ClipboardClearScheduler(
            context = context,
            scope = applicationScope,
            clearDelayMs = { settingsRepository.clipboardClearTimer.first() },
            clock = settingsRepository.deviceClock
        )
    }

    val updateEngine: com.example.update.UpdateEngine by lazy {
        com.example.update.UpdateEngine(context)
    }

    val updateController: com.example.update.UpdateController by lazy {
        com.example.update.UpdateController(
            updates = updateEngine,
            installer = com.example.update.UpdateInstaller(context, updateEngine),
            checkOnOpen = { settingsRepository.checkUpdatesOnOpen.first() },
            scope = applicationScope
        )
    }

    val pairedDeviceRepository: PairedDeviceRepository by lazy {
        PairedDeviceRepository(context)
    }

    val lanDiscoveryManager: LanDiscoveryManager by lazy {
        val deviceId = LanDiscoveryManager.getOrCreateDeviceId(context)
        val deviceName = android.os.Build.MODEL.takeIf { !it.isNullOrBlank() } ?: "Android Device"
        LanDiscoveryManager(
            context = context,
            deviceId = deviceId,
            deviceName = deviceName,
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            pairedDeviceRepository = pairedDeviceRepository,
            pairKeyProtector = com.example.network.sync.AndroidPairKeyProtector(cryptoManager)
        )
    }

    val lanSocketTransport: com.example.network.sync.LanSocketTransport by lazy {
        val deviceId = LanDiscoveryManager.getOrCreateDeviceId(context)
        val deviceName = android.os.Build.MODEL.takeIf { !it.isNullOrBlank() } ?: "Android Device"
        com.example.network.sync.LanSocketTransport(
            context = context,
            localDeviceId = deviceId,
            localDeviceName = deviceName,
            pairedDeviceRepository = pairedDeviceRepository,
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            pairKeyProtector = com.example.network.sync.AndroidPairKeyProtector(cryptoManager)
        )
    }
}


