package com.cpu.manager

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.cpu.manager.data.hardware.AndroidHardwareRepository
import com.cpu.manager.data.hardware.SafeCpuApplier
import com.cpu.manager.data.hardware.SysfsBatchReader
import com.cpu.manager.data.persistence.DataStoreSettingsRepository
import com.cpu.manager.data.persistence.JsonProfileRepository
import com.cpu.manager.data.shell.LibsuShellExecutor
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository
import com.cpu.manager.domain.repository.SettingsRepository
import com.cpu.manager.domain.usecase.ApplyProfileUseCase
import com.cpu.manager.domain.usecase.ValidateProfileUseCase
import com.topjohnwu.superuser.Shell

class AppContainer(application: Application) {
    private val shellExecutor = LibsuShellExecutor()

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
        applier = SafeCpuApplier(shellExecutor, settleDelayMs = 0L),
    )
    val profileRepository: ProfileRepository = JsonProfileRepository(application.filesDir)
    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(application)
    val validateProfileUseCase = ValidateProfileUseCase()
    val applyProfileUseCase = ApplyProfileUseCase(
        hardwareRepository = hardwareRepository,
        profileRepository = profileRepository,
        validateProfileUseCase = validateProfileUseCase,
    )
}

class CpuManagerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Pre-warm the persistent root shell asynchronously during app startup
        Shell.getShell { }
        container = AppContainer(this)
    }

    companion object {
        init {
            Shell.enableVerboseLogging = BuildConfig.DEBUG
            // Avoid FLAG_MOUNT_MASTER for broad compatibility across Magisk, KernelSU, and APatch;
            // /sys and /proc are shared across mount namespaces.
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setTimeout(10L),
            )
        }
    }
}
