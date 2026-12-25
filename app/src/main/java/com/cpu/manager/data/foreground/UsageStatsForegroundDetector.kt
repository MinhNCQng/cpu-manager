package com.cpu.manager.data.foreground

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object UsageAccess {
    fun isGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}

/**
 * Cheap, permission-based foreground detection using UsageStats events with an incremental
 * time cursor so each poll only scans new events.
 */
class UsageStatsForegroundDetector(
    private val context: Context,
) : ForegroundAppDetector {

    private var lastQueryEndMs = 0L
    private var lastPackage: String? = null

    override suspend fun detectForegroundPackage(): String? = withContext(Dispatchers.IO) {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext lastPackage
        val now = System.currentTimeMillis()
        val begin = if (lastQueryEndMs in 1..now) {
            (lastQueryEndMs - 500L).coerceAtMost(now)
        } else {
            now - 60_000L
        }
        val events = usm.queryEvents(begin, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            // UsageEvents.Event.ACTIVITY_RESUMED == MOVE_TO_FOREGROUND == 1 on all API levels.
            if (event.eventType == EVENT_ACTIVITY_RESUMED && !event.packageName.isNullOrBlank()) {
                lastPackage = event.packageName
            }
        }
        lastQueryEndMs = now
        lastPackage
    }

    private companion object {
        const val EVENT_ACTIVITY_RESUMED = 1
    }
}
