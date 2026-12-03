package com.cpu.manager.data.hardware

data class CpuTimes(
    val idle: Long,
    val total: Long,
)

class ProcStatParser {
    private var previousOverall: CpuTimes? = null
    private val previousPerCore = mutableMapOf<Int, CpuTimes>()

    @Synchronized
    fun parse(lines: List<String>): Pair<Int, Map<Int, Int>> {
        var overallUsage = 0
        val coreUsages = mutableMapOf<Int, Int>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (!line.startsWith("cpu")) continue
            val parts = line.split(WHITESPACE_REGEX)
            if (parts.size < 5) continue

            val label = parts[0]
            val user = parts.getOrNull(1)?.toLongOrNull() ?: continue
            val nice = parts.getOrNull(2)?.toLongOrNull() ?: 0L
            val system = parts.getOrNull(3)?.toLongOrNull() ?: 0L
            val idle = parts.getOrNull(4)?.toLongOrNull() ?: 0L
            val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
            val irq = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            val softirq = parts.getOrNull(7)?.toLongOrNull() ?: 0L
            val steal = parts.getOrNull(8)?.toLongOrNull() ?: 0L

            val idleAll = idle + iowait
            val total = user + nice + system + idleAll + irq + softirq + steal
            val current = CpuTimes(idle = idleAll, total = total)

            if (label == "cpu") {
                overallUsage = computeDeltaPercent(previousOverall, current)
                previousOverall = current
            } else {
                val cpuId = label.removePrefix("cpu").toIntOrNull() ?: continue
                coreUsages[cpuId] = computeDeltaPercent(previousPerCore[cpuId], current)
                previousPerCore[cpuId] = current
            }
        }

        return overallUsage to coreUsages
    }

    @Synchronized
    fun reset() {
        previousOverall = null
        previousPerCore.clear()
    }

    private fun computeDeltaPercent(prev: CpuTimes?, curr: CpuTimes): Int {
        if (prev == null) return 0
        val totalDelta = curr.total - prev.total
        val idleDelta = curr.idle - prev.idle
        if (totalDelta <= 0L) return 0
        val busyDelta = (totalDelta - idleDelta).coerceAtLeast(0L)
        return ((busyDelta * 100L) / totalDelta).toInt().coerceIn(0, 100)
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
