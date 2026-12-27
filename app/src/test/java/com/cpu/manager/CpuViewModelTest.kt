package com.cpu.manager

import androidx.lifecycle.viewModelScope
import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ApplyReport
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
import com.cpu.manager.domain.usecase.ResolveEffectiveProfileUseCase
import com.cpu.manager.domain.usecase.ValidateProfileUseCase
import com.cpu.manager.ui.CpuViewModel
import com.cpu.manager.ui.MonitorController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CpuViewModelTest {

    private val cluster0 = CpuCluster(
        policyId = 0,
        name = "Efficiency (Policy 0)",
        cpuIds = listOf(0, 1),
        currentGovernor = "powersave",
        availableGovernors = listOf("uag", "powersave", "performance"),
        availableFrequenciesKHz = listOf(364_800L, 1_248_000L, 2_265_600L),
        currentMinFreqKHz = 364_800L,
        currentMaxFreqKHz = 1_248_000L,
        hardwareMinFreqKHz = 364_800L,
        hardwareMaxFreqKHz = 2_265_600L,
    )

    private class FakeHardwareRepository(
        var state: SystemCpuState,
        private val report: ApplyReport = ApplyReport(rootGranted = true, appliedCount = 1),
    ) : HardwareRepository {
        val appliedProfiles = mutableListOf<CpuProfile>()
        override suspend fun refreshRootStatus(): Boolean = state.isRootGranted
        override suspend fun readSystemState(activeProfileId: String?): SystemCpuState =
            state.copy(activeProfileId = activeProfileId)
        override suspend fun applyProfile(
            profile: CpuProfile,
            currentClusters: List<CpuCluster>,
        ): ApplyReport {
            appliedProfiles.add(profile)
            return report
        }
    }

    private class FakeProfileRepository(
        var profiles: List<CpuProfile> = emptyList(),
        var activeId: String? = null,
    ) : ProfileRepository {
        var ensureCalls = 0
        override suspend fun ensureInitialized(clusters: List<CpuCluster>): List<CpuProfile> {
            ensureCalls++
            if (profiles.isEmpty()) {
                profiles = listOf(
                    CpuProfile(
                        id = CpuProfile.DEFAULT_PROFILE_ID,
                        name = "Stock Default",
                        isDefault = true,
                        clusters = clusters.map {
                            ClusterSetting(
                                policyId = it.policyId,
                                governor = it.currentGovernor,
                                minFreqKHz = it.hardwareMinFreqKHz,
                                maxFreqKHz = it.hardwareMaxFreqKHz,
                            )
                        },
                    ),
                )
            }
            return profiles
        }
        override suspend fun resetDefaultProfile(clusters: List<CpuCluster>): CpuProfile? =
            profiles.firstOrNull { it.isDefault }
        override suspend fun getProfiles(): List<CpuProfile> = profiles
        override suspend fun getProfile(id: String): CpuProfile? =
            profiles.firstOrNull { it.id == id }
        override suspend fun saveProfile(profile: CpuProfile): Boolean {
            profiles = profiles.filterNot { it.id == profile.id } + profile
            return true
        }
        override suspend fun deleteProfile(id: String): Boolean {
            val before = profiles.size
            profiles = profiles.filterNot { it.id == id }
            return profiles.size != before
        }
        override suspend fun getActiveProfileId(): String? = activeId
        override suspend fun setActiveProfileId(id: String?) {
            activeId = id
        }
    }

    private class FakeAppRuleRepository(
        var rules: List<AppRule> = emptyList(),
    ) : AppRuleRepository {
        override suspend fun getRules(): List<AppRule> = rules
        override suspend fun getRule(packageName: String): AppRule? =
            rules.firstOrNull { it.packageName == packageName }
        override suspend fun saveRule(rule: AppRule): Boolean {
            rules = rules.filterNot { it.packageName == rule.packageName } + rule
            return true
        }
        override suspend fun deleteRule(packageName: String): Boolean {
            val before = rules.size
            rules = rules.filterNot { it.packageName == packageName }
            return rules.size != before
        }
        override suspend fun deleteRulesForProfile(profileId: String): Boolean {
            val before = rules.size
            rules = rules.filterNot { it.profileId == profileId }
            return rules.size != before
        }
    }

    private class FakeSettingsRepository(
        initial: AppSettings = AppSettings(),
    ) : SettingsRepository {
        private val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state
        override suspend fun setPollingIntervalMs(intervalMs: Long) {
            state.value = state.value.copy(pollingIntervalMs = intervalMs)
        }
        override suspend fun setApplyOnBoot(enabled: Boolean) {
            state.value = state.value.copy(applyOnBoot = enabled)
        }
        override suspend fun setBootDelaySeconds(seconds: Int) {
            state.value = state.value.copy(bootDelaySeconds = seconds)
        }
        override suspend fun markBootApplyInProgress(inProgress: Boolean) = Unit
        override suspend fun isBootApplyInProgress(): Boolean = false
        override suspend fun markBootCrashDetected(detected: Boolean) = Unit
        override suspend fun setPerAppProfilesEnabled(enabled: Boolean) {
            state.value = state.value.copy(perAppProfilesEnabled = enabled)
        }
        override suspend fun setAppMonitorIntervalMs(intervalMs: Long) {
            state.value = state.value.copy(appMonitorIntervalMs = intervalMs)
        }
        override suspend fun setScreenOffProfileId(id: String?) {
            state.value = state.value.copy(screenOffProfileId = id)
        }
    }

    private class FakeMonitors : MonitorController {
        override fun startPerApp() = Unit
        override fun stopPerApp() = Unit
        override fun startCharging() = Unit
        override fun stopCharging() = Unit
    }

    private fun TestScope.createViewModel(
        hardware: FakeHardwareRepository,
        profiles: FakeProfileRepository,
        rules: FakeAppRuleRepository = FakeAppRuleRepository(),
    ): CpuViewModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val validate = ValidateProfileUseCase()
        return CpuViewModel(
            hardwareRepository = hardware,
            profileRepository = profiles,
            appRuleRepository = rules,
            settingsRepository = FakeSettingsRepository(),
            applyProfileUseCase = ApplyProfileUseCase(hardware, profiles, validate),
            validateProfileUseCase = validate,
            resolveEffectiveProfileUseCase = ResolveEffectiveProfileUseCase(),
            foregroundState = MutableStateFlow(ForegroundAppState()),
            charging = MutableStateFlow(ChargingMonitorState()),
            monitorController = FakeMonitors(),
            loadApps = { emptyList() },
            isUsageAccessGranted = { false },
            ioDispatcher = dispatcher,
        )
    }

    @Test
    fun `initializes profiles on the first tick`() = runTest {
        val hardware = FakeHardwareRepository(
            SystemCpuState(isRootGranted = true, clusters = listOf(cluster0)),
        )
        val profiles = FakeProfileRepository()
        val vm = createViewModel(hardware, profiles)
        try {
            advanceUntilIdle()
            assertEquals(0, profiles.ensureCalls)

            vm.refreshOnce()

            assertEquals(1, profiles.ensureCalls)
            assertEquals(1, vm.uiState.value.profiles.size)
            assertEquals(CpuProfile.DEFAULT_PROFILE_ID, vm.uiState.value.systemState.activeProfileId)
            assertFalse(vm.uiState.value.isLoadingInitial)

            vm.refreshOnce()
            assertEquals(1, profiles.ensureCalls)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `requires two consecutive drift ticks before reporting drift`() = runTest {
        val activeProfile = CpuProfile(
            id = "battery",
            name = "Battery",
            clusters = listOf(ClusterSetting(0, "powersave", 364_800L, 1_248_000L)),
        )
        val hardware = FakeHardwareRepository(
            SystemCpuState(
                isRootGranted = true,
                clusters = listOf(
                    cluster0.copy(currentGovernor = "uag", currentMaxFreqKHz = 2_265_600L),
                ),
            ),
        )
        val profiles = FakeProfileRepository(profiles = listOf(activeProfile), activeId = "battery")
        val vm = createViewModel(hardware, profiles)
        try {
            advanceUntilIdle()

            vm.refreshOnce()
            assertTrue(vm.uiState.value.driftedFields.isEmpty())

            vm.refreshOnce()
            assertEquals(2, vm.uiState.value.driftedFields.size)

            vm.refreshOnce()
            assertEquals(2, vm.uiState.value.driftedFields.size)

            hardware.state = hardware.state.copy(clusters = listOf(cluster0))
            vm.refreshOnce()
            assertTrue(vm.uiState.value.driftedFields.isEmpty())
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `applyProfile applies, marks active and reports result`() = runTest {
        val hardware = FakeHardwareRepository(
            SystemCpuState(isRootGranted = true, clusters = listOf(cluster0)),
        )
        val profiles = FakeProfileRepository()
        val vm = createViewModel(hardware, profiles)
        try {
            advanceUntilIdle()
            vm.refreshOnce()

            val target = CpuProfile(
                id = "performance",
                name = "Performance",
                clusters = listOf(ClusterSetting(0, "performance", 364_800L, 2_265_600L)),
            )
            vm.applyProfile(target)
            advanceUntilIdle()

            assertEquals(listOf("performance"), hardware.appliedProfiles.map { it.id })
            assertEquals("performance", profiles.activeId)
            assertEquals("Applied 'Performance'", vm.uiState.value.snackbarMessage)
            assertFalse(vm.uiState.value.isApplying)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `defers default profile initialization until root is granted`() = runTest {
        val hardware = FakeHardwareRepository(
            SystemCpuState(isRootGranted = false, clusters = listOf(cluster0)),
        )
        val profiles = FakeProfileRepository()
        val vm = createViewModel(hardware, profiles)
        try {
            advanceUntilIdle()
            vm.refreshOnce()

            assertEquals(0, profiles.ensureCalls)
            assertFalse(vm.uiState.value.systemState.isRootGranted)

            hardware.state = hardware.state.copy(isRootGranted = true)
            vm.refreshOnce()

            assertEquals(1, profiles.ensureCalls)
            assertTrue(vm.uiState.value.systemState.isRootGranted)
            assertEquals(1, vm.uiState.value.profiles.size)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
