package com.cpu.manager.data.hardware

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.domain.model.ChargingReading
import com.cpu.manager.domain.repository.ChargingRepository

/**
 * Reads battery charging power from `/sys/class/power_supply` nodes in a single batched shell
 * call (root when available, plain shell otherwise), falling back to [BatteryManager]
 * when sysfs does not expose voltage and current.
 */
class AndroidChargingRepository(
    private val shell: ShellExecutor,
    private val context: Context,
) : ChargingRepository {

    override suspend fun readChargingReading(): ChargingReading? {
        val isRoot = shell.isRootGranted()
        val sysfsReading = runCatching {
            val result = shell.exec(SYSFS_SCRIPT, asRoot = isRoot)
            ChargingSysfsParser.parse(result.stdout)
        }.getOrNull()
        if (sysfsReading?.powerWatts != null) return sysfsReading
        return readFromBatteryManager() ?: sysfsReading
    }

    private fun readFromBatteryManager(): ChargingReading? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return@runCatching null
        val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> null
        }
        val voltageVolts = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            .takeIf { it > 0 }
            ?.let { it / 1000f }

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val currentMicroAmps = batteryManager?.let { bm ->
            val now = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (now != Int.MIN_VALUE) {
                now
            } else {
                val average = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
                if (average != Int.MIN_VALUE) average else null
            }
        }
        val currentAmps = ChargingSysfsParser.normalizeCurrentSign(
            ChargingSysfsParser.currentToAmps(currentMicroAmps?.toLong()),
            status,
        )
        val powerWatts = if (voltageVolts != null && currentAmps != null) {
            voltageVolts * currentAmps
        } else {
            null
        }
        if (voltageVolts == null && currentAmps == null && powerWatts == null) {
            return@runCatching null
        }
        ChargingReading(
            voltageVolts = voltageVolts,
            currentAmps = currentAmps,
            powerWatts = powerWatts,
            batteryPercent = batteryPercent,
            status = status,
            source = "BatteryManager",
        )
    }.getOrNull()

    companion object {
        private val SYSFS_SCRIPT = """
            r1() { v=""; IFS= read -r v < "${'$'}1" 2>/dev/null; }
            for d in /sys/class/power_supply/*; do
              [ -d "${'$'}d" ] || continue
              n=${'$'}{d##*/}
              r1 "${'$'}d/type"; echo "PS:${'$'}n:type=${'$'}v"
              r1 "${'$'}d/status"; echo "PS:${'$'}n:status=${'$'}v"
              r1 "${'$'}d/voltage_now"; echo "PS:${'$'}n:voltage_now=${'$'}v"
              r1 "${'$'}d/current_now"; echo "PS:${'$'}n:current_now=${'$'}v"
              r1 "${'$'}d/power_now"; echo "PS:${'$'}n:power_now=${'$'}v"
              r1 "${'$'}d/capacity"; echo "PS:${'$'}n:capacity=${'$'}v"
            done
            r1 /sys/class/oplus_chg/battery/bcc_parms; echo "OP:bcc_parms=${'$'}v"
            r1 /sys/class/oplus_chg/battery/aging_ffc_data; echo "OP:aging_ffc_data=${'$'}v"
        """.trimIndent()
    }
}
