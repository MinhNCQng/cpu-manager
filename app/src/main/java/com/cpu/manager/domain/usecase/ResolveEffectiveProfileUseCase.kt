package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.EffectiveProfile

class ResolveEffectiveProfileUseCase {

    fun resolve(
        foregroundPackage: String?,
        rules: List<AppRule>,
        profiles: List<CpuProfile>,
        globalActiveProfileId: String?,
        perAppEnabled: Boolean,
    ): EffectiveProfile? {
        val global = profiles.firstOrNull { it.id == globalActiveProfileId }
            ?: profiles.firstOrNull { it.id == CpuProfile.DEFAULT_PROFILE_ID }
            ?: profiles.firstOrNull { it.isDefault }

        if (perAppEnabled && foregroundPackage != null) {
            val rule = rules.firstOrNull { it.packageName == foregroundPackage }
            val override = rule?.let { r -> profiles.firstOrNull { it.id == r.profileId } }
            if (override != null) {
                return EffectiveProfile(profile = override, appPackage = foregroundPackage)
            }
        }

        return global?.let { EffectiveProfile(profile = it, appPackage = null) }
    }
}
