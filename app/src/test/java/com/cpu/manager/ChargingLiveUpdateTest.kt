package com.cpu.manager

import com.cpu.manager.domain.model.ChargingReading
import com.cpu.manager.service.ChargingNotificationFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingLiveUpdateTest {

    @Test
    fun chargingReadingProducesChipAndClampedProgress() {
        val content = ChargingNotificationFormatter.format(
            ChargingReading(
                voltageVolts = 4.12f,
                currentAmps = 10.95f,
                powerWatts = 45.2f,
                batteryPercent = 68,
                status = "Charging",
            )
        )

        assertEquals("Charging 45.2 W", content.title)
        assertEquals("+45W", content.shortCriticalText)
        assertEquals(452, content.progress)
        assertEquals(1000, content.progressMax)
        assertEquals(content.progressMax, content.bands.sumOf { it.length })
        assertTrue("+45W".length <= 7)
    }

    @Test
    fun lowChargingKeepsOneDecimalAndFirstColorBand() {
        val content = ChargingNotificationFormatter.format(
            ChargingReading(powerWatts = 5.24f, status = "Charging")
        )

        assertEquals("+5.2W", content.shortCriticalText)
        assertEquals(52, content.progress)
        assertEquals(content.bands.first().color, content.accentColor)
    }

    @Test
    fun chargingBandColorChangesWithPowerLevel() {
        val slow = ChargingNotificationFormatter.format(
            ChargingReading(powerWatts = 10f, status = "Charging")
        )
        val fast = ChargingNotificationFormatter.format(
            ChargingReading(powerWatts = 80f, status = "Charging")
        )

        assertEquals(slow.bands.first().color, slow.accentColor)
        assertEquals(fast.bands.last().color, fast.accentColor)
        assertNotEquals(slow.accentColor, fast.accentColor)
    }

    @Test
    fun dischargingUsesNegativeChipConsumptionScaleAndWarmColor() {
        val content = ChargingNotificationFormatter.format(
            ChargingReading(
                voltageVolts = 3.9f,
                currentAmps = -0.31f,
                powerWatts = -1.2f,
                batteryPercent = 50,
                status = "Discharging",
            )
        )

        assertEquals("Discharging 1.2 W", content.title)
        assertEquals("-1.2W", content.shortCriticalText)
        assertEquals(12, content.progress)
        assertEquals(150, content.progressMax)
        assertEquals(content.progressMax, content.bands.sumOf { it.length })
        assertEquals(content.bands.first().color, content.accentColor)
    }

    @Test
    fun highDischargeUsesRedAccent() {
        val content = ChargingNotificationFormatter.format(
            ChargingReading(powerWatts = -12f, status = "Discharging")
        )

        assertEquals("-12W", content.shortCriticalText)
        assertEquals(content.bands.last().color, content.accentColor)
    }

    @Test
    fun highPowerClampsProgressButKeepsChipValue() {
        val content = ChargingNotificationFormatter.format(
            ChargingReading(powerWatts = 120f, status = "Charging")
        )

        assertEquals("+120W", content.shortCriticalText)
        assertEquals(1000, content.progress)
        assertTrue(content.shortCriticalText!!.length <= 7)
        assertEquals(content.bands.last().color, content.accentColor)
    }

    @Test
    fun missingReadingIsIndeterminateWithNoChipTextOrColor() {
        val content = ChargingNotificationFormatter.format(null)

        assertEquals("Charging monitor", content.title)
        assertNull(content.shortCriticalText)
        assertNull(content.progress)
        assertNull(content.progressMax)
        assertNull(content.accentColor)
        assertTrue(content.bands.isEmpty())
    }
}
