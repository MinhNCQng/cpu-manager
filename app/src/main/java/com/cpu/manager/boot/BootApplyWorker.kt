package com.cpu.manager.boot

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cpu.manager.CpuManagerApp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class BootApplyWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CpuManagerApp ?: return Result.failure()
        val container = app.container
        val settingsRepo = container.settingsRepository

        val settings = settingsRepo.settings.first()
        if (!settings.applyOnBoot) return Result.success()

        val activeId = container.profileRepository.getActiveProfileId() ?: return Result.success()
        val profile = container.profileRepository.getProfile(activeId) ?: return Result.success()

        settingsRepo.markBootApplyInProgress(true)
        return try {
            val currentState = container.hardwareRepository.readSystemState(activeId)
            if (!currentState.isRootGranted || currentState.clusters.isEmpty()) {
                Result.failure()
            } else {
                container.applyProfileUseCase(profile, currentState.clusters)
                Result.success()
            }
        } finally {
            withContext(NonCancellable) {
                settingsRepo.markBootApplyInProgress(false)
            }
        }
    }

    companion object {
        const val WORK_NAME = "cpu_manager_boot_apply"
    }
}
