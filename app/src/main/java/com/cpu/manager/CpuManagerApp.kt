package com.cpu.manager

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.cpu.manager.data.hardware.AndroidChargingRepository
import com.cpu.manager.data.hardware.AndroidHardwareRepository
import com.cpu.manager.data.hardware.SafeCpuApplier
import com.cpu.manager.data.hardware.SysfsBatchReader
import com.cpu.manager.data.persistence.DataStoreSettingsRepository
import com.cpu.manager.data.persistence.JsonAppRuleRepository
import com.cpu.manager.data.persistence.JsonProfileRepository
import com.cpu.manager.data.shell.LibsuShellExecutor
import com.cpu.manager.domain.model.ChargingMonitorState
import com.cpu.manager.domain.model.ForegroundAppState
import com.cpu.manager.domain.repository.AppRuleRepository
import com.cpu.manager.domain.repository.ChargingRepository
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository
import com.cpu.manager.domain.repository.SettingsRepository
import com.cpu.manager.domain.usecase.ApplyProfileUseCase
import com.cpu.manager.domain.usecase.ResolveEffectiveProfileUseCase
import com.cpu.manager.domain.usecase.ValidateProfileUseCase
import com.cpu.manager.service.ChargingMonitorService
import com.cpu.manager.service.PerAppMonitorService
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.flow.MutableStateFlow

class AppContainer(application: Application) {
    private val appContext: Context = application
    internal val shellExecutor = LibsuShellExecutor()

    private val batteryTempFallback: () -> Float? = {
        runCatching {
            val intent = application.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenthsC = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?: Int.MIN_VALUE
            if (tenthsC != Int.MIN_VALUE && tenthsC > -200) tenthsC / 10f else null
        }.getOrNull()
    }

    val hardwareRepository: HardwareRepository = AndroidHardwareRepository(
        shell = shellExecutor,
        reader = SysfsBatchReader(
            shell = shellExecutor,
            batteryTempFallbackProvider = batteryTempFallback,
        ),
        applier = SafeCpuApplier(shellExecutor),
    )
    val chargingRepository: ChargingRepository = AndroidChargingRepository(
        shell = shellExecutor,
        context = application,
    )
    val profileRepository: ProfileRepository = JsonProfileRepository(application.filesDir)
    val appRuleRepository: AppRuleRepository = JsonAppRuleRepository(application.filesDir)
    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(application)
    val validateProfileUseCase = ValidateProfileUseCase()
    val resolveEffectiveProfileUseCase = ResolveEffectiveProfileUseCase()
    val applyProfileUseCase = ApplyProfileUseCase(
        hardwareRepository = hardwareRepository,
        profileRepository = profileRepository,
        validateProfileUseCase = validateProfileUseCase,
    )
    val foregroundState = MutableStateFlow(ForegroundAppState())
    val chargingState = MutableStateFlow(ChargingMonitorState())

    fun startPerAppMonitor() {
        runCatching {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, PerAppMonitorService::class.java),
            )
        }.onFailure { Log.w(TAG, "Failed to start per-app monitor", it) }
    }

    fun stopPerAppMonitor() {
        runCatching {
            appContext.startService(
                Intent(appContext, PerAppMonitorService::class.java)
                    .setAction(PerAppMonitorService.ACTION_STOP),
            )
        }.onFailure { Log.w(TAG, "Failed to stop per-app monitor", it) }
    }

    fun startChargingMonitor() {
        runCatching {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, ChargingMonitorService::class.java),
            )
        }.onFailure { Log.w(TAG, "Failed to start charging monitor", it) }
    }

    fun stopChargingMonitor() {
        runCatching {
            appContext.startService(
                Intent(appContext, ChargingMonitorService::class.java)
                    .setAction(ChargingMonitorService.ACTION_STOP),
            )
        }.onFailure { Log.w(TAG, "Failed to stop charging monitor", it) }
    }

    private companion object {
        const val TAG = "AppContainer"
    }
}

class CpuManagerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    companion object {
        init {
            Shell.enableVerboseLogging = BuildConfig.DEBUG
            // Omit FLAG_MOUNT_MASTER so /sys and /proc work across Magisk, KernelSU, and APatch.
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setTimeout(10L),
            )
        }
    }
}
