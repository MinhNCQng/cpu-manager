package com.cpu.manager

import com.cpu.manager.data.persistence.JsonAppRuleRepository
import com.cpu.manager.domain.model.AppRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonAppRuleRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `saves, updates, and deletes app rules`() = runTest {
        val repo = JsonAppRuleRepository(tempFolder.root)

        assertTrue(repo.getRules().isEmpty())
        assertNull(repo.getRule("com.game"))

        assertTrue(repo.saveRule(AppRule("com.game", "Game", "profile_perf")))
        assertTrue(repo.saveRule(AppRule("com.video", "Video", "profile_battery")))
        assertEquals(2, repo.getRules().size)
        assertEquals("profile_perf", repo.getRule("com.game")?.profileId)

        assertTrue(repo.saveRule(AppRule("com.game", "Game", "profile_battery")))
        assertEquals(2, repo.getRules().size)
        assertEquals("profile_battery", repo.getRule("com.game")?.profileId)

        assertTrue(repo.deleteRule("com.game"))
        assertFalse(repo.deleteRule("com.game"))
        assertEquals(1, repo.getRules().size)

        val reloaded = JsonAppRuleRepository(tempFolder.root)
        assertEquals(listOf("com.video"), reloaded.getRules().map { it.packageName })
    }

    @Test
    fun `deletes rules referencing a removed profile`() = runTest {
        val repo = JsonAppRuleRepository(tempFolder.root)
        repo.saveRule(AppRule("com.game", "Game", "profile_perf"))
        repo.saveRule(AppRule("com.video", "Video", "profile_battery"))
        repo.saveRule(AppRule("com.chat", "Chat", "profile_perf"))

        assertTrue(repo.deleteRulesForProfile("profile_perf"))
        val remaining = repo.getRules()
        assertEquals(1, remaining.size)
        assertEquals("com.video", remaining[0].packageName)
        assertFalse(repo.deleteRulesForProfile("profile_perf"))
    }

    @Test
    fun `caches rules in memory with coherent writes`() = runTest {
        val repo = JsonAppRuleRepository(tempFolder.root)
        assertTrue(repo.saveRule(AppRule("com.first", "First", "profile_one")))
        val rulesFile = java.io.File(tempFolder.root, "app_rules.json")
        assertTrue(rulesFile.delete())
        assertEquals(listOf("com.first"), repo.getRules().map { it.packageName })

        assertTrue(repo.saveRule(AppRule("com.second", "Second", "profile_two")))
        assertEquals(2, repo.getRules().size)
        assertTrue(repo.deleteRule("com.first"))
        assertEquals(listOf("com.second"), repo.getRules().map { it.packageName })
    }

    @Test
    fun `corrupt rules file falls back to empty list`() = runTest {
        val file = java.io.File(tempFolder.root, "app_rules.json")
        file.writeText("{not valid json")
        val repo = JsonAppRuleRepository(tempFolder.root)
        assertTrue(repo.getRules().isEmpty())
    }
}
