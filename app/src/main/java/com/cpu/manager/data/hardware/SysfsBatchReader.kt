package com.cpu.manager.data.hardware

import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuCore
import com.cpu.manager.domain.model.SystemCpuState
import com.cpu.manager.domain.model.ThermalInfo
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Reads all CPU cluster, per-core, usage, and thermal sysfs nodes in a single batched
 * shell invocation per polling tick to minimize CPU/battery overhead.
 */
class SysfsBatchReader(
    private val shell: ShellExecutor,
    private val procStatParser: ProcStatParser = ProcStatParser(),
    private val batteryTempFallbackProvider: () -> Float? = { null },
) {
    private val readMutex = Mutex()

    @Volatile
    private var thermalSelection: ThermalZoneSelection? = null

    private val prevIdleMicros = mutableMapOf<Int, Long>()
    private val prevIdleNanos = mutableMapOf<Int, Long>()

    suspend fun readSystemState(activeProfileId: String?): SystemCpuState = readMutex.withLock {
        val isRoot = shell.isRootGranted()

        if (thermalSelection == null || thermalSelection?.isEmpty == true) {
            val discovered = discoverThermalZones(isRoot)
            if (!discovered.isEmpty) {
                thermalSelection = discovered
            }
        }
        val zones = thermalSelection ?: ThermalZoneSelection()

        val snapshot = readBatchedSnapshot(isRoot, zones)
        val clusters = parseClusters(snapshot.policyBlocks)
        val allCpuIds = (clusters.flatMap { it.cpuIds } + snapshot.coreBlocks.keys)
            .distinct()
            .sorted()
            .ifEmpty { (0 until Runtime.getRuntime().availableProcessors().coerceAtLeast(1)).toList() }

        val (overallFromStat, perCoreFromStat) = if (snapshot.procStatLines.isNotEmpty()) {
            procStatParser.parse(snapshot.procStatLines)
        } else {
            readCpuUsageFromIdleFallback(allCpuIds)
        }

        val cores = parseCores(clusters, snapshot.policyBlocks, snapshot.coreBlocks, perCoreFromStat)
        val effectiveOverall = when {
            overallFromStat > 0 -> overallFromStat
            cores.any { it.isOnline } -> cores.filter { it.isOnline }.map { it.usagePercent }.average().toInt()
            else -> 0
        }

        val sysfsBatteryTemp = ThermalZoneResolver.normalizeCelsius(snapshot.batteryTempRaw)
        val batteryTemp = sysfsBatteryTemp ?: batteryTempFallbackProvider()

        val thermal = ThermalInfo(
            cpuTempCelsius = ThermalZoneResolver.normalizeCelsius(snapshot.cpuTempRaw),
            cpuSensorName = zones.cpuZone?.type,
            batteryTempCelsius = batteryTemp,
            batterySensorName = if (sysfsBatteryTemp != null) zones.batteryZone?.type else "BatteryManager",
        )

        if (clusters.isEmpty() && cores.isEmpty()) {
            return@withLock buildFallbackState(effectiveOverall, activeProfileId, isRoot, thermal)
        }

        return@withLock SystemCpuState(
            overallUsagePercent = effectiveOverall.coerceIn(0, 100),
            thermal = thermal,
            clusters = clusters,
            cores = cores,
            activeProfileId = activeProfileId,
            isRootGranted = isRoot,
            isFallbackData = false,
            timestampMs = System.currentTimeMillis(),
        )
    }

    fun invalidateThermalCache() {
        thermalSelection = null
    }

    private suspend fun discoverThermalZones(isRoot: Boolean): ThermalZoneSelection {
        val script = """
            for z in /sys/class/thermal/thermal_zone*; do
              [ -d "${'$'}z" ] || continue
              t=""
              IFS= read -r t < "${'$'}z/type" 2>/dev/null
              case "${'$'}t" in
                *[cC][pP][uU]*|*[bB][aA][tT][tT]*|*[sS][oO][cC]*|*[tT][sS][eE][nN][sS]*|[bB][iI][gG]|[mM][iI][dD]|[lL][iI][tT][tT][lL][eE])
                  v=""
                  IFS= read -r v < "${'$'}z/temp" 2>/dev/null
                  echo "${'$'}z|${'$'}t|${'$'}v"
                  ;;
              esac
            done
        """.trimIndent()

        val result = shell.exec(script, asRoot = isRoot)
        val candidates = result.stdout.mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 3) return@mapNotNull null
            ThermalZoneResolver.ZoneCandidate(
                path = "${parts[0]}/temp",
                type = parts[1].trim(),
                rawTemp = parts[2].trim().toLongOrNull(),
            )
        }
        return ThermalZoneResolver.resolve(candidates)
    }

    private data class RawSnapshot(
        val procStatLines: List<String>,
        val policyBlocks: Map<Int, Map<String, String>>,
        val coreBlocks: Map<Int, Map<String, String>>,
        val cpuTempRaw: Long?,
        val batteryTempRaw: Long?,
    )

    private suspend fun readBatchedSnapshot(
        isRoot: Boolean,
        zones: ThermalZoneSelection,
    ): RawSnapshot {
        val cpuTempCmd = zones.cpuZone?.path?.let { "r1 '$it'; echo \"CPU_TEMP=${'$'}v\"" } ?: ""
        val batTempCmd = zones.batteryZone?.path?.let { "r1 '$it'; echo \"BAT_TEMP=${'$'}v\"" } ?: ""

        val script = """
            r1() { v=""; IFS= read -r v < "${'$'}1" 2>/dev/null; }
            echo "===STAT==="
            while IFS= read -r line; do
              case "${'$'}line" in
                cpu*) echo "${'$'}line" ;;
                *) break ;;
              esac
            done < /proc/stat 2>/dev/null
            echo "===POLICIES==="
            for p in /sys/devices/system/cpu/cpufreq/policy*; do
              [ -d "${'$'}p" ] || continue
              id=${'$'}{p##*policy}
              r1 "${'$'}p/related_cpus"; echo "P:${'$'}id:related=${'$'}v"
              r1 "${'$'}p/affected_cpus"; echo "P:${'$'}id:affected=${'$'}v"
              r1 "${'$'}p/scaling_governor"; echo "P:${'$'}id:gov=${'$'}v"
              r1 "${'$'}p/scaling_available_governors"; echo "P:${'$'}id:avail_gov=${'$'}v"
              r1 "${'$'}p/scaling_available_frequencies"; af="${'$'}v"
              if [ -z "${'$'}af" ] && [ -r "${'$'}p/stats/time_in_state" ]; then
                af=""
                while read -r f _; do af="${'$'}af ${'$'}f"; done < "${'$'}p/stats/time_in_state" 2>/dev/null
              fi
              echo "P:${'$'}id:avail_freq=${'$'}af"
              r1 "${'$'}p/scaling_min_freq"; echo "P:${'$'}id:min=${'$'}v"
              r1 "${'$'}p/scaling_max_freq"; echo "P:${'$'}id:max=${'$'}v"
              r1 "${'$'}p/cpuinfo_min_freq"; echo "P:${'$'}id:hw_min=${'$'}v"
              r1 "${'$'}p/cpuinfo_max_freq"; echo "P:${'$'}id:hw_max=${'$'}v"
              r1 "${'$'}p/scaling_cur_freq"
              [ -z "${'$'}v" ] && r1 "${'$'}p/cpuinfo_cur_freq"
              echo "P:${'$'}id:cur=${'$'}v"
            done
            echo "===CORES==="
            for c in /sys/devices/system/cpu/cpu[0-9]*; do
              [ -d "${'$'}c" ] || continue
              id=${'$'}{c##*cpu}
              r1 "${'$'}c/online"; echo "C:${'$'}id:online=${'$'}v"
              r1 "${'$'}c/cpufreq/scaling_cur_freq"
              [ -z "${'$'}v" ] && r1 "${'$'}c/cpufreq/cpuinfo_cur_freq"
              echo "C:${'$'}id:cur=${'$'}v"
            done
            echo "===THERMAL==="
            $cpuTempCmd
            $batTempCmd
        """.trimIndent()

        val result = shell.exec(script, asRoot = isRoot)

        val statLines = mutableListOf<String>()
        val policies = mutableMapOf<Int, MutableMap<String, String>>()
        val cores = mutableMapOf<Int, MutableMap<String, String>>()
        var cpuTempRaw: Long? = null
        var batTempRaw: Long? = null
        var section = ""

        for (rawLine in result.stdout) {
            val line = rawLine.trim()
            when (line) {
                "===STAT===" -> { section = "STAT"; continue }
                "===POLICIES===" -> { section = "POLICIES"; continue }
                "===CORES===" -> { section = "CORES"; continue }
                "===THERMAL===" -> { section = "THERMAL"; continue }
            }
            when (section) {
                "STAT" -> if (line.startsWith("cpu")) statLines.add(line)
                "POLICIES" -> if (line.startsWith("P:")) {
                    val firstColon = line.indexOf(':', 2)
                    val eq = line.indexOf('=', firstColon + 1)
                    if (firstColon > 2 && eq > firstColon) {
                        val id = line.substring(2, firstColon).toIntOrNull() ?: continue
                        val key = line.substring(firstColon + 1, eq)
                        val value = line.substring(eq + 1).trim()
                        policies.getOrPut(id) { mutableMapOf() }[key] = value
                    }
                }
                "CORES" -> if (line.startsWith("C:")) {
                    val firstColon = line.indexOf(':', 2)
                    val eq = line.indexOf('=', firstColon + 1)
                    if (firstColon > 2 && eq > firstColon) {
                        val id = line.substring(2, firstColon).toIntOrNull() ?: continue
                        val key = line.substring(firstColon + 1, eq)
                        val value = line.substring(eq + 1).trim()
                        cores.getOrPut(id) { mutableMapOf() }[key] = value
                    }
                }
                "THERMAL" -> {
                    when {
                        line.startsWith("CPU_TEMP=") -> cpuTempRaw = line.removePrefix("CPU_TEMP=").trim().toLongOrNull()
                        line.startsWith("BAT_TEMP=") -> batTempRaw = line.removePrefix("BAT_TEMP=").trim().toLongOrNull()
                    }
                }
            }
        }

        return RawSnapshot(
            procStatLines = statLines,
            policyBlocks = policies,
            coreBlocks = cores,
            cpuTempRaw = cpuTempRaw,
            batteryTempRaw = batTempRaw,
        )
    }

    private fun parseClusters(policyBlocks: Map<Int, Map<String, String>>): List<CpuCluster> {
        val rawList = policyBlocks.entries
            .sortedBy { it.key }
            .map { (policyId, map) ->
                // Prefer related_cpus over affected_cpus so offline cores remain mapped to their policy
                val cpusStr = map["related"].takeUnless { it.isNullOrBlank() }
                    ?: map["affected"].takeUnless { it.isNullOrBlank() }
                    ?: policyId.toString()
                val cpuIds = cpusStr.split(WHITESPACE).mapNotNull { it.toIntOrNull() }.sorted()

                val availGovs = (map["avail_gov"] ?: "")
                    .split(WHITESPACE)
                    .filter { it.isNotBlank() }
                    .ifEmpty { listOf("schedutil", "powersave", "performance") }

                val curGov = map["gov"].takeUnless { it.isNullOrBlank() } ?: availGovs.first()

                val rawAvailFreqs = (map["avail_freq"] ?: "")
                    .split(WHITESPACE)
                    .mapNotNull { it.toLongOrNull() }

                val curMin = map["min"]?.toLongOrNull() ?: rawAvailFreqs.minOrNull() ?: 300_000L
                val curMax = map["max"]?.toLongOrNull() ?: rawAvailFreqs.maxOrNull() ?: 1_800_000L
                val hwMin = map["hw_min"]?.toLongOrNull() ?: curMin
                val hwMax = map["hw_max"]?.toLongOrNull() ?: curMax

                // Include hwMin & hwMax (e.g. boost frequencies not listed in scaling_available_frequencies)
                val mergedFreqs = (rawAvailFreqs + listOf(hwMin, hwMax, curMin, curMax))
                    .filter { it > 0L }
                    .distinct()
                    .sorted()

                CpuCluster(
                    policyId = policyId,
                    name = "",
                    cpuIds = cpuIds,
                    currentGovernor = curGov,
                    availableGovernors = availGovs,
                    availableFrequenciesKHz = mergedFreqs,
                    currentMinFreqKHz = curMin,
                    currentMaxFreqKHz = curMax,
                    hardwareMinFreqKHz = hwMin,
                    hardwareMaxFreqKHz = hwMax,
                )
            }

        val sortedByPeak = rawList.sortedBy { it.hardwareMaxFreqKHz }
        val namesByPolicy = mutableMapOf<Int, String>()
        sortedByPeak.forEachIndexed { idx, cluster ->
            val role = when {
                sortedByPeak.size == 1 -> "CPU Cluster"
                idx == 0 -> "Efficiency"
                idx == sortedByPeak.lastIndex -> "Prime"
                else -> "Performance ${if (sortedByPeak.size > 3) idx else ""}".trim()
            }
            namesByPolicy[cluster.policyId] = "$role (Policy ${cluster.policyId})"
        }

        return rawList.map { it.copy(name = namesByPolicy[it.policyId] ?: "Policy ${it.policyId}") }
    }

    private fun parseCores(
        clusters: List<CpuCluster>,
        policyBlocks: Map<Int, Map<String, String>>,
        coreBlocks: Map<Int, Map<String, String>>,
        coreUsages: Map<Int, Int>,
    ): List<CpuCore> {
        val cpuToCluster = mutableMapOf<Int, CpuCluster>()
        for (cluster in clusters) {
            for (cpuId in cluster.cpuIds) {
                cpuToCluster[cpuId] = cluster
            }
        }
        val allCpuIds = (cpuToCluster.keys + coreBlocks.keys).distinct().sorted()
        return allCpuIds.map { cpuId ->
            val cluster = cpuToCluster[cpuId]
            val block = coreBlocks[cpuId].orEmpty()
            val onlineStr = block["online"]
            val isOnline = when {
                cpuId == 0 && onlineStr.isNullOrBlank() -> true
                onlineStr.isNullOrBlank() -> true
                else -> onlineStr.trim() == "1"
            }
            val policyCurFreq = cluster?.let { policyBlocks[it.policyId]?.get("cur")?.toLongOrNull() }
            val curFreq = block["cur"]?.toLongOrNull()
                ?: policyCurFreq
                ?: cluster?.currentMinFreqKHz
                ?: 0L
            val usage = coreUsages[cpuId] ?: 0
            CpuCore(
                cpuId = cpuId,
                policyId = cluster?.policyId ?: 0,
                currentFreqKHz = if (isOnline) curFreq else 0L,
                minFreqKHz = cluster?.currentMinFreqKHz ?: 0L,
                maxFreqKHz = cluster?.currentMaxFreqKHz ?: 0L,
                usagePercent = if (isOnline) usage.coerceIn(0, 100) else 0,
                isOnline = isOnline,
            )
        }
    }

    private fun readCpuUsageFromIdleFallback(cpuIds: List<Int>): Pair<Int, Map<Int, Int>> {
        val nowNanos = System.nanoTime()
        val usages = mutableMapOf<Int, Int>()
        for (cpuId in cpuIds) {
            val idleDir = File("/sys/devices/system/cpu/cpu$cpuId/cpuidle")
            val states = idleDir.listFiles { _, name -> name.startsWith("state") } ?: continue
            var totalIdleUs = 0L
            for (state in states) {
                val timeText = runCatching { File(state, "time").readText().trim() }.getOrNull()
                totalIdleUs += timeText?.toLongOrNull() ?: 0L
            }
            val prevIdle = prevIdleMicros[cpuId]
            val prevTime = prevIdleNanos[cpuId]
            if (prevIdle != null && prevTime != null) {
                val wallUs = (nowNanos - prevTime) / 1_000L
                val deltaIdleUs = (totalIdleUs - prevIdle).coerceAtLeast(0L)
                if (wallUs > 0L) {
                    val busyPct = (((wallUs - deltaIdleUs).coerceAtLeast(0L) * 100L) / wallUs)
                        .toInt()
                        .coerceIn(0, 100)
                    usages[cpuId] = busyPct
                }
            }
            prevIdleMicros[cpuId] = totalIdleUs
            prevIdleNanos[cpuId] = nowNanos
        }
        val overall = if (usages.isNotEmpty()) usages.values.average().toInt().coerceIn(0, 100) else 0
        return overall to usages
    }

    private fun buildFallbackState(
        overallUsage: Int,
        activeProfileId: String?,
        isRoot: Boolean,
        thermal: ThermalInfo,
    ): SystemCpuState {
        val clusters = listOf(
            CpuCluster(
                policyId = 0,
                name = "Efficiency (Policy 0)",
                cpuIds = listOf(0, 1, 2, 3),
                currentGovernor = "schedutil",
                availableGovernors = listOf("schedutil", "powersave", "performance"),
                availableFrequenciesKHz = listOf(300_000L, 672_000L, 1_209_600L, 1_804_800L),
                currentMinFreqKHz = 300_000L,
                currentMaxFreqKHz = 1_804_800L,
                hardwareMinFreqKHz = 300_000L,
                hardwareMaxFreqKHz = 1_804_800L,
            ),
            CpuCluster(
                policyId = 4,
                name = "Prime (Policy 4)",
                cpuIds = listOf(4, 5, 6, 7),
                currentGovernor = "schedutil",
                availableGovernors = listOf("schedutil", "powersave", "performance"),
                availableFrequenciesKHz = listOf(710_400L, 1_420_800L, 2_188_800L, 2_841_600L),
                currentMinFreqKHz = 710_400L,
                currentMaxFreqKHz = 2_841_600L,
                hardwareMinFreqKHz = 710_400L,
                hardwareMaxFreqKHz = 2_841_600L,
            ),
        )
        val cores = clusters.flatMap { c ->
            c.cpuIds.map { id ->
                CpuCore(
                    cpuId = id,
                    policyId = c.policyId,
                    currentFreqKHz = c.currentMinFreqKHz,
                    minFreqKHz = c.currentMinFreqKHz,
                    maxFreqKHz = c.currentMaxFreqKHz,
                    usagePercent = 15,
                    isOnline = true,
                )
            }
        }
        return SystemCpuState(
            overallUsagePercent = if (overallUsage > 0) overallUsage else 15,
            thermal = thermal,
            clusters = clusters,
            cores = cores,
            activeProfileId = activeProfileId,
            isRootGranted = isRoot,
            isFallbackData = true,
            timestampMs = System.currentTimeMillis(),
        )
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")
    }
}
