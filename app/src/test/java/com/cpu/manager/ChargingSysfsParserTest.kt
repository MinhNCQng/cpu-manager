package com.cpu.manager

import com.cpu.manager.data.hardware.ChargingSysfsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargingSysfsParserTest {

    @Test
    fun `parses charging power from battery node and ignores other supplies`() {
        val lines = listOf(
            "PS:usb:type=USB",
            "PS:usb:voltage_now=5000000",
            "PS:usb:current_now=3000000",
            "PS:battery:type=Battery",
            "PS:battery:status=Charging",
            "PS:battery:voltage_now=4200000",
            "PS:battery:current_now=2000000",
            "PS:battery:power_now=",
            "PS:battery:capacity=55",
            "PS:bms:type=Battery",
            "PS:bms:voltage_now=4200000",
            "PS:bms:current_now=1900000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(4.2f, reading.voltageVolts!!, 0.001f)
        assertEquals(2.0f, reading.currentAmps!!, 0.001f)
        assertEquals(8.4f, reading.powerWatts!!, 0.001f)
        assertEquals(55, reading.batteryPercent)
        assertEquals("Charging", reading.status)
    }

    @Test
    fun `normalizes negative charging current to positive power`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Charging",
            "PS:battery:voltage_now=4000000",
            "PS:battery:current_now=-2500000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(2.5f, reading.currentAmps!!, 0.001f)
        assertEquals(10.0f, reading.powerWatts!!, 0.001f)
    }

    @Test
    fun `discharging reports negative current and power`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Discharging",
            "PS:battery:voltage_now=3900000",
            "PS:battery:current_now=1500000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(-1.5f, reading.currentAmps!!, 0.001f)
        assertEquals(-5.85f, reading.powerWatts!!, 0.001f)
    }

    @Test
    fun `falls back to power_now when current is missing`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Discharging",
            "PS:battery:voltage_now=3800000",
            "PS:battery:power_now=-2500000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertNull(reading.currentAmps)
        assertEquals(-2.5f, reading.powerWatts!!, 0.001f)
    }

    @Test
    fun `handles milliamp current reported by Oplus gauges`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Discharging",
            "PS:battery:voltage_now=3883000",
            "PS:battery:current_now=131",
            "PS:battery:power_now=0",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(-0.131f, reading.currentAmps!!, 0.0001f)
        assertEquals(-0.5087f, reading.powerWatts!!, 0.001f)
    }

    @Test
    fun `handles milliamp fast charging current and millivolt voltage`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Charging",
            "PS:battery:voltage_now=4200",
            "PS:battery:current_now=5000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(4.2f, reading.voltageVolts!!, 0.001f)
        assertEquals(5.0f, reading.currentAmps!!, 0.001f)
        assertEquals(21.0f, reading.powerWatts!!, 0.001f)
    }

    @Test
    fun `returns null when no battery supply exists`() {
        val lines = listOf(
            "PS:usb:type=USB",
            "PS:usb:online=1",
            "PS:usb:voltage_now=5000000",
            "PS:usb:current_now=1000000",
        )

        assertNull(ChargingSysfsParser.parse(lines))
    }

    @Test
    fun `ignores out of range capacity and empty readings`() {
        val lines = listOf(
            "PS:battery:type=Battery",
            "PS:battery:status=Not charging",
            "PS:battery:capacity=255",
            "PS:battery:voltage_now=4000000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertNull(reading.batteryPercent)
        assertNull(reading.powerWatts)
        assertEquals(4.0f, reading.voltageVolts!!, 0.001f)
    }

    @Test
    fun `dual-cell Oplus reports pack voltage and power from both bcc cells`() {
        val lines = listOf(
            "OP:aging_ffc_data=0,2,0,0,550,4525,4480,4495,4470",
            "OP:bcc_parms=11648,11616,-1558,2793,2811,-1558,4527,335,-1880,0,0,4523,0,0,1400,1,0,0,0",
            "PS:battery:type=Battery",
            "PS:battery:status=Charging",
            "PS:battery:voltage_now=4524000",
            "PS:battery:current_now=-1880",
            "PS:battery:power_now=0",
            "PS:battery:capacity=89",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(9.05f, reading.voltageVolts!!, 0.001f)
        assertEquals(1.88f, reading.currentAmps!!, 0.001f)
        assertEquals(17.014f, reading.powerWatts!!, 0.01f)
        assertEquals(listOf(4.527f, 4.523f), reading.cellVoltagesVolts)
        assertEquals(89, reading.batteryPercent)
    }

    @Test
    fun `dual-cell Oplus doubles single-cell voltage when bcc cells are missing`() {
        val lines = listOf(
            "OP:aging_ffc_data=0,2,0,0,550,4525,4480,4495,4470",
            "PS:battery:type=Battery",
            "PS:battery:status=Charging",
            "PS:battery:voltage_now=4524000",
            "PS:battery:current_now=-1880",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(9.048f, reading.voltageVolts!!, 0.001f)
        assertEquals(1.88f, reading.currentAmps!!, 0.001f)
        assertEquals(17.01f, reading.powerWatts!!, 0.01f)
        assertEquals(emptyList<Float>(), reading.cellVoltagesVolts)
    }

    @Test
    fun `dual-cell Oplus falls back to bcc current when current_now is missing`() {
        val lines = listOf(
            "OP:aging_ffc_data=0,2,0,0,550,4525,4480,4495,4470",
            "OP:bcc_parms=11648,11616,-1558,2793,2811,-1558,4317,333,242,0,0,4322,0,0,0,0,0,0,0",
            "PS:battery:type=Battery",
            "PS:battery:status=Discharging",
            "PS:battery:voltage_now=4318000",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(8.639f, reading.voltageVolts!!, 0.001f)
        assertEquals(-0.242f, reading.currentAmps!!, 0.001f)
        assertEquals(-2.09f, reading.powerWatts!!, 0.01f)
    }

    @Test
    fun `single-cell Oplus is not doubled`() {
        val lines = listOf(
            "OP:aging_ffc_data=0,1,0,0,550,4525,4480,4495,4470",
            "OP:bcc_parms=11648,11616,-1558,2793,2811,-1558,4320,333,120,0,0,0,0,0,0,0,0,0,0",
            "PS:battery:type=Battery",
            "PS:battery:status=Discharging",
            "PS:battery:voltage_now=4318000",
            "PS:battery:current_now=273",
        )

        val reading = ChargingSysfsParser.parse(lines)

        requireNotNull(reading)
        assertEquals(4.318f, reading.voltageVolts!!, 0.001f)
        assertEquals(-0.273f, reading.currentAmps!!, 0.001f)
        assertEquals(-1.178f, reading.powerWatts!!, 0.01f)
        assertEquals(emptyList<Float>(), reading.cellVoltagesVolts)
    }
}
