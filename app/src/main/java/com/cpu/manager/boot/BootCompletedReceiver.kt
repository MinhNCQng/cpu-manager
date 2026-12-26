package com.cpu.manager.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.cpu.manager.CpuManagerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        val app = context.applicationContext as? CpuManagerApp ?: run {
            pendingResult.finish()
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(BOOT_HANDLING_TIMEOUT_MS) {
                    val settingsRepo = app.container.settingsRepository
                    val settings = settingsRepo.settings.first()
                    if (settings.perAppProfilesEnabled) {
                        app.container.startPerAppMonitor()
                    }
                    if (!settings.applyOnBoot) return@withTimeout

                    // Abort boot apply when a previous run never completed to avoid a boot loop.
                    if (settingsRepo.isBootApplyInProgress()) {
                        settingsRepo.markBootCrashDetected(true)
                        return@withTimeout
                    }

                    val request = OneTimeWorkRequestBuilder<BootApplyWorker>()
                        .setInitialDelay(settings.bootDelaySeconds.toLong(), TimeUnit.SECONDS)
                        .build()

                    WorkManager.getInstance(context).enqueueUniqueWork(
                        BootApplyWorker.WORK_NAME,
                        ExistingWorkPolicy.REPLACE,
                        request,
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Boot completed handling failed", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootCompletedReceiver"
        const val BOOT_HANDLING_TIMEOUT_MS = 8_000L
    }
}
