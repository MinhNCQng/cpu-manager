package com.cpu.manager.data.hardware

import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.SystemCpuState
import com.cpu.manager.domain.repository.HardwareRepository

class AndroidHardwareRepository(
    private val shell: ShellExecutor,
    private val reader: SysfsBatchReader = SysfsBatchReader(shell),
    private val applier: SafeCpuApplier = SafeCpuApplier(shell),
) : HardwareRepository {

    override suspend fun isRootGranted(): Boolean = shell.isRootGranted()

    override suspend fun refreshRootStatus(): Boolean {
        reader.invalidateThermalCache()
        return shell.refreshRootStatus()
    }

    override suspend fun readSystemState(activeProfileId: String?): SystemCpuState =
        reader.readSystemState(activeProfileId)

    override suspend fun applyProfile(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport = applier.apply(profile, currentClusters)
}
