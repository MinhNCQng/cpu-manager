package com.cpu.manager.data.hardware

import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile

/**
 * Applies a sanitized [CpuProfile] to Linux cpufreq sysfs safely:
 * - Handles `scaling_min_freq` / `scaling_max_freq` write ordering so the kernel never
 *   rejects a bound because the sibling bound is still on the wrong side.
 * - Runs each sysfs write independently (no `&&` chain abort) and reports write failures
 *   from the shell exit codes.
 */
class SafeCpuApplier(
    private val shell: ShellExecutor,
) {
    data class WriteOperation(
        val path: String,
        val value: String,
    )

    fun buildOperations(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): List<WriteOperation> {
        val clusterMap = currentClusters.associateBy { it.policyId }
        val ops = mutableListOf<WriteOperation>()

        profile.clusters.sortedBy { it.policyId }.forEach { setting ->
            val policyPath = "/sys/devices/system/cpu/cpufreq/policy${setting.policyId}"
            val hw = clusterMap[setting.policyId]

            if (setting.governor.isNotBlank()) {
                ops.add(WriteOperation("$policyPath/scaling_governor", setting.governor))
            }

            val minOp = WriteOperation("$policyPath/scaling_min_freq", setting.minFreqKHz.toString())
            val maxOp = WriteOperation("$policyPath/scaling_max_freq", setting.maxFreqKHz.toString())
            val currentMax = hw?.currentMaxFreqKHz ?: 0L

            when {
                setting.minFreqKHz > 0L && setting.maxFreqKHz > 0L -> {
                    // If new min exceeds current max, raise max FIRST, then write min.
                    // Otherwise write min FIRST, then max — never clobbering the value just written.
                    if (setting.minFreqKHz > currentMax) {
                        ops.add(maxOp)
                        ops.add(minOp)
                    } else {
                        ops.add(minOp)
                        ops.add(maxOp)
                    }
                }
                setting.minFreqKHz > 0L -> ops.add(minOp)
                setting.maxFreqKHz > 0L -> ops.add(maxOp)
            }
        }

        return ops
    }

    suspend fun apply(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport {
        if (!shell.isRootGranted()) {
            return ApplyReport(rootGranted = false)
        }

        val operations = buildOperations(profile, currentClusters)
        if (operations.isEmpty()) {
            return ApplyReport(rootGranted = true)
        }

        val script = buildString {
            for (op in operations) {
                appendLine("printf '%s\\n' '${op.value}' > '${op.path}' 2>/dev/null; echo \"R|${'$'}?\"")
            }
        }

        val result = shell.exec(script, asRoot = true)
        val exitCodes = result.stdout
            .filter { it.startsWith("R|") }
            .mapNotNull { it.removePrefix("R|").trim().toIntOrNull() }
        val failed = operations.size - exitCodes.take(operations.size).count { it == 0 }

        return ApplyReport(
            rootGranted = true,
            appliedCount = operations.size - failed,
            failedCount = failed,
        )
    }
}
