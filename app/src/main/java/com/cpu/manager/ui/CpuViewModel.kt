package com.cpu.manager.ui

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cpu.manager.CpuManagerApp
import com.cpu.manager.data.foreground.UsageAccess
import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ChargingMonitorState
import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.ForegroundAppState
import com.cpu.manager.domain.model.SystemCpuState
import com.cpu.manager.domain.repository.AppRuleRepository
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository
import com.cpu.manager.domain.repository.SettingsRepository
import com.cpu.manager.domain.usecase.ApplyProfileUseCase
import com.cpu.manager.domain.usecase.DetectProfileDriftUseCase
import com.cpu.manager.domain.usecase.ResolveEffectiveProfileUseCase
import com.cpu.manager.domain.usecase.ValidateProfileUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class AppListItem(
    val packageName: String,
    val label: String,
)

data class CpuUiState(
    val systemState: SystemCpuState = SystemCpuState(),
    val profiles: List<CpuProfile> = emptyList(),
    val editingProfile: CpuProfile? = null,
    val driftedFields: List<String> = emptyList(),
    val isApplying: Boolean = false,
    val isLoadingInitial: Boolean = true,
    val snackbarMessage: String? = null,
    val appRules: List<AppRule> = emptyList(),
    val launchableApps: List<AppListItem> = emptyList(),
    val usageAccessGranted: Boolean = false,
    val foregroundPackage: String? = null,
    val monitoringActive: Boolean = false,
)

data class DashboardUiState(
    val systemState: SystemCpuState = SystemCpuState(),
    val profiles: List<CpuProfile> = emptyList(),
    val driftedFields: List<String> = emptyList(),
    val isApplying: Boolean = false,
    val isLoadingInitial: Boolean = true,
)

data class ProfilesUiState(
    val profiles: List<CpuProfile> = emptyList(),
    val activeProfileId: String? = null,
    val isApplying: Boolean = false,
)

data class AppsUiState(
    val profiles: List<CpuProfile> = emptyList(),
    val appRules: List<AppRule> = emptyList(),
    val launchableApps: List<AppListItem> = emptyList(),
    val usageAccessGranted: Boolean = false,
    val foregroundPackage: String? = null,
    val monitoringActive: Boolean = false,
)

data class SettingsUiState(
    val profiles: List<CpuProfile> = emptyList(),
    val isRootGranted: Boolean = false,
)

data class RootGateUiState(
    val isLoadingInitial: Boolean = true,
    val isRootGranted: Boolean = false,
)

data class EditProfileUiState(
    val profile: CpuProfile,
    val hardwareClusters: List<CpuCluster>,
)

interface MonitorController {
    fun startPerApp()
    fun stopPerApp()
    fun startCharging()
    fun stopCharging()
}

class CpuViewModel(
    private val hardwareRepository: HardwareRepository,
    private val profileRepository: ProfileRepository,
    private val appRuleRepository: AppRuleRepository,
    private val settingsRepository: SettingsRepository,
    private val applyProfileUseCase: ApplyProfileUseCase,
    private val validateProfileUseCase: ValidateProfileUseCase,
    private val resolveEffectiveProfileUseCase: ResolveEffectiveProfileUseCase,
    private val foregroundState: StateFlow<ForegroundAppState>,
    val charging: StateFlow<ChargingMonitorState>,
    private val monitorController: MonitorController,
    private val loadApps: suspend () -> List<AppListItem>,
    private val isUsageAccessGranted: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val driftDetector = DetectProfileDriftUseCase()

    private val _uiState = MutableStateFlow(CpuUiState())
    val uiState: StateFlow<CpuUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings(),
    )

    val dashboardState: StateFlow<DashboardUiState> = uiState
        .map { state ->
            DashboardUiState(
                systemState = state.systemState,
                profiles = state.profiles,
                driftedFields = state.driftedFields,
                isApplying = state.isApplying,
                isLoadingInitial = state.isLoadingInitial,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), DashboardUiState())

    val profilesState: StateFlow<ProfilesUiState> = uiState
        .map { state ->
            ProfilesUiState(
                profiles = state.profiles,
                activeProfileId = state.systemState.activeProfileId,
                isApplying = state.isApplying,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ProfilesUiState())

    val appsState: StateFlow<AppsUiState> = uiState
        .map { state ->
            AppsUiState(
                profiles = state.profiles,
                appRules = state.appRules,
                launchableApps = state.launchableApps,
                usageAccessGranted = state.usageAccessGranted,
                foregroundPackage = state.foregroundPackage,
                monitoringActive = state.monitoringActive,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AppsUiState())

    val settingsState: StateFlow<SettingsUiState> = uiState
        .map { state -> SettingsUiState(state.profiles, state.systemState.isRootGranted) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SettingsUiState())

    val rootGateState: StateFlow<RootGateUiState> = uiState
        .map { state ->
            RootGateUiState(
                isLoadingInitial = state.isLoadingInitial,
                isRootGranted = state.systemState.isRootGranted,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), RootGateUiState())

    val editProfileUi: StateFlow<EditProfileUiState?> = uiState
        .map { state ->
            state.editingProfile?.let { EditProfileUiState(it, state.systemState.clusters) }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    val snackbarMessage: StateFlow<String?> = uiState
        .map { it.snackbarMessage }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    private val refreshMutex = Mutex()
    private var monitorJob: Job? = null
    private var profilesInitialized = false
    private var rulesLoaded = false

    @Volatile
    private var hasBackgroundedOnce = false
    private val consecutiveDriftTicks = AtomicInteger(0)

    init {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                if (settingsRepository.settings.first().perAppProfilesEnabled) {
                    monitorController.startPerApp()
                }
            }.onFailure { Log.w(TAG, "Failed to restore per-app monitor", it) }
        }
        viewModelScope.launch {
            foregroundState.collect { fs ->
                _uiState.update {
                    it.copy(
                        foregroundPackage = fs.packageName,
                        monitoringActive = fs.monitoringActive,
                    )
                }
            }
        }
        loadLaunchableApps()
        refreshUsageAccess()
    }

    private fun loadLaunchableApps() {
        viewModelScope.launch(ioDispatcher) {
            val apps = runCatching { loadApps() }
                .onFailure { Log.w(TAG, "Failed to load launchable apps", it) }
                .getOrDefault(emptyList())
            _uiState.update { it.copy(launchableApps = apps) }
        }
    }

    fun refreshUsageAccess() {
        _uiState.update { it.copy(usageAccessGranted = isUsageAccessGranted()) }
    }

    fun setMonitoringActive(active: Boolean) {
        if (active) {
            if (monitorJob?.isActive == true) return
            val shouldRecheckRoot = hasBackgroundedOnce && !_uiState.value.systemState.isRootGranted
            monitorJob = viewModelScope.launch(ioDispatcher) {
                if (shouldRecheckRoot) {
                    runCatching { hardwareRepository.refreshRootStatus() }
                        .onFailure { Log.w(TAG, "Root status refresh failed", it) }
                }
                while (isActive) {
                    try {
                        refreshOnce()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.w(TAG, "Refresh tick failed", t)
                    }
                    delay(settings.value.pollingIntervalMs)
                }
            }
        } else {
            hasBackgroundedOnce = true
            monitorJob?.cancel()
            monitorJob = null
        }
    }

    internal suspend fun refreshOnce() = refreshMutex.withLock {
        val activeId = profileRepository.getActiveProfileId()
        val initialState = hardwareRepository.readSystemState(activeId)
        val profiles = if (!profilesInitialized) {
            if (initialState.isRootGranted && initialState.clusters.isNotEmpty()) {
                profileRepository.ensureInitialized(initialState.clusters).also {
                    profilesInitialized = true
                }
            } else {
                profileRepository.getProfiles()
            }
        } else {
            _uiState.value.profiles.ifEmpty { profileRepository.getProfiles() }
        }
        val rules = if (!rulesLoaded) {
            appRuleRepository.getRules().also { rulesLoaded = true }
        } else {
            _uiState.value.appRules
        }

        val settingsNow = settings.value
        val foregroundPkg = foregroundState.value.packageName
        val effective = resolveEffectiveProfileUseCase.resolve(
            foregroundPackage = foregroundPkg,
            rules = rules,
            profiles = profiles,
            globalActiveProfileId = activeId,
            perAppEnabled = settingsNow.perAppProfilesEnabled,
        )
        val effectiveProfile = effective?.profile
        val state = initialState.copy(activeProfileId = effectiveProfile?.id)

        val rawDrifts = if (
            state.isRootGranted &&
            effectiveProfile != null &&
            state.clusters.isNotEmpty()
        ) {
            driftDetector.detectDrifts(effectiveProfile, state.clusters)
        } else {
            emptyList()
        }
        val confirmedDrifts = if (rawDrifts.isNotEmpty()) {
            if (consecutiveDriftTicks.incrementAndGet() >= 2) rawDrifts else emptyList()
        } else {
            consecutiveDriftTicks.set(0)
            emptyList()
        }

        _uiState.update {
            it.copy(
                systemState = state,
                profiles = profiles,
                appRules = rules,
                driftedFields = confirmedDrifts,
                isLoadingInitial = false,
            )
        }
    }

    fun setChargingMonitoring(active: Boolean) {
        if (active) {
            monitorController.startCharging()
        } else {
            monitorController.stopCharging()
        }
    }

    fun recheckRoot() {
        viewModelScope.launch(ioDispatcher) {
            val granted = hardwareRepository.refreshRootStatus()
            refreshOnce()
            val msg = if (granted) "Root access granted" else "Root access denied or unavailable"
            _uiState.update { it.copy(snackbarMessage = msg) }
        }
    }

    fun applyProfile(profile: CpuProfile) {
        if (_uiState.value.systemState.clusters.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "CPU sysfs unavailable") }
            return
        }
        var started = false
        _uiState.update { current ->
            if (current.isApplying) {
                current
            } else {
                started = true
                current.copy(isApplying = true)
            }
        }
        if (!started) return

        viewModelScope.launch(ioDispatcher) {
            try {
                val report = applyProfileUseCase(
                    profile = profile,
                    currentClusters = _uiState.value.systemState.clusters,
                )
                consecutiveDriftTicks.set(0)
                refreshOnce()
                val summary = when {
                    !report.rootGranted -> "Root access is required to apply CPU profiles"
                    report.failedCount > 0 -> "Applied '${profile.name}' (${report.failedCount} failed)"
                    else -> "Applied '${profile.name}'"
                }
                _uiState.update {
                    it.copy(
                        snackbarMessage = summary,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Throwable) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to apply profile: ${ex.message ?: "unknown error"}")
                }
            } finally {
                _uiState.update { it.copy(isApplying = false) }
            }
        }
    }

    fun setPerAppProfilesEnabled(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setPerAppProfilesEnabled(enabled)
            if (enabled) {
                monitorController.startPerApp()
            } else {
                monitorController.stopPerApp()
            }
        }
    }

    fun assignAppProfile(packageName: String, label: String, profileId: String?) {
        viewModelScope.launch(ioDispatcher) {
            val profile = profileId?.let { id -> _uiState.value.profiles.firstOrNull { it.id == id } }
            val cleanProfileId = profile?.id
            val saved = if (cleanProfileId == null) {
                appRuleRepository.deleteRule(packageName)
                true
            } else {
                appRuleRepository.saveRule(
                    AppRule(
                        packageName = packageName,
                        label = label,
                        profileId = cleanProfileId,
                    ),
                )
            }
            val rules = appRuleRepository.getRules()
            val message = when {
                !saved -> "Failed to save app rule"
                cleanProfileId != null -> "Assigned '$label' to ${profile?.name ?: cleanProfileId}"
                else -> "Cleared app rule for $label"
            }
            _uiState.update {
                it.copy(
                    appRules = rules,
                    snackbarMessage = message,
                )
            }
        }
    }

    fun setScreenOffProfileId(profileId: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepository.setScreenOffProfileId(profileId)
        }
    }

    fun startCreateProfile() {
        val clusters = _uiState.value.systemState.clusters
        if (clusters.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "CPU sysfs unavailable") }
            return
        }
        val newProfile = CpuProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = "Custom Profile",
            description = "",
            isDefault = false,
            clusters = clusters.map { c ->
                ClusterSetting(
                    policyId = c.policyId,
                    governor = c.currentGovernor,
                    minFreqKHz = c.currentMinFreqKHz,
                    maxFreqKHz = c.currentMaxFreqKHz,
                )
            },
        )
        _uiState.update { it.copy(editingProfile = newProfile) }
    }

    fun startEditProfile(profile: CpuProfile) {
        _uiState.update { it.copy(editingProfile = profile) }
    }

    fun dismissEdit() {
        _uiState.update { it.copy(editingProfile = null) }
    }

    fun saveProfile(profile: CpuProfile) {
        viewModelScope.launch(ioDispatcher) {
            val state = _uiState.value.systemState
            val sanitized = validateProfileUseCase.sanitize(profile, state.clusters)
            val ok = profileRepository.saveProfile(sanitized)
            val updatedList = profileRepository.getProfiles()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    editingProfile = null,
                    snackbarMessage = if (ok) "Saved '${sanitized.name}'" else "Failed to save profile",
                )
            }
        }
    }

    fun resetDefaultProfile() {
        val clusters = _uiState.value.systemState.clusters
        if (clusters.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "CPU sysfs unavailable") }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val restored = profileRepository.resetDefaultProfile(clusters)
            val updatedList = profileRepository.getProfiles()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    editingProfile = null,
                    snackbarMessage = if (restored != null) {
                        "Reset '${restored.name}' to hardware defaults"
                    } else {
                        "Failed to reset default profile"
                    },
                )
            }
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch(ioDispatcher) {
            val deleted = profileRepository.deleteProfile(id)
            if (deleted) {
                appRuleRepository.deleteRulesForProfile(id)
                if (profileRepository.getActiveProfileId() == id) {
                    profileRepository.setActiveProfileId(CpuProfile.DEFAULT_PROFILE_ID)
                }
                if (settings.value.screenOffProfileId == id) {
                    settingsRepository.setScreenOffProfileId(null)
                }
            }
            val updatedList = profileRepository.getProfiles()
            val updatedRules = appRuleRepository.getRules()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    appRules = updatedRules,
                    snackbarMessage = if (deleted) "Profile deleted" else "Cannot delete default profile",
                )
            }
        }
    }

    fun setPollingIntervalMs(intervalMs: Long) {
        viewModelScope.launch { settingsRepository.setPollingIntervalMs(intervalMs) }
    }

    fun setApplyOnBoot(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setApplyOnBoot(enabled) }
    }

    fun setBootDelaySeconds(seconds: Int) {
        viewModelScope.launch { settingsRepository.setBootDelaySeconds(seconds) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val app = application as CpuManagerApp
            val container = app.container
            return CpuViewModel(
                hardwareRepository = container.hardwareRepository,
                profileRepository = container.profileRepository,
                appRuleRepository = container.appRuleRepository,
                settingsRepository = container.settingsRepository,
                applyProfileUseCase = container.applyProfileUseCase,
                validateProfileUseCase = container.validateProfileUseCase,
                resolveEffectiveProfileUseCase = container.resolveEffectiveProfileUseCase,
                foregroundState = container.foregroundState,
                charging = container.chargingState,
                monitorController = object : MonitorController {
                    override fun startPerApp() = container.startPerAppMonitor()
                    override fun stopPerApp() = container.stopPerAppMonitor()
                    override fun startCharging() = container.startChargingMonitor()
                    override fun stopCharging() = container.stopChargingMonitor()
                },
                loadApps = { loadLaunchableApps(application) },
                isUsageAccessGranted = { UsageAccess.isGranted(application) },
            ) as T
        }
    }

    private companion object {
        const val TAG = "CpuViewModel"
    }
}

private fun loadLaunchableApps(app: Application): List<AppListItem> = runCatching {
    val pm = app.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, 0)
        .mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == app.packageName) return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrNull()
            AppListItem(pkg, label?.ifBlank { pkg } ?: pkg)
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}.getOrDefault(emptyList())
