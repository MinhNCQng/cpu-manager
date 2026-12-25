package com.cpu.manager.data.hardware

import com.cpu.manager.domain.model.ChargingReading
import kotlin.math.abs

/**
 * Parses batched `PS:<name>:<key>=<value>` lines read from `/sys/class/power_supply` nodes.
 * Kernel power_supply units are uV / uA / uW, but some vendor gauges (e.g. Oplus/Realme)
 * report current in mA and voltage in mV; see [currentToAmps] / [voltageToVolts].
 */
object ChargingSysfsParser {

    private const val PREFIX = "PS:"

    fun parse(lines: List<String>): ChargingReading? {
        val nodes = linkedMapOf<String, MutableMap<String, String>>()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (!line.startsWith(PREFIX)) continue
            val nameEnd = line.indexOf(':', PREFIX.length)
            if (nameEnd <= PREFIX.length) continue
            val eq = line.indexOf('=', nameEnd + 1)
            if (eq <= nameEnd + 1) continue
            val name = line.substring(PREFIX.length, nameEnd)
            val key = line.substring(nameEnd + 1, eq)
            val value = line.substring(eq + 1).trim()
            if (value.isNotEmpty()) {
                nodes.getOrPut(name) { mutableMapOf() }[key] = value
            }
        }
        if (nodes.isEmpty()) return null

        val typedBatteries = nodes.filterValues { it["type"].equals("Battery", ignoreCase = true) }
        val candidates = typedBatteries.ifEmpty {
            nodes.filterKeys { name ->
                name.contains("batter", ignoreCase = true) || name.equals("bms", ignoreCase = true)
            }
        }
        val (name, block) = candidates.maxByOrNull { (name, values) ->
            var score = 0
            val hasVoltage = values["voltage_now"] != null
            val hasCurrent = values["current_now"] != null
            val hasPower = values["power_now"] != null
            if (hasVoltage && (hasCurrent || hasPower)) score += 100
            else if (hasPower) score += 50
            if (name.equals("battery", ignoreCase = true)) score += 10
            else if (name.contains("battery", ignoreCase = true)) score += 5
            if (values["status"] != null) score += 1
            score
        } ?: return null

        val status = block["status"]?.takeIf { it.isNotBlank() }
        val batteryPercent = block["capacity"]?.toIntOrNull()?.takeIf { it in 0..100 }

        val voltageVolts = voltageToVolts(block["voltage_now"]?.toLongOrNull())

        val currentAmps = normalizeCurrentSign(
            currentToAmps(block["current_now"]?.toLongOrNull()),
            status,
        )

        val computedPower = if (voltageVolts != null && currentAmps != null) {
            voltageVolts * currentAmps
        } else {
            null
        }
        val powerWatts = computedPower ?: normalizePowerSign(
            block["power_now"]?.toLongOrNull()?.let { it / 1_000_000f },
            status,
        )

        if (voltageVolts == null && currentAmps == null && powerWatts == null) return null

        return ChargingReading(
            voltageVolts = voltageVolts,
            currentAmps = currentAmps,
            powerWatts = powerWatts,
            batteryPercent = batteryPercent,
            status = status,
            source = "sysfs:$name",
        )
    }

    /**
     * Kernel standard is microamps, but vendor gauges such as Oplus/Realme report mA.
     * A phone in the foreground never draws below ~20 mA, so small non-zero values
     * can only be milliamps.
     */
    internal fun currentToAmps(rawCurrent: Long?): Float? {
        if (rawCurrent == null) return null
        val microAmps = if (abs(rawCurrent) in 1L..20_000L) rawCurrent * 1_000L else rawCurrent
        return microAmps / 1_000_000f
    }

    /**
     * Kernel standard is microvolts; a few vendor nodes report millivolts (e.g. 3883).
     * Battery voltages never fall in the 1-20 mV range, so small values are millivolts.
     */
    internal fun voltageToVolts(rawVoltage: Long?): Float? {
        if (rawVoltage == null || rawVoltage <= 0L) return null
        val microVolts = if (rawVoltage in 1_000L..20_000L) rawVoltage * 1_000L else rawVoltage
        return microVolts / 1_000_000f
    }

    /**
     * Normalizes vendor-dependent current sign using battery status:
     * positive = current entering the battery, negative = discharging.
     */
    internal fun normalizeCurrentSign(currentAmps: Float?, status: String?): Float? {
        if (currentAmps == null) return null
        return when {
            isChargingStatus(status) && currentAmps < 0f -> -currentAmps
            isDischargingStatus(status) && currentAmps > 0f -> -currentAmps
            else -> currentAmps
        }
    }

    private fun normalizePowerSign(powerWatts: Float?, status: String?): Float? {
        if (powerWatts == null) return null
        return when {
            isChargingStatus(status) && powerWatts < 0f -> -powerWatts
            isDischargingStatus(status) && powerWatts > 0f -> -powerWatts
            else -> powerWatts
        }
    }

    private fun isChargingStatus(status: String?): Boolean =
        status.equals("Charging", ignoreCase = true) || status.equals("Full", ignoreCase = true)

    private fun isDischargingStatus(status: String?): Boolean =
        status.equals("Discharging", ignoreCase = true) ||
            status.equals("Not charging", ignoreCase = true)
}
