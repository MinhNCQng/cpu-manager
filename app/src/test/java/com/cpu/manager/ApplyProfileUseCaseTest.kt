package com.cpu.manager

import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository
import com.cpu.manager.domain.usecase.ApplyProfileUseCase
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApplyProfileUseCaseTest {

    private class FakeHardware(
        private val report: ApplyReport = ApplyReport(rootGranted = true, appliedCount = 1),
    ) : HardwareRepository {
        var appliedProfile: CpuProfile? = null
        override suspend fun refreshRootStatus(): Boolean = report.rootGranted
        override suspend fun readSystemState(activeProfileId: String?) =
            error("not used in these tests")
        override suspend fun applyProfile(
            profile: CpuProfile,
            currentClusters: List<CpuCluster>,
        ): ApplyReport {
            appliedProfile = profile
            return report
        }
    }

    private class FakeProfiles : ProfileRepository {
        var activeId: String? = null
        override suspend fun ensureInitialized(clusters: List<CpuCluster>): List<CpuProfile> = emptyList()
        override suspend fun resetDefaultProfile(clusters: List<CpuCluster>): CpuProfile? = null
        override suspend fun getProfiles(): List<CpuProfile> = emptyList()
        override suspend fun getProfile(id: String): CpuProfile? = null
        override suspend fun saveProfile(profile: CpuProfile): Boolean = true
        override suspend fun deleteProfile(id: String): Boolean = true
        override suspend fun getActiveProfileId(): String? = activeId
        override suspend fun setActiveProfileId(id: String?) { activeId = id }
    }

    private val profile = CpuProfile(id = "gaming", name = "Gaming")

    @Test
    fun `marks profile active by default`() = runTest {
        val profiles = FakeProfiles()
        val useCase = ApplyProfileUseCase(FakeHardware(), profiles)

        val report = useCase(profile, emptyList())

        assertEquals("gaming", profiles.activeId)
        assertEquals(1, report.appliedCount)
    }

    @Test
    fun `does not overwrite active profile when markActive is false`() = runTest {
        val profiles = FakeProfiles().apply { activeId = "global" }
        val useCase = ApplyProfileUseCase(FakeHardware(), profiles)

        useCase(profile, emptyList(), markActive = false)

        assertEquals("global", profiles.activeId)
    }

    @Test
    fun `failed apply does not mark active`() = runTest {
        val profiles = FakeProfiles()
        val useCase = ApplyProfileUseCase(
            FakeHardware(ApplyReport(rootGranted = true, appliedCount = 0, failedCount = 1)),
            profiles,
        )

        useCase(profile, emptyList())

        assertNull(profiles.activeId)
    }
}
