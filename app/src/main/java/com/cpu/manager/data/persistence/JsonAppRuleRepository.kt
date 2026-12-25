package com.cpu.manager.data.persistence

import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.repository.AppRuleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

class JsonAppRuleRepository(
    private val storageDir: File,
) : AppRuleRepository {

    private val mutex = Mutex()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val rulesFile: File get() = File(storageDir, "app_rules.json")

    override suspend fun getRules(): List<AppRule> = withContext(Dispatchers.IO) {
        mutex.withLock { readRulesUnsafe() }
    }

    override suspend fun getRule(packageName: String): AppRule? = withContext(Dispatchers.IO) {
        mutex.withLock { readRulesUnsafe().firstOrNull { it.packageName == packageName } }
    }

    override suspend fun saveRule(rule: AppRule): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readRulesUnsafe().toMutableList()
            val idx = current.indexOfFirst { it.packageName == rule.packageName }
            val stamped = rule.copy(updatedAtMs = System.currentTimeMillis())
            if (idx >= 0) {
                current[idx] = stamped
            } else {
                current.add(stamped)
            }
            writeRulesAtomicUnsafe(current)
        }
    }

    override suspend fun deleteRule(packageName: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readRulesUnsafe()
            val remaining = current.filterNot { it.packageName == packageName }
            if (remaining.size == current.size) return@withLock false
            writeRulesAtomicUnsafe(remaining)
        }
    }

    override suspend fun deleteRulesForProfile(profileId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readRulesUnsafe()
            val remaining = current.filterNot { it.profileId == profileId }
            if (remaining.size == current.size) return@withLock false
            writeRulesAtomicUnsafe(remaining)
        }
    }

    private fun readRulesUnsafe(): List<AppRule> {
        if (!rulesFile.exists()) return emptyList()
        return runCatching {
            val raw = rulesFile.readText()
            if (raw.isBlank()) emptyList() else json.decodeFromString<List<AppRule>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun writeRulesAtomicUnsafe(rules: List<AppRule>): Boolean {
        return runCatching {
            if (!storageDir.exists()) storageDir.mkdirs()
            val tmp = File(storageDir, "app_rules.json.tmp")
            tmp.writeText(json.encodeToString(rules))
            if (!tmp.renameTo(rulesFile)) {
                rulesFile.writeText(tmp.readText())
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }
}
