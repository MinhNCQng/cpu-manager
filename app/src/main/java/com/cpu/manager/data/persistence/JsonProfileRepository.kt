package com.cpu.manager.data.persistence

import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.repository.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

class JsonProfileRepository(
    private val storageDir: File,
) : ProfileRepository {

    private val mutex = Mutex()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val profilesFile: File get() = File(storageDir, "cpu_profiles.json")
    private val activeProfileFile: File get() = File(storageDir, "active_profile.txt")

    override suspend fun ensureInitialized(clusters: List<CpuCluster>): List<CpuProfile> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val loaded = readProfilesUnsafe()
                val existingDefault = loaded.firstOrNull { it.isDefault }
                val existingPolicyIds = existingDefault?.clusters?.map { it.policyId }?.toSet()
                val currentPolicyIds = clusters.map { it.policyId }.toSet()
                if (existingDefault != null &&
                    existingPolicyIds == currentPolicyIds &&
                    clusters.isNotEmpty()
                ) {
                    return@withLock loaded
                }

                val updated = loaded.filterNot { it.isDefault }.toMutableList()
                val defaultProfile = createDefaultProfile(clusters)
                updated.add(0, defaultProfile)

                if (updated.size == 1 && clusters.isNotEmpty()) {
                    updated.add(createBatterySaverPreset(clusters))
                    updated.add(createPerformancePreset(clusters))
                }

                writeProfilesAtomicUnsafe(updated)
                updated
            }
        }

    override suspend fun getProfiles(): List<CpuProfile> = withContext(Dispatchers.IO) {
        mutex.withLock { readProfilesUnsafe() }
    }

    override suspend fun getProfile(id: String): CpuProfile? = withContext(Dispatchers.IO) {
        mutex.withLock { readProfilesUnsafe().firstOrNull { it.id == id } }
    }

    override suspend fun saveProfile(profile: CpuProfile): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readProfilesUnsafe().toMutableList()
            val idx = current.indexOfFirst { it.id == profile.id }
            val stamped = profile.copy(updatedAtMs = System.currentTimeMillis())
            if (idx >= 0) {
                current[idx] = stamped
            } else {
                current.add(stamped)
            }
            writeProfilesAtomicUnsafe(current)
        }
    }

    override suspend fun deleteProfile(id: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readProfilesUnsafe()
            val target = current.firstOrNull { it.id == id } ?: return@withLock false
            if (target.isDefault) return@withLock false
            val remaining = current.filterNot { it.id == id }
            writeProfilesAtomicUnsafe(remaining)
        }
    }

    override suspend fun getActiveProfileId(): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (activeProfileFile.exists()) {
                    activeProfileFile.readText().trim().ifBlank { null }
                } else null
            }.getOrNull()
        }
    }

    override suspend fun setActiveProfileId(id: String?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    if (!storageDir.exists()) storageDir.mkdirs()
                    if (id.isNullOrBlank()) {
                        activeProfileFile.delete()
                    } else {
                        val tmp = File(storageDir, "active_profile.txt.tmp")
                        tmp.writeText(id)
                        if (!tmp.renameTo(activeProfileFile)) {
                            activeProfileFile.writeText(id)
                            tmp.delete()
                        }
                    }
                }
            }
        }
    }

    private fun readProfilesUnsafe(): List<CpuProfile> {
        if (!profilesFile.exists()) return emptyList()
        return runCatching {
            val raw = profilesFile.readText()
            if (raw.isBlank()) emptyList() else json.decodeFromString<List<CpuProfile>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun writeProfilesAtomicUnsafe(profiles: List<CpuProfile>): Boolean {
        return runCatching {
            if (!storageDir.exists()) storageDir.mkdirs()
            val tmp = File(storageDir, "cpu_profiles.json.tmp")
            tmp.writeText(json.encodeToString(profiles))
            if (!tmp.renameTo(profilesFile)) {
                profilesFile.writeText(tmp.readText())
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    private fun createDefaultProfile(clusters: List<CpuCluster>): CpuProfile {
        val settings = clusters.map { c ->
            val stockGovernor = resolveStockGovernor(c)
            ClusterSetting(
                policyId = c.policyId,
                governor = stockGovernor,
                minFreqKHz = c.hardwareMinFreqKHz,
                maxFreqKHz = c.hardwareMaxFreqKHz,
            )
        }
        return CpuProfile(
            id = CpuProfile.DEFAULT_PROFILE_ID,
            name = "Stock Default",
            description = "Original device hardware defaults and stock governor.",
            isDefault = true,
            clusters = settings,
        )
    }

    /**
     * Avoids capturing extreme governors (`powersave` / `performance`) as Stock Default if the
     * app is reinstalled while a custom profile is still active on the device without rebooting.
     */
    private fun resolveStockGovernor(cluster: CpuCluster): String {
        if (cluster.currentGovernor != "powersave" && cluster.currentGovernor != "performance") {
            return cluster.currentGovernor
        }
        val preferredDynamic = listOf("uag", "walt", "schedutil", "schedhorizon", "interactive")
        return preferredDynamic.firstOrNull { it in cluster.availableGovernors }
            ?: cluster.currentGovernor
    }

    private fun createBatterySaverPreset(clusters: List<CpuCluster>): CpuProfile {
        val settings = clusters.map { c ->
            val freqs = c.availableFrequenciesKHz
            val cappedMax = when {
                freqs.size > 2 -> freqs[freqs.size / 2]
                c.hardwareMaxFreqKHz > c.hardwareMinFreqKHz ->
                    (c.hardwareMinFreqKHz + ((c.hardwareMaxFreqKHz - c.hardwareMinFreqKHz) * 65L) / 100L)
                else -> c.hardwareMinFreqKHz
            }
            val gov = when {
                "powersave" in c.availableGovernors -> "powersave"
                "conservative" in c.availableGovernors -> "conservative"
                else -> c.currentGovernor
            }
            ClusterSetting(
                policyId = c.policyId,
                governor = gov,
                minFreqKHz = c.hardwareMinFreqKHz,
                maxFreqKHz = cappedMax,
            )
        }
        return CpuProfile(
            id = CpuProfile.BATTERY_SAVER_ID,
            name = "Battery Saver",
            description = "Caps peak cluster frequencies to reduce heat and power draw.",
            isDefault = false,
            clusters = settings,
        )
    }

    private fun createPerformancePreset(clusters: List<CpuCluster>): CpuProfile {
        val settings = clusters.map { c ->
            val gov = when {
                "performance" in c.availableGovernors -> "performance"
                "walt" in c.availableGovernors -> "walt"
                "schedutil" in c.availableGovernors -> "schedutil"
                else -> c.currentGovernor
            }
            ClusterSetting(
                policyId = c.policyId,
                governor = gov,
                minFreqKHz = c.hardwareMinFreqKHz,
                maxFreqKHz = c.hardwareMaxFreqKHz,
            )
        }
        return CpuProfile(
            id = CpuProfile.PERFORMANCE_ID,
            name = "Performance",
            description = "Unlocks full hardware frequencies with responsive governor.",
            isDefault = false,
            clusters = settings,
        )
    }
}
