package com.cpu.manager.domain.model

/**
 * Instantaneous battery power reading.
 * [currentAmps] and [powerWatts] are normalized so positive means current/power
 * entering the battery (charging) and negative means discharging.
 */
data class ChargingReading(
    val voltageVolts: Float? = null,
    val currentAmps: Float? = null,
    val powerWatts: Float? = null,
    val batteryPercent: Int? = null,
    val status: String? = null,
    val source: String = "",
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
