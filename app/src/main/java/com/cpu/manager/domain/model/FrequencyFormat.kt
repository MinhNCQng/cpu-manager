package com.cpu.manager.domain.model

import java.util.Locale

fun formatFrequencyKHz(khz: Long): String {
    if (khz <= 0L) return "Offline"
    val mhz = khz / 1000.0
    return if (mhz >= 1000.0) {
        String.format(Locale.US, "%.2f GHz", mhz / 1000.0)
    } else {
        String.format(Locale.US, "%.0f MHz", mhz)
    }
}
