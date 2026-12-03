package com.cpu.manager.data.hardware

data class ResolvedThermalZone(
    val path: String,
    val type: String,
)

data class ThermalZoneSelection(
    val cpuZone: ResolvedThermalZone? = null,
    val batteryZone: ResolvedThermalZone? = null,
) {
    val isEmpty: Boolean get() = cpuZone == null && batteryZone == null
}

/**
 * Resolves the most accurate CPU and Battery thermal zones from `/sys/class/thermal/thermal_zone*`
 * across Qualcomm Snapdragon, MediaTek Dimensity/Helio, Samsung Exynos, and Google Tensor SoCs.
 */
object ThermalZoneResolver {

    data class ZoneCandidate(
        val path: String,
        val type: String,
        val rawTemp: Long?,
    )

    fun resolve(candidates: List<ZoneCandidate>): ThermalZoneSelection {
        val valid = candidates.filter { candidate ->
            val celsius = normalizeCelsius(candidate.rawTemp)
            celsius != null && celsius in 5f..125f
        }

        val cpuZone = valid
            .mapNotNull { candidate ->
                val score = scoreCpuSensor(candidate.type.lowercase())
                if (score > 0) candidate to score else null
            }
            .maxByOrNull { it.second }
            ?.first
            ?.let { ResolvedThermalZone(path = it.path, type = it.type) }

        val batteryZone = valid
            .mapNotNull { candidate ->
                val score = scoreBatterySensor(candidate.type.lowercase())
                if (score > 0) candidate to score else null
            }
            .maxByOrNull { it.second }
            ?.first
            ?.let { ResolvedThermalZone(path = it.path, type = it.type) }

        return ThermalZoneSelection(
            cpuZone = cpuZone,
            batteryZone = batteryZone,
        )
    }

    fun normalizeCelsius(raw: Long?): Float? {
        if (raw == null) return null
        val abs = kotlin.math.abs(raw)
        val celsius = when {
            abs >= 1000L -> raw / 1000f
            abs >= 150L -> raw / 10f
            else -> raw.toFloat()
        }
        return if (celsius in -20f..150f) celsius else null
    }

    private fun scoreCpuSensor(type: String): Int = when {
        // Qualcomm Snapdragon
        type == "cpuss-0" || type == "cpuss_0" -> 100
        type.startsWith("cpuss") -> 95
        type.startsWith("cpu-0-0") || type.startsWith("cpu0") -> 90
        // MediaTek
        type == "mtktscpu" || type == "soc_max" -> 95
        // Samsung Exynos / Google Tensor
        type == "big" || type == "mid" || type == "little" -> 92
        type == "soc_therm" || type == "soc_thermal" -> 88
        // Generic CPU sensors
        type.startsWith("cpu-") || type.contains("cpu_therm") -> 80
        type.contains("tsens_tz_sensor") -> 70
        type.contains("cpu") && !type.contains("gpu") && !type.contains("bat") &&
            !type.contains("pmic") && !type.contains("buck") -> 60
        else -> 0
    }

    private fun scoreBatterySensor(type: String): Int = when {
        type == "battery" || type == "mtktsbattery" -> 100
        type == "batt-therm" || type == "batt_therm" || type == "battery_temp" -> 90
        type.contains("batt") && !type.contains("ibat") && !type.contains("vbat") -> 70
        else -> 0
    }
}
