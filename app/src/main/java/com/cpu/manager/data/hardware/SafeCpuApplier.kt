package com.cpu.manager.data.hardware

import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.domain.model.ApplyItemResult
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.ApplyStatus
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import kotlinx.coroutines.delay

/**
 * Applies a sanitized [CpuProfile] to Linux cpufreq sysfs safely:
 * - Brings cores online BEFORE configuring their cluster policies.
 * - Handles `scaling_min_freq` / `scaling_max_freq` write ordering safely without clobbering
 *   the sibling frequency (raising: max then min; lowering: min then max; single-bound updates
 *   widen the opposite bound only if needed).
 * - Preserves group-write permissions (664) if chmod fallback is ever required.
 * - Runs each sysfs write independently (no `&&` chain abort) and performs immediate
 *   read-back verification so PowerHAL/thermal overrides are transparently reported.
 */
class SafeCpuApplier(
    private val shell: ShellExecutor,
    private val settleDelayMs: Long = 350L,
) {
    data class WriteOperation(
        val id: String,
        val label: String,
        val path: String,
        val value: String,
        val preCommand: String? = null,
    )

    fun buildOperations(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): List<WriteOperation> {
        val ops = mutableListOf<WriteOperation>()
        val clusterMap = currentClusters.associateBy { it.policyId }

        // 1. Bring cores ONLINE first so their cpufreq policy nodes are writable
        profile.coreOnlineStates.entries
            .filter { (cpuId, online) -> cpuId > 0 && online }
            .sortedBy { it.key }
            .forEach { (cpuId, _) ->
                ops.add(
                    WriteOperation(
                        id = "cpu_${cpuId}_online",
                        label = "CPU $cpuId online",
                        path = "/sys/devices/system/cpu/cpu$cpuId/online",
                        value = "1",
                    ),
                )
            }

        // 2. Configure each cluster's governor, min freq, and max freq
        profile.clusters.sortedBy { it.policyId }.forEach { setting ->
            val policyPath = "/sys/devices/system/cpu/cpufreq/policy${setting.policyId}"
            val hw = clusterMap[setting.policyId]

            if (setting.governor.isNotBlank()) {
                ops.add(
                    WriteOperation(
                        id = "p${setting.policyId}_gov",
                        label = "Policy ${setting.policyId} governor",
                        path = "$policyPath/scaling_governor",
                        value = setting.governor,
                    ),
                )
            }

            // If user explicitly chose `userspace` governor, also set `scaling_setspeed`
            if (setting.governor == "userspace" && setting.maxFreqKHz > 0L) {
                ops.add(
                    WriteOperation(
                        id = "p${setting.policyId}_setspeed",
                        label = "Policy ${setting.policyId} setspeed",
                        path = "$policyPath/scaling_setspeed",
                        value = setting.maxFreqKHz.toString(),
                    ),
                )
            }

            val hasMin = setting.minFreqKHz > 0L
            val hasMax = setting.maxFreqKHz > 0L
            val currentMin = hw?.currentMinFreqKHz ?: 0L
            val currentMax = hw?.currentMaxFreqKHz ?: Long.MAX_VALUE
            val hwMin = hw?.hardwareMinFreqKHz
            val hwMax = hw?.hardwareMaxFreqKHz

            when {
                hasMin && hasMax -> {
                    // If new min exceeds current max, raise max FIRST, then write min.
                    // Otherwise write min FIRST, then max — never clobbering the value just written.
                    val writeMaxFirst = setting.minFreqKHz > currentMax
                    val minOp = WriteOperation(
                        id = "p${setting.policyId}_min",
                        label = "Policy ${setting.policyId} min freq",
                        path = "$policyPath/scaling_min_freq",
                        value = setting.minFreqKHz.toString(),
                    )
                    val maxOp = WriteOperation(
                        id = "p${setting.policyId}_max",
                        label = "Policy ${setting.policyId} max freq",
                        path = "$policyPath/scaling_max_freq",
                        value = setting.maxFreqKHz.toString(),
                    )
                    if (writeMaxFirst) {
                        ops.add(maxOp)
                        ops.add(minOp)
                    } else {
                        ops.add(minOp)
                        ops.add(maxOp)
                    }
                }
                hasMin -> {
                    ops.add(
                        WriteOperation(
                            id = "p${setting.policyId}_min",
                            label = "Policy ${setting.policyId} min freq",
                            path = "$policyPath/scaling_min_freq",
                            value = setting.minFreqKHz.toString(),
                            preCommand = if (hwMax != null && setting.minFreqKHz > currentMax) {
                                "printf '%s\\n' '$hwMax' > '$policyPath/scaling_max_freq' 2>/dev/null"
                            } else null,
                        ),
                    )
                }
                hasMax -> {
                    ops.add(
                        WriteOperation(
                            id = "p${setting.policyId}_max",
                            label = "Policy ${setting.policyId} max freq",
                            path = "$policyPath/scaling_max_freq",
                            value = setting.maxFreqKHz.toString(),
                            preCommand = if (hwMin != null && setting.maxFreqKHz < currentMin) {
                                "printf '%s\\n' '$hwMin' > '$policyPath/scaling_min_freq' 2>/dev/null"
                            } else null,
                        ),
                    )
                }
            }
        }

        // 3. Take cores OFFLINE last (never cpu0)
        profile.coreOnlineStates.entries
            .filter { (cpuId, online) -> cpuId > 0 && !online }
            .sortedBy { it.key }
            .forEach { (cpuId, _) ->
                ops.add(
                    WriteOperation(
                        id = "cpu_${cpuId}_online",
                        label = "CPU $cpuId offline",
                        path = "/sys/devices/system/cpu/cpu$cpuId/online",
                        value = "0",
                    ),
                )
            }

        return ops
    }

    suspend fun apply(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport {
        val isRoot = shell.isRootGranted()
        if (!isRoot) {
            return ApplyReport(
                profileName = profile.name,
                items = emptyList(),
                rootGranted = false,
            )
        }

        val operations = buildOperations(profile, currentClusters)
        if (operations.isEmpty()) {
            return ApplyReport(
                profileName = profile.name,
                items = listOf(
                    ApplyItemResult(
                        target = "Profile",
                        requestedValue = "No changes",
                        status = ApplyStatus.SKIPPED,
                        message = "Profile has no cluster or core settings",
                    ),
                ),
                rootGranted = true,
            )
        }

        // Execute all operations independently in one root shell round-trip and read back actual values.
        // Only attempt `chmod 664` if the initial write fails (preserves group-write on system:system nodes).
        val script = buildString {
            for (op in operations) {
                if (op.preCommand != null) {
                    appendLine(op.preCommand)
                }
                appendLine("printf '%s\\n' '${op.value}' > '${op.path}' 2>/dev/null; rc=${'$'}?")
                appendLine("if [ \"${'$'}rc\" -ne 0 ]; then chmod 664 '${op.path}' 2>/dev/null; printf '%s\\n' '${op.value}' > '${op.path}' 2>/dev/null; rc=${'$'}?; fi")
                appendLine("actual=\"\"; IFS= read -r actual < '${op.path}' 2>/dev/null")
                appendLine("echo \"RES|${op.id}|${'$'}rc|${'$'}actual\"")
            }
        }

        val result = shell.exec(script, asRoot = true)
        val parsed = mutableMapOf<String, Pair<Int, String>>()
        for (line in result.stdout) {
            if (!line.startsWith("RES|")) continue
            val parts = line.split('|', limit = 4)
            if (parts.size == 4) {
                val id = parts[1]
                val rc = parts[2].toIntOrNull() ?: -1
                val actual = parts[3].trim()
                parsed[id] = rc to actual
            }
        }

        // If any write succeeded (rc == 0) but read-back differed (e.g. transient Touch Boost
        // triggered when the user tapped the UI button), wait briefly and re-verify once.
        val transientMismatches = operations.filter { op ->
            val outcome = parsed[op.id]
            outcome != null && outcome.first == 0 && outcome.second != op.value
        }
        if (transientMismatches.isNotEmpty() && settleDelayMs > 0L) {
            delay(settleDelayMs)
            val recheckScript = buildString {
                for (op in transientMismatches) {
                    appendLine("actual=\"\"; IFS= read -r actual < '${op.path}' 2>/dev/null")
                    appendLine("echo \"CHK|${op.id}|${'$'}actual\"")
                }
            }
            val recheck = shell.exec(recheckScript, asRoot = true)
            for (line in recheck.stdout) {
                if (!line.startsWith("CHK|")) continue
                val parts = line.split('|', limit = 3)
                if (parts.size == 3) {
                    val id = parts[1]
                    val actual = parts[2].trim()
                    val prev = parsed[id]
                    if (prev != null) {
                        parsed[id] = prev.first to actual
                    }
                }
            }
        }

        val items = operations.map { op ->
            val outcome = parsed[op.id]
            if (outcome == null) {
                ApplyItemResult(
                    target = op.label,
                    requestedValue = op.value,
                    actualValue = null,
                    status = ApplyStatus.FAILED,
                    message = "No response from shell",
                )
            } else {
                val (rc, actual) = outcome
                when {
                    rc != 0 -> ApplyItemResult(
                        target = op.label,
                        requestedValue = op.value,
                        actualValue = actual.ifBlank { null },
                        status = ApplyStatus.FAILED,
                        message = "Kernel/sysfs write failed (exit $rc)",
                    )
                    actual == op.value -> ApplyItemResult(
                        target = op.label,
                        requestedValue = op.value,
                        actualValue = actual,
                        status = ApplyStatus.APPLIED,
                    )
                    else -> ApplyItemResult(
                        target = op.label,
                        requestedValue = op.value,
                        actualValue = actual.ifBlank { null },
                        status = ApplyStatus.OVERRIDDEN_BY_SYSTEM,
                        message = "System/PowerHAL adjusted value to $actual",
                    )
                }
            }
        }

        return ApplyReport(
            profileName = profile.name,
            items = items,
            rootGranted = true,
        )
    }
}
