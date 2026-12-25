package com.cpu.manager.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.core.app.NotificationCompat
import com.cpu.manager.CpuManagerApp
import com.cpu.manager.MainActivity
import com.cpu.manager.R
import com.cpu.manager.data.foreground.RootDumpsysForegroundDetector
import com.cpu.manager.data.foreground.UsageAccess
import com.cpu.manager.data.foreground.UsageStatsForegroundDetector
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.EffectiveProfile
import com.cpu.manager.domain.model.ForegroundAppState
import com.cpu.manager.domain.usecase.ForegroundPackageStabilizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that watches the foreground app and applies its per-app CPU profile.
 * Falls back to the global active profile for unassigned apps and applies the configured
 * screen-off profile while the screen is off.
 */
class PerAppMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var appContainer: com.cpu.manager.AppContainer
    private lateinit var powerManager: PowerManager
    private lateinit var usageDetector: UsageStatsForegroundDetector
    private lateinit var dumpsysDetector: RootDumpsysForegroundDetector
    private lateinit var stabilizer: ForegroundPackageStabilizer

    @Volatile
    private var latestSettings = AppSettings()

    private var monitorJob: Job? = null
    private var trackedPackage: String? = null
    private var lastAppliedRawFingerprint: String? = null
    private var lastAppliedEffectiveFingerprint: String? = null
    private var lastNotificationText: String? = null

    override fun onCreate() {
        super.onCreate()
        appContainer = (application as CpuManagerApp).container
        powerManager = getSystemService(PowerManager::class.java)
        usageDetector = UsageStatsForegroundDetector(this)
        dumpsysDetector = RootDumpsysForegroundDetector(appContainer.shellExecutor)
        stabilizer = ForegroundPackageStabilizer(ignoredPackages = buildIgnoredPackages())

        createNotificationChannel()
        val initial = buildNotification("Starting per-app monitor…")
        lastNotificationText = "Starting per-app monitor…"
        startForegroundCompat(initial)

        scope.launch {
            appContainer.settingsRepository.settings.collect { latestSettings = it }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            monitorJob?.cancel()
            monitorJob = null
            scope.launch {
                runCatching { applyGlobal(force = true) }
                appContainer.foregroundState.value =
                    ForegroundAppState(packageName = null, monitoringActive = false)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (monitorJob?.isActive != true) {
            monitorJob = scope.launch { monitorLoop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        scope.cancel()
        appContainer.foregroundState.value =
            appContainer.foregroundState.value.copy(monitoringActive = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun monitorLoop() {
        latestSettings = appContainer.settingsRepository.settings.first()
        appContainer.foregroundState.value =
            appContainer.foregroundState.value.copy(monitoringActive = true)
        while (currentCoroutineContext().isActive) {
            val settings = latestSettings
            val pollMs = settings.appMonitorIntervalMs
            try {
                if (!settings.perAppProfilesEnabled) {
                    applyGlobal(force = true)
                    updateNotification("Per-app profiles disabled")
                    appContainer.foregroundState.value = ForegroundAppState(monitoringActive = false)
                    stopSelf()
                    return
                }

                if (!powerManager.isInteractive) {
                    if (trackedPackage != null) {
                        trackedPackage = null
                        stabilizer.reset()
                        val sleepEffective = resolveScreenOffProfile()
                        if (sleepEffective != null) {
                            applyEffective(sleepEffective, force = false)
                            updateNotification("Screen off · ${sleepEffective.profile.name}")
                        }
                        appContainer.foregroundState.value =
                            ForegroundAppState(packageName = null, monitoringActive = true)
                    }
                    delay(pollMs)
                    continue
                }

                val detector = if (UsageAccess.isGranted(this)) usageDetector else dumpsysDetector
                val observed = detector.detectForegroundPackage()
                val confirmed = stabilizer.onObserved(observed, System.currentTimeMillis(), trackedPackage)
                val decisionPackage = confirmed ?: trackedPackage

                if (decisionPackage != null && (confirmed != null || observed == decisionPackage)) {
                    val profiles = appContainer.profileRepository.getProfiles()
                    val rules = appContainer.appRuleRepository.getRules()

                    val effective = appContainer.resolveEffectiveProfileUseCase.resolve(
                        foregroundPackage = decisionPackage,
                        rules = rules,
                        profiles = profiles,
                        globalActiveProfileId = appContainer.profileRepository.getActiveProfileId(),
                        perAppEnabled = latestSettings.perAppProfilesEnabled,
                    )
                    if (effective != null) {
                        if (confirmed != null) trackedPackage = confirmed
                        // Force on real app switches: sysfs may have been changed outside this
                        // service (manual apply, PowerHAL, another tool) since the cached write.
                        applyEffective(effective, force = confirmed != null)
                        appContainer.foregroundState.value =
                            appContainer.foregroundState.value.copy(packageName = decisionPackage)
                        updateNotification(notificationText(decisionPackage, effective))
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "monitor tick failed", t)
            }
            delay(pollMs)
        }
    }

    private suspend fun resolveScreenOffProfile(): EffectiveProfile? {
        val profiles = appContainer.profileRepository.getProfiles()
        val sleepId = latestSettings.screenOffProfileId
        val sleepProfile = sleepId?.let { id -> profiles.firstOrNull { it.id == id } }
        if (sleepProfile != null) return EffectiveProfile(profile = sleepProfile, appPackage = null)
        return appContainer.resolveEffectiveProfileUseCase.resolve(
            foregroundPackage = null,
            rules = emptyList(),
            profiles = profiles,
            globalActiveProfileId = appContainer.profileRepository.getActiveProfileId(),
            perAppEnabled = false,
        )
    }

    private suspend fun resolveForPackage(packageName: String?): EffectiveProfile? {
        return appContainer.resolveEffectiveProfileUseCase.resolve(
            foregroundPackage = packageName,
            rules = appContainer.appRuleRepository.getRules(),
            profiles = appContainer.profileRepository.getProfiles(),
            globalActiveProfileId = appContainer.profileRepository.getActiveProfileId(),
            perAppEnabled = latestSettings.perAppProfilesEnabled,
        )
    }

    private suspend fun applyGlobal(force: Boolean) {
        val global = resolveForPackage(null) ?: return
        applyEffective(global, force)
    }

    private suspend fun applyEffective(effective: EffectiveProfile, force: Boolean): Boolean {
        val rawFingerprint = fingerprint(effective.profile)
        if (!force && rawFingerprint == lastAppliedRawFingerprint) return false

        val state = appContainer.hardwareRepository.readSystemState(null)
        if (!state.isRootGranted || state.clusters.isEmpty()) return false

        val sanitized = appContainer.validateProfileUseCase.sanitize(
            effective.profile,
            state.clusters,
        )
        val effectiveFingerprint = fingerprint(sanitized)
        if (!force && effectiveFingerprint == lastAppliedEffectiveFingerprint) {
            lastAppliedRawFingerprint = rawFingerprint
            return true
        }

        val report = appContainer.applyProfileUseCase(
            effective.profile,
            state.clusters,
            markActive = false,
        )
        if (report.rootGranted && report.hasAnySuccess) {
            lastAppliedRawFingerprint = rawFingerprint
            lastAppliedEffectiveFingerprint = effectiveFingerprint
            return true
        }
        return false
    }

    private fun fingerprint(profile: CpuProfile): String =
        profile.clusters.sortedBy { it.policyId }.joinToString("|") {
            "${it.policyId}:${it.governor}:${it.minFreqKHz}:${it.maxFreqKHz}"
        }

    private fun notificationText(packageName: String?, effective: EffectiveProfile): String {
        val profileName = effective.profile.name
        return if (effective.appPackage != null && packageName != null) {
            "${appLabel(packageName)} → $profileName"
        } else {
            "Global profile: $profileName"
        }
    }

    private fun appLabel(packageName: String): String = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)

    private fun buildIgnoredPackages(): Set<String> {
        // Only transient overlays are ignored. Launcher, CPU Manager itself, and unassigned apps
        // are treated like any other foreground package and fall back to the global profile.
        val ignored = mutableSetOf("com.android.systemui")
        runCatching {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.forEach { ignored.add(it.packageName) }
            val defaultIme = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD,
            )
            defaultIme?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { ignored.add(it) }
        }
        return ignored
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Per-app CPU profiles",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows the active per-app CPU profile and keeps monitoring running."
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cpu)
            .setContentTitle("Per-app CPU profiles")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
    }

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
        const val ACTION_STOP = "com.cpu.manager.action.STOP_PER_APP_MONITOR"
        private const val CHANNEL_ID = "per_app_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "PerAppMonitor"
    }
}
