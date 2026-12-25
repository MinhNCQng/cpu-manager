package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ApplyProfileUseCase(
    private val hardwareRepository: HardwareRepository,
    private val profileRepository: ProfileRepository,
    private val validateProfileUseCase: ValidateProfileUseCase = ValidateProfileUseCase(),
) {
    private val applyMutex = Mutex()

    suspend operator fun invoke(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
        markActive: Boolean = true,
    ): ApplyReport = applyMutex.withLock {
        val sanitized = validateProfileUseCase.sanitize(profile, currentClusters)
        val report = hardwareRepository.applyProfile(sanitized, currentClusters)
        if (markActive && report.rootGranted && report.hasAnySuccess) {
            profileRepository.setActiveProfileId(profile.id)
        }
        report
    }
}
