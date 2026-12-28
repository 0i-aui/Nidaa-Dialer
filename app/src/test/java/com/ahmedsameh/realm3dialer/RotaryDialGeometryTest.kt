package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.absoluteValue

class RotaryDialGeometryTest {

    @Test
    fun digitsRunInClassicOrderFromOneToZero() {
        assertEquals("1234567890", RotaryDialGeometry.DIGITS)
        val angles = RotaryDialGeometry.DIGITS.map { RotaryDialGeometry.angleForDigit(it) }
        // Evenly spaced by the step angle all the way around.
        for (i in 1 until angles.size) {
            val diff = RotaryDialGeometry.angularDiff(angles[i], angles[i - 1])
            assertEquals(RotaryDialGeometry.STEP_DEG.absoluteValue, diff, 0.001)
        }
    }

    @Test
    fun digitOneIsRightAndDigitZeroIsBottomRight() {
        // 1 sits just above east (345 degrees).
        assertEquals(345.0, RotaryDialGeometry.angleForDigit('1'), 0.001)
        // 0 sits at 75 degrees: bottom, slightly right of center.
        assertEquals(75.0, RotaryDialGeometry.angleForDigit('0'), 0.001)

        val (oneX, oneY) = RotaryDialGeometry.position(100.0, 100.0, 80.0, '1')
        assertTrue(oneX > 100.0)
        assertTrue(oneY < 100.0)

        val (zeroX, zeroY) = RotaryDialGeometry.position(100.0, 100.0, 80.0, '0')
        assertTrue(zeroX > 100.0)
        assertTrue(zeroY > 100.0)

        // 5 is on the left half, 4 is on the top half.
        val (fiveX, _) = RotaryDialGeometry.position(100.0, 100.0, 80.0, '5')
        assertTrue(fiveX < 100.0)
        val (_, fourY) = RotaryDialGeometry.position(100.0, 100.0, 80.0, '4')
        assertTrue(fourY < 100.0)
    }

    @Test
    fun angleLookupFindsNearestDigitWithinTolerance() {
        assertEquals('1', RotaryDialGeometry.digitForAngle(345.0))
        assertEquals('1', RotaryDialGeometry.digitForAngle(-10.0))
        assertEquals('2', RotaryDialGeometry.digitForAngle(315.0))
        assertEquals('0', RotaryDialGeometry.digitForAngle(75.0))
        assertEquals('0', RotaryDialGeometry.digitForAngle(80.0))
    }

    @Test
    fun fingerStopGapHasNoDigit() {
        // The south-east gap between 0 (75 deg) and 1 (345 deg) is the
        // finger stop; angles in the middle of that gap belong to no digit,
        // so a cancelled drag there can never enter a wrong digit.
        assertNull(RotaryDialGeometry.digitForAngle(30.0))
        assertNull(RotaryDialGeometry.digitForAngle(45.0))
    }

    @Test
    fun normalizeWrapsAngles() {
        assertEquals(345.0, RotaryDialGeometry.normalize(-15.0), 0.001)
        assertEquals(75.0, RotaryDialGeometry.normalize(435.0), 0.001)
        assertEquals(0.0, RotaryDialGeometry.normalize(360.0), 0.001)
        assertEquals(180.0, RotaryDialGeometry.angularDiff(355.0, 175.0), 0.001)
        assertEquals(10.0, RotaryDialGeometry.angularDiff(355.0, 5.0), 0.001)
    }

    @Test
    fun styleDefaultsToClassicAndBackupRoundTrips() {
        assertEquals(0, DialPrefs.DIAL_STYLE_CLASSIC)
        assertEquals(1, DialPrefs.DIAL_STYLE_ANALOG)
        // The new key rides the existing key=value backup format; old
        // backups without it simply keep the classic default on import.
        val exported = SettingsBackup.serialize(mapOf("dial_style" to "1"))
        val parsed = SettingsBackup.parse(exported)
        assertEquals("1", parsed?.get("dial_style"))
        val legacy = SettingsBackup.parse("MUTASIL_BACKUP_V1\naccent_theme=2\n")
        assertEquals("2", legacy?.get("accent_theme"))
        assertNull(legacy?.get("dial_style"))
    }
}
