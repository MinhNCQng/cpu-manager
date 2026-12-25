package com.cpu.manager.service

import com.cpu.manager.domain.model.ChargingReading
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A colored band of the live-update progress bar, [length] is in tenths of a watt. */
internal data class ChargingProgressBand(val length: Int, val color: Int)

/**
 * Copy and progress-bar geometry for the charging monitor notification / Android 16 live update.
 * Pure Kotlin so the formatting and clamping rules can be unit tested without Android.
 */
internal data class ChargingNotificationContent(
    val title: String,
    val text: String,
    val shortCriticalText: String?,
    val progressMax: Int?,
    val progress: Int?,
    val bands: List<ChargingProgressBand>,
    val accentColor: Int?,
) {
    enum class ChargeState { IDLE, CHARGING, DISCHARGING }
}

internal object ChargingNotificationFormatter {

    const val CHARGING_SCALE_MAX_W = 100f
    const val DISCHARGING_SCALE_MAX_W = 15f
    private const val UNITS_PER_WATT = 10

    private const val COLOR_CYAN = 0xFF06B6D4.toInt()
    private const val COLOR_SKY = 0xFF38BDF8.toInt()
    private const val COLOR_VIOLET = 0xFFA78BFA.toInt()
    private const val COLOR_EFFICIENT = 0xFF22C55E.toInt()
    private const val COLOR_MODERATE = 0xFFF59E0B.toInt()
    private const val COLOR_HIGH = 0xFFEF4444.toInt()

    // Charging uses cool colors (fast charging = brighter/violet); discharging uses the
    // familiar green -> amber -> red consumption scale.
    private val CHARGING_BANDS = listOf(
        ChargingProgressBand(200, COLOR_CYAN),   // 0 – 20 W
        ChargingProgressBand(450, COLOR_SKY),    // 20 – 65 W
        ChargingProgressBand(350, COLOR_VIOLET), // 65 – 100 W
    )

    private val DISCHARGING_BANDS = listOf(
        ChargingProgressBand(30, COLOR_EFFICIENT),  // 0 – 3 W
        ChargingProgressBand(50, COLOR_MODERATE),   // 3 – 8 W
        ChargingProgressBand(70, COLOR_HIGH),       // 8 – 15 W
    )

    fun format(reading: ChargingReading?): ChargingNotificationContent {
        val power = reading?.powerWatts
        if (reading == null || power == null) {
            return ChargingNotificationContent(
                title = "Charging monitor",
                text = if (reading == null) {
                    "Sampling charging power…"
                } else {
                    "Charging power is not exposed by this device"
                },
                shortCriticalText = null,
                progressMax = null,
                progress = null,
                bands = emptyList(),
                accentColor = null,
            )
        }

        val charging = power >= 0f
        val magnitude = abs(power)
        val title = if (charging) {
            "Charging ${formatWatts(magnitude)} W"
        } else {
            "Discharging ${formatWatts(magnitude)} W"
        }

        val metrics = buildList {
            reading.batteryPercent?.let { add("Battery $it%") }
            reading.voltageVolts?.let { add(String.format(Locale.US, "%.2f V", it)) }
            reading.currentAmps?.let { add(String.format(Locale.US, "%+.2f A", it)) }
        }
        val text = metrics.joinToString(" · ").ifEmpty { reading.status ?: "Monitoring" }

        val bands = if (charging) CHARGING_BANDS else DISCHARGING_BANDS
        val maxWatts = if (charging) CHARGING_SCALE_MAX_W else DISCHARGING_SCALE_MAX_W
        val progressMax = bands.sumOf { it.length }
        val progress = (magnitude.coerceIn(0f, maxWatts) * UNITS_PER_WATT).roundToInt()

        return ChargingNotificationContent(
            title = title,
            text = text,
            shortCriticalText = shortCriticalText(power),
            progressMax = progressMax,
            progress = progress,
            bands = bands,
            accentColor = colorForProgress(bands, progress),
        )
    }

    /** Status-bar chip text; Android 16 suggests at most 7 characters. */
    fun shortCriticalText(powerWatts: Float): String {
        val magnitude = abs(powerWatts)
        val number = if (magnitude >= 10f) {
            String.format(Locale.US, "%.0f", magnitude)
        } else {
            String.format(Locale.US, "%.1f", magnitude)
        }
        // "+" marks charging, "-" marks battery drain.
        val sign = if (powerWatts < 0f) "-" else "+"
        return "$sign${number}W"
    }

    private fun colorForProgress(bands: List<ChargingProgressBand>, progress: Int): Int? {
        var upperBound = 0
        for (band in bands) {
            upperBound += band.length
            if (progress <= upperBound) return band.color
        }
        return bands.lastOrNull()?.color
    }

    private fun formatWatts(watts: Float): String = String.format(Locale.US, "%.1f", watts)
}
