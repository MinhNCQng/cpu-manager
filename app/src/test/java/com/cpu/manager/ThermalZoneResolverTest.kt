package com.cpu.manager

import com.cpu.manager.data.hardware.ThermalZoneResolver
import com.cpu.manager.data.hardware.ThermalZoneResolver.ZoneCandidate
import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalZoneResolverTest {

    @Test
    fun `selects real cpuss and battery sensors on snapdragon layout`() {
        val candidates = listOf(
            ZoneCandidate("/sys/class/thermal/thermal_zone3/temp", "vbat", 4285),
            ZoneCandidate("/sys/class/thermal/thermal_zone59/temp", "socd", 8),
            ZoneCandidate("/sys/class/thermal/thermal_zone10/temp", "cpuss-0", 36700),
            ZoneCandidate("/sys/class/thermal/thermal_zone14/temp", "cpu-2-0-0", 37800),
            ZoneCandidate("/sys/class/thermal/thermal_zone69/temp", "batt-therm", 33380),
            ZoneCandidate("/sys/class/thermal/thermal_zone81/temp", "battery", 31900),
        )

        val selection = ThermalZoneResolver.resolve(candidates)

        assertEquals("cpuss-0", selection.cpuZone?.type)
        assertEquals("/sys/class/thermal/thermal_zone10/temp", selection.cpuZone?.path)
        assertEquals("battery", selection.batteryZone?.type)
        assertEquals("/sys/class/thermal/thermal_zone81/temp", selection.batteryZone?.path)
    }

    @Test
    fun `normalizes millidegrees and decides correctly`() {
        assertEquals(36.7f, ThermalZoneResolver.normalizeCelsius(36700L)!!, 0.01f)
        assertEquals(35.2f, ThermalZoneResolver.normalizeCelsius(352L)!!, 0.01f)
        assertEquals(42.0f, ThermalZoneResolver.normalizeCelsius(42L)!!, 0.01f)
    }

    @Test
    fun `selects exynos tensor and mediatek thermal zones`() {
        val exynos = ThermalZoneResolver.resolve(
            listOf(
                ZoneCandidate("/sys/class/thermal/thermal_zone0/temp", "BIG", 44200),
                ZoneCandidate("/sys/class/thermal/thermal_zone1/temp", "battery", 31000),
            ),
        )
        assertEquals("BIG", exynos.cpuZone?.type)
        assertEquals("battery", exynos.batteryZone?.type)

        val mediatek = ThermalZoneResolver.resolve(
            listOf(
                ZoneCandidate("/sys/class/thermal/thermal_zone0/temp", "mtktscpu", 41500),
                ZoneCandidate("/sys/class/thermal/thermal_zone1/temp", "mtktsbattery", 32100),
            ),
        )
        assertEquals("mtktscpu", mediatek.cpuZone?.type)
        assertEquals("mtktsbattery", mediatek.batteryZone?.type)
    }
}
