package com.cpu.manager.domain.model

/**
 * Instantaneous battery power reading.
 * [currentAmps] and [powerWatts] are normalized so positive means current/power
 * entering the battery (charging) and negative means discharging.
 * [voltageVolts] is the battery pack voltage: the sum of both cells on dual-cell
 * (2S) phones such as Realme/Oplus SuperVOOC devices. [cellVoltagesVolts] holds
 * the individual cell voltages when the kernel exposes them.
 */
data class ChargingReading(
    val voltageVolts: Float? = null,
    val currentAmps: Float? = null,
    val powerWatts: Float? = null,
    val batteryPercent: Int? = null,
    val status: String? = null,
    val source: String = "",
    val cellVoltagesVolts: List<Float> = emptyList(),
)

data class ChargingSample(
    val timestampMs: Long,
    val powerWatts: Float,
    val voltageVolts: Float?,
    val currentAmps: Float?,
    val batteryPercent: Int?,
    val status: String?,
)

/** Shared charging monitor state published by the foreground service and charted by the UI. */
data class ChargingMonitorState(
    val isMonitoring: Boolean = false,
    val samples: List<ChargingSample> = emptyList(),
    val latestReading: ChargingReading? = null,
    val error: String? = null,
)
