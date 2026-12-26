package com.cpu.manager.domain.model

// Positive current/power = entering the battery (charging); voltageVolts is pack voltage (2S summed).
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

data class ChargingMonitorState(
    val isMonitoring: Boolean = false,
    val samples: List<ChargingSample> = emptyList(),
    val latestReading: ChargingReading? = null,
    val error: String? = null,
)
