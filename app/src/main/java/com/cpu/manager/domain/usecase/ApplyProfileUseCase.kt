package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.repository.HardwareRepository
import com.cpu.manager.domain.repository.ProfileRepository

class ApplyProfileUseCase(
    private val hardwareRepository: HardwareRepository,
    private val profileRepository: ProfileRepository,
    private val validateProfileUseCase: ValidateProfileUseCase = ValidateProfileUseCase(),
) {
    suspend operator fun invoke(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport {
        val sanitized = validateProfileUseCase.sanitize(profile, currentClusters)
        val report = hardwareRepository.applyProfile(sanitized, currentClusters)
        if (report.rootGranted && report.hasAnySuccess) {
            profileRepository.setActiveProfileId(profile.id)
        }
        return report
    }
}
