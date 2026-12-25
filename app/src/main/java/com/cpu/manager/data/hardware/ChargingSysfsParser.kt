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
    private const val OPLUS_PREFIX = "OP:"

    private const val BCC_PARMS_KEY = "bcc_parms"
    private const val AGING_FFC_KEY = "aging_ffc_data"
    private const val BCC_VOLTAGE_0_INDEX = 6
    private const val BCC_CURRENT_INDEX = 8
    private const val BCC_VOLTAGE_1_INDEX = 11
    private const val CELL_VOLTAGE_MIN_MV = 2_500L
    private const val CELL_VOLTAGE_MAX_MV = 5_200L

    /** A standard sysfs voltage above this is already a series pack, not one cell. */
    private const val PACK_VOLTAGE_MIN_VOLTS = 6f

    fun parse(lines: List<String>): ChargingReading? {
        val nodes = linkedMapOf<String, MutableMap<String, String>>()
        val oplus = mutableMapOf<String, String>()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith(OPLUS_PREFIX)) {
                val eq = line.indexOf('=', OPLUS_PREFIX.length)
                if (eq <= OPLUS_PREFIX.length) continue
                val key = line.substring(OPLUS_PREFIX.length, eq)
                val value = line.substring(eq + 1).trim()
                if (value.isNotEmpty()) oplus[key] = value
                continue
            }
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

        val singleCellVolts = voltageToVolts(block["voltage_now"]?.toLongOrNull())
        val bccParms = parseCsvLongs(oplus[BCC_PARMS_KEY])
        val cellCount = detectCellCount(oplus[AGING_FFC_KEY], bccParms)

        val voltageVolts: Float?
        val cellVoltagesVolts: List<Float>
        if (cellCount == 2) {
            val cell0Mv = bccParms?.getOrNull(BCC_VOLTAGE_0_INDEX)
                ?.takeIf { it in CELL_VOLTAGE_MIN_MV..CELL_VOLTAGE_MAX_MV }
            val cell1Mv = bccParms?.getOrNull(BCC_VOLTAGE_1_INDEX)
                ?.takeIf { it in CELL_VOLTAGE_MIN_MV..CELL_VOLTAGE_MAX_MV }
            when {
                cell0Mv != null && cell1Mv != null -> {
                    voltageVolts = (cell0Mv + cell1Mv) / 1_000f
                    cellVoltagesVolts = listOf(cell0Mv / 1_000f, cell1Mv / 1_000f)
                }
                cell0Mv != null -> {
                    voltageVolts = cell0Mv * 2 / 1_000f
                    cellVoltagesVolts = emptyList()
                }
                singleCellVolts != null && singleCellVolts >= PACK_VOLTAGE_MIN_VOLTS -> {
                    voltageVolts = singleCellVolts
                    cellVoltagesVolts = emptyList()
                }
                singleCellVolts != null -> {
                    voltageVolts = singleCellVolts * 2f
                    cellVoltagesVolts = emptyList()
                }
                else -> {
                    voltageVolts = null
                    cellVoltagesVolts = emptyList()
                }
            }
        } else {
            voltageVolts = singleCellVolts
            cellVoltagesVolts = emptyList()
        }

        val standardCurrentAmps = normalizeCurrentSign(
            currentToAmps(block["current_now"]?.toLongOrNull()),
            status,
        )
        val bccCurrentAmps = normalizeCurrentSign(
            bccParms?.getOrNull(BCC_CURRENT_INDEX)?.takeIf { it != 0L }?.let { it / 1_000f },
            status,
        )
        val currentAmps = standardCurrentAmps ?: bccCurrentAmps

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
            cellVoltagesVolts = cellVoltagesVolts,
        )
    }

    private fun parseCsvLongs(raw: String?): List<Long>? {
        if (raw.isNullOrBlank()) return null
        val tokens = raw.split(',')
        val values = ArrayList<Long>(tokens.size)
        for (token in tokens) {
            values += token.trim().toLongOrNull() ?: return null
        }
        return values
    }

    private fun detectCellCount(agingFfcData: String?, bccParms: List<Long>?): Int {
        agingFfcData?.split(',')?.getOrNull(1)?.trim()?.toIntOrNull()
            ?.takeIf { it == 1 || it == 2 }
            ?.let { return it }
        if (bccParms != null) {
            val cell0 = bccParms.getOrNull(BCC_VOLTAGE_0_INDEX)
            val cell1 = bccParms.getOrNull(BCC_VOLTAGE_1_INDEX)
            if (cell0 != null && cell1 != null &&
                cell0 in CELL_VOLTAGE_MIN_MV..CELL_VOLTAGE_MAX_MV &&
                cell1 in CELL_VOLTAGE_MIN_MV..CELL_VOLTAGE_MAX_MV
            ) {
                return 2
            }
        }
        return 1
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
