package com.cpu.manager.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.cpu.manager.CpuManagerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
                val settingsRepo = app.container.settingsRepository
                val settings = settingsRepo.settings.first()
                if (settings.perAppProfilesEnabled) {
                    app.container.startPerAppMonitor()
                }
                if (!settings.applyOnBoot) return@launch

                // Boot-loop safety guard: if a previous boot-apply never finished cleanly,
                // abort and disable apply-on-boot so the user isn't stuck in a crash loop.
                if (settingsRepo.isBootApplyInProgress()) {
                    settingsRepo.markBootCrashDetected(true)
                    return@launch
                }

                val request = OneTimeWorkRequestBuilder<BootApplyWorker>()
                    .setInitialDelay(settings.bootDelaySeconds.toLong(), TimeUnit.SECONDS)
                    .build()

                WorkManager.getInstance(context).enqueueUniqueWork(
                    BootApplyWorker.WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
