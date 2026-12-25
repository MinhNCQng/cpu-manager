package com.cpu.manager

import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.usecase.ResolveEffectiveProfileUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolveEffectiveProfileUseCaseTest {

    private val useCase = ResolveEffectiveProfileUseCase()
    private val global = CpuProfile(id = "global", name = "Global")
    private val gaming = CpuProfile(id = "gaming", name = "Gaming")
    private val profiles = listOf(global, gaming)
    private val rules = listOf(AppRule("com.game", "Game", "gaming"))

    @Test
    fun `per-app rule overrides global when enabled`() {
        val result = useCase.resolve(
            foregroundPackage = "com.game",
            rules = rules,
            profiles = profiles,
            globalActiveProfileId = "global",
            perAppEnabled = true,
        )
        assertEquals("gaming", result?.profile?.id)
        assertEquals("com.game", result?.appPackage)
    }

    @Test
    fun `feature disabled ignores rules`() {
        val result = useCase.resolve(
            foregroundPackage = "com.game",
            rules = rules,
            profiles = profiles,
            globalActiveProfileId = "global",
            perAppEnabled = false,
        )
        assertEquals("global", result?.profile?.id)
        assertNull(result?.appPackage)
    }

    @Test
    fun `falls back to global when foreground has no rule`() {
        val result = useCase.resolve(
            foregroundPackage = "com.other",
            rules = rules,
            profiles = profiles,
            globalActiveProfileId = "global",
            perAppEnabled = true,
        )
        assertEquals("global", result?.profile?.id)
        assertNull(result?.appPackage)
    }

    @Test
    fun `falls back to global when rule points at missing profile`() {
        val result = useCase.resolve(
            foregroundPackage = "com.game",
            rules = listOf(AppRule("com.game", "Game", "deleted_profile")),
            profiles = profiles,
            globalActiveProfileId = "global",
            perAppEnabled = true,
        )
        assertEquals("global", result?.profile?.id)
        assertNull(result?.appPackage)
    }

    @Test
    fun `uses default profile when global id is missing`() {
        val defaultProfile = CpuProfile(
            id = CpuProfile.DEFAULT_PROFILE_ID,
            name = "Stock",
            isDefault = true,
        )
        val result = useCase.resolve(
            foregroundPackage = null,
            rules = emptyList(),
            profiles = listOf(defaultProfile, gaming),
            globalActiveProfileId = "missing",
            perAppEnabled = true,
        )
        assertEquals(CpuProfile.DEFAULT_PROFILE_ID, result?.profile?.id)
    }

    @Test
    fun `returns null when there are no profiles`() {
        val result = useCase.resolve(
            foregroundPackage = "com.game",
            rules = rules,
            profiles = emptyList(),
            globalActiveProfileId = "global",
            perAppEnabled = true,
        )
        assertNull(result)
    }

}
