package com.cpu.manager

import com.cpu.manager.data.persistence.JsonProfileRepository
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonProfileRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val clusters = listOf(
        CpuCluster(
            policyId = 0,
            name = "Efficiency",
            cpuIds = listOf(0, 1),
            currentGovernor = "uag",
            availableGovernors = listOf("uag", "powersave", "performance"),
            availableFrequenciesKHz = listOf(364_800L, 1_248_000L, 2_265_600L),
            currentMinFreqKHz = 364_800L,
            currentMaxFreqKHz = 2_265_600L,
            hardwareMinFreqKHz = 364_800L,
            hardwareMaxFreqKHz = 2_265_600L,
        ),
    )

    @Test
    fun `initializes presets, persists custom profiles, and protects default profile`() = runTest {
        val repo = JsonProfileRepository(tempFolder.root)
        val initial = repo.ensureInitialized(clusters)

        assertEquals(3, initial.size)
        assertTrue(initial[0].isDefault)
        assertFalse(repo.deleteProfile(CpuProfile.DEFAULT_PROFILE_ID))

        val custom = CpuProfile(id = "my_game", name = "Gaming", description = "High perf")
        assertTrue(repo.saveProfile(custom))
        assertEquals(4, repo.getProfiles().size)

        assertTrue(repo.deleteProfile("my_game"))
        assertEquals(3, repo.getProfiles().size)
    }

    @Test
    fun `caches profiles and active id in memory with coherent writes`() = runTest {
        val repo = JsonProfileRepository(tempFolder.root)
        repo.ensureInitialized(clusters)
        val profilesFile = java.io.File(tempFolder.root, "cpu_profiles.json")
        assertTrue(profilesFile.delete())
        assertEquals(3, repo.getProfiles().size)

        repo.setActiveProfileId("my_profile")
        val activeFile = java.io.File(tempFolder.root, "active_profile.txt")
        assertTrue(activeFile.delete())
        assertEquals("my_profile", repo.getActiveProfileId())

        assertTrue(repo.saveProfile(CpuProfile(id = "cached", name = "Cached")))
        assertTrue(repo.getProfiles().any { it.id == "cached" })
        assertTrue(repo.deleteProfile("cached"))
        assertFalse(repo.getProfiles().any { it.id == "cached" })

        repo.setActiveProfileId(null)
        assertTrue(repo.getActiveProfileId() == null)
    }

    @Test
    fun `stock default avoids capturing powersave or performance on fresh install`() = runTest {
        val powersaveClusters = listOf(
            clusters[0].copy(currentGovernor = "powersave"),
        )
        val repo = JsonProfileRepository(tempFolder.root)
        val profiles = repo.ensureInitialized(powersaveClusters)
        val stockDefault = profiles.first { it.isDefault }

        assertEquals("uag", stockDefault.clusters[0].governor)
        assertEquals(364_800L, stockDefault.clusters[0].minFreqKHz)
        assertEquals(2_265_600L, stockDefault.clusters[0].maxFreqKHz)
    }

    @Test
    fun `battery saver uses stock dynamic governor with capped max frequency`() = runTest {
        val repo = JsonProfileRepository(tempFolder.root)
        val profiles = repo.ensureInitialized(clusters)
        val batterySaver = profiles.first { it.id == CpuProfile.BATTERY_SAVER_ID }

        assertEquals("uag", batterySaver.clusters[0].governor)
        assertEquals(364_800L, batterySaver.clusters[0].minFreqKHz)
        assertEquals(1_248_000L, batterySaver.clusters[0].maxFreqKHz)
    }

    @Test
    fun `resetDefaultProfile restores stock default after edits`() = runTest {
        val repo = JsonProfileRepository(tempFolder.root)
        val initial = repo.ensureInitialized(clusters)
        val edited = initial.first { it.isDefault }.copy(
            name = "Modified Default",
            clusters = initial.first { it.isDefault }.clusters.map {
                it.copy(governor = "powersave", maxFreqKHz = 1_248_000L)
            },
        )
        assertTrue(repo.saveProfile(edited))
        assertEquals("Modified Default", repo.getProfile(CpuProfile.DEFAULT_PROFILE_ID)?.name)

        val restored = repo.resetDefaultProfile(clusters)
        assertEquals("Stock Default", restored?.name)
        assertEquals("uag", restored?.clusters?.first()?.governor)
        assertEquals(2_265_600L, restored?.clusters?.first()?.maxFreqKHz)
        assertEquals("Stock Default", repo.getProfile(CpuProfile.DEFAULT_PROFILE_ID)?.name)
    }
}
