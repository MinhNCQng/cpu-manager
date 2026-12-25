package com.cpu.manager.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.cpu.manager.AppContainer
import com.cpu.manager.CpuManagerApp
import com.cpu.manager.MainActivity
import com.cpu.manager.R
import com.cpu.manager.domain.model.ChargingMonitorState
import com.cpu.manager.domain.model.ChargingReading
import com.cpu.manager.domain.model.ChargingSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that samples battery charging power once per second while the user
 * has enabled charging monitoring. Holds a partial wake lock so sampling continues with
 * the screen off, and publishes samples to [AppContainer.chargingState] for the UI chart.
 *
 * On Android 16+ the ongoing notification is posted as a promoted Live Update with a
 * status-bar chip showing current power, so the value stays visible outside the app.
 */
class ChargingMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var appContainer: AppContainer
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationKey: String? = null
    private var lastNotificationUpdateMs = 0L

    override fun onCreate() {
        super.onCreate()
        appContainer = (application as CpuManagerApp).container
        createNotificationChannel()
        val initial = buildNotification(null)
        lastNotificationKey = ChargingNotificationFormatter.format(null).let(::notificationKey)
        lastNotificationUpdateMs = SystemClock.elapsedRealtime()
        startForegroundCompat(initial)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoring()
            return START_NOT_STICKY
        }
        if (monitorJob?.isActive != true) {
            appContainer.chargingState.value = ChargingMonitorState(isMonitoring = true)
            acquireWakeLock()
            monitorJob = scope.launch { monitorLoop() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        monitorJob = null
        releaseWakeLock()
        scope.cancel()
        appContainer.chargingState.update { it.copy(isMonitoring = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun monitorLoop() {
        while (currentCoroutineContext().isActive) {
            try {
                // OEM power managers (e.g. ColorOS proxy wake locks) can force-release our
                // lock while the screen is off; re-acquire when needed.
                if (wakeLock?.isHeld != true) acquireWakeLock()
                sampleOnce()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "charging sample failed", t)
            }
            delay(SAMPLE_INTERVAL_MS)
        }
    }

    private suspend fun sampleOnce() {
        val reading = appContainer.chargingRepository.readChargingReading()
        val timestamp = System.currentTimeMillis()
        appContainer.chargingState.update { charging ->
            when {
                reading == null -> charging.copy(
                    error = "Unable to read battery power on this device",
                )
                reading.powerWatts == null -> charging.copy(
                    latestReading = reading,
                    error = "Charging power is not exposed by this device",
                )
                else -> charging.copy(
                    latestReading = reading,
                    samples = (
                        charging.samples + ChargingSample(
                            timestampMs = timestamp,
                            powerWatts = reading.powerWatts,
                            voltageVolts = reading.voltageVolts,
                            currentAmps = reading.currentAmps,
                            batteryPercent = reading.batteryPercent,
                            status = reading.status,
                        )
                        ).takeLast(MAX_SAMPLES),
                    error = null,
                )
            }
        }
        updateNotification(reading)
    }

    private fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
        releaseWakeLock()
        appContainer.chargingState.update { it.copy(isMonitoring = false) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        runCatching {
            val powerManager = getSystemService(PowerManager::class.java)
            val lock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "cpu-manager:charging-monitor",
            )
            lock.setReferenceCounted(false)
            lock.acquire()
            wakeLock = lock
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Charging power monitor",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Shows charging power while real-time monitoring is active."
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(reading: ChargingReading?): Notification {
        val content = ChargingNotificationFormatter.format(reading)
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ChargingMonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_charging)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setContentIntent(contentIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat_charging),
                    "Stop",
                    stopIntent,
                ).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)

        // Accent color follows the current power band (charging: cyan/sky/violet,
        // discharging: green/amber/red) so state is readable at a glance.
        content.accentColor?.let { builder.setColor(it) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            content.shortCriticalText?.let { builder.setShortCriticalText(it) }
            val style = Notification.ProgressStyle()
                // Keep every band at full color so the charging (cyan/sky/violet) vs
                // discharging (green/amber/red) palette is readable across the whole bar;
                // the bolt tracker marks the current level.
                .setStyledByProgress(false)
            if (content.progress != null) {
                style
                    .setProgressSegments(
                        content.bands.map { band ->
                            Notification.ProgressStyle.Segment(band.length).setColor(band.color)
                        }
                    )
                    .setProgress(content.progress)
                    .setProgressTrackerIcon(
                        Icon.createWithResource(this, R.drawable.ic_stat_charging)
                    )
            } else {
                style.setProgressIndeterminate(true)
            }
            builder.setStyle(style)
            // Requested via the AndroidX/36.1 extra so we don't need a newer SDK compile target.
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        } else if (content.progress != null && content.progressMax != null) {
            builder.setProgress(content.progressMax, content.progress, false)
        }
        return builder.build()
    }

    private fun updateNotification(reading: ChargingReading?) {
        val key = ChargingNotificationFormatter.format(reading).let(::notificationKey)
        if (key == lastNotificationKey) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotificationUpdateMs < NOTIFICATION_UPDATE_INTERVAL_MS) return
        lastNotificationKey = key
        lastNotificationUpdateMs = now
        getSystemService(NotificationManager::class.java)?.notify(
            NOTIFICATION_ID,
            buildNotification(reading),
        )
    }

    private fun notificationKey(content: ChargingNotificationContent): String =
        "${content.title}|${content.text}|${content.shortCriticalText}|${content.progress}"

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_STOP = "com.cpu.manager.action.STOP_CHARGING_MONITOR"
        private const val CHANNEL_ID = "charging_monitor_live"
        private const val NOTIFICATION_ID = 1002
        private const val TAG = "ChargingMonitor"
        private const val SAMPLE_INTERVAL_MS = 1_000L
        private const val MAX_SAMPLES = 3_600 // 1 hour at 1 sample/second
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 500L
        // Copied from NotificationCompat / API 36.1 Notification; keeps minSdk at 26.
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    }
}
