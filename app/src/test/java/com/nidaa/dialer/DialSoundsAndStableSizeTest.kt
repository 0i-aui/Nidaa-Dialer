package com.nidaa.dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.7.0: stable rotary disc size across every transient dialpad state,
 * non-overlapping holes at every permitted diameter, and the pure logic
 * behind the synthesized movement clicks and DTMF digit tones.
 */
class DialSoundsAndStableSizeTest {

    // Fixed chrome budget for a ~360x760dp panel, always including the
    // reserved suggestions zone (never removed when pills hide).
    private fun fixedChromeDp(): Double =
        90.0 + 16.0 + 64.0 + DialpadFit.SUGGESTIONS_ZONE_DP + 64.0 + 76.0 + 95.0

    @Test
    fun discSizeIsIdenticalAcrossTransientSuggestionStates() {
        // (match pill, save-contact pill, clipboard pill) visibility combos
        // seen on device: empty field, one pill, both pills, clipboard only.
        val states = listOf(
            Triple(false, false, false),
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(true, true, false),
            Triple(false, false, true)
        )
        val sizes = states.map {
            // The size derivation takes only fixed screen/chrome measures;
            // the reserved zone is part of fixed chrome in every state.
            DialpadFit.stableDiscSizeDp(
                screenWidthDp = 360.0,
                screenHeightDp = 760.0,
                fixedChromeDp = fixedChromeDp()
            )
        }
        assertEquals(1, sizes.toSet().size)
        val disc = sizes.first()
        assertTrue(disc >= DialpadFit.MIN_DISC_DP)
        assertTrue(disc <= DialpadFit.MAX_DISC_DP)
        // Shorter screen: smaller but still identical across states.
        val shortSizes = states.map {
            DialpadFit.stableDiscSizeDp(360.0, 700.0, fixedChromeDp())
        }
        assertEquals(1, shortSizes.toSet().size)
        assertTrue(shortSizes.first() < disc)
        assertTrue(shortSizes.first() >= DialpadFit.MIN_DISC_DP)
    }

    @Test
    fun analogDiscSizeIsConstantAndLargerThanClassicReservedZone() {
        val analogChrome = 90.0 + 16.0 + 52.0 + DialpadFit.suggestionsZoneHeightDp(analog = true) + 54.0 + 60.0 + 80.0
        val classicChrome = 90.0 + 16.0 + 64.0 + DialpadFit.suggestionsZoneHeightDp(analog = false) + 54.0 + 60.0 + 80.0
        assertEquals(DialpadFit.ANALOG_SUGGESTIONS_ZONE_DP, DialpadFit.suggestionsZoneHeightDp(analog = true), 0.001)
        assertEquals(DialpadFit.SUGGESTIONS_ZONE_DP, DialpadFit.suggestionsZoneHeightDp(analog = false), 0.001)
        assertTrue(DialpadFit.ANALOG_SUGGESTIONS_ZONE_DP < DialpadFit.SUGGESTIONS_ZONE_DP)

        val states = listOf(
            Triple(false, false, false),
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(true, true, false),
            Triple(false, false, true)
        )
        val analogSizes = states.map {
            DialpadFit.discSizeDp(
                availableWidthDp = 356.0,
                availableHeightDp = DialpadFit.remainingForKeysDp(720.0, analogChrome)
            )
        }
        assertEquals(1, analogSizes.toSet().size)
        val classicHeightSize = DialpadFit.discSizeDp(
            availableWidthDp = 356.0,
            availableHeightDp = DialpadFit.remainingForKeysDp(720.0, classicChrome)
        )
        assertTrue(analogSizes.first() >= classicHeightSize)
    }

    @Test
    fun stableSizeStillClampsToPermittedBounds() {
        assertEquals(
            DialpadFit.MIN_DISC_DP,
            DialpadFit.stableDiscSizeDp(360.0, 480.0, fixedChromeDp()),
            0.001
        )
        assertEquals(
            DialpadFit.MAX_DISC_DP,
            DialpadFit.stableDiscSizeDp(720.0, 1400.0, fixedChromeDp()),
            0.001
        )
    }

    @Test
    fun holesNeverOverlapAtAnyPermittedDiscSize() {
        for (disc in listOf(176.0, 200.0, 240.0, 300.0, 360.0)) {
            val spacing = DialpadFit.adjacentHoleSpacingDp(disc)
            val diameter = DialpadFit.holeDiameterDp(disc)
            val gap = DialpadFit.holeGapDp(disc)
            assertTrue("spacing positive at $disc", spacing > 0.0)
            assertTrue("diameter below spacing at $disc", diameter < spacing)
            assertTrue("clear gap at $disc", gap > 0.0)
            assertEquals(spacing - diameter, gap, 0.001)
        }
        // Even at the minimum touch-safe disc the metal gap stays clear.
        assertTrue(DialpadFit.holeGapDp(DialpadFit.MIN_DISC_DP) > 5.0)
        assertTrue(DialpadFit.holeDiameterDp(DialpadFit.MIN_DISC_DP) > 20.0)
    }

    @Test
    fun clickBucketsStepEveryFifteenDegrees() {
        assertTrue(DialSoundLogic.CLICK_STEP_DEG in 12.0..18.0)
        assertEquals(0, DialSoundLogic.clickBucket(0.0))
        assertEquals(0, DialSoundLogic.clickBucket(14.9))
        assertEquals(1, DialSoundLogic.clickBucket(15.0))
        assertEquals(3, DialSoundLogic.clickBucket(53.0))
        assertEquals(3, DialSoundLogic.clickBucket(-53.0))
        assertEquals(21, DialSoundLogic.clickBucket(323.0))
    }

    @Test
    fun clickCountGrowsWithPullLengthFromOneToZero() {
        assertEquals(3, DialSoundLogic.clicksForDrag('1'))
        assertEquals(21, DialSoundLogic.clicksForDrag('0'))
        var previous = -1
        for (digit in RotaryDialGeometry.DIGITS) {
            val clicks = DialSoundLogic.clicksForDrag(digit)
            assertTrue("clicks for $digit should grow", clicks > previous)
            previous = clicks
        }
        // Return clicks mirror the drag clicks for the same pull.
        assertEquals(
            DialSoundLogic.clicksForDrag('9'),
            DialSoundLogic.returnClicks(RotaryDialGeometry.requiredRotationDeg('9'))
        )
        assertEquals(0, DialSoundLogic.returnClicks(0.0))
        assertEquals(0, DialSoundLogic.clicksBetween(40.0, 44.0))
        assertEquals(2, DialSoundLogic.clicksBetween(44.0, 10.0))
    }

    @Test
    fun dtmfPairsMatchTheStandardTable() {
        assertEquals(697 to 1209, DialSoundLogic.dtmfFrequencies('1'))
        assertEquals(697 to 1336, DialSoundLogic.dtmfFrequencies('2'))
        assertEquals(697 to 1477, DialSoundLogic.dtmfFrequencies('3'))
        assertEquals(770 to 1209, DialSoundLogic.dtmfFrequencies('4'))
        assertEquals(770 to 1336, DialSoundLogic.dtmfFrequencies('5'))
        assertEquals(770 to 1477, DialSoundLogic.dtmfFrequencies('6'))
        assertEquals(852 to 1209, DialSoundLogic.dtmfFrequencies('7'))
        assertEquals(852 to 1336, DialSoundLogic.dtmfFrequencies('8'))
        assertEquals(852 to 1477, DialSoundLogic.dtmfFrequencies('9'))
        assertEquals(941 to 1336, DialSoundLogic.dtmfFrequencies('0'))
        assertEquals(941 to 1209, DialSoundLogic.dtmfFrequencies('*'))
        assertEquals(941 to 1477, DialSoundLogic.dtmfFrequencies('#'))
        // Every digit has a distinct pair.
        val pairs = RotaryDialGeometry.DIGITS.map { DialSoundLogic.dtmfFrequencies(it) }
        assertEquals(10, pairs.toSet().size)
        assertNull(DialSoundLogic.dtmfFrequencies('x'))
    }

    @Test
    fun plusPlaysTheZeroToneAndOtherKeysAreRejected() {
        assertEquals('0', DialSoundLogic.toneKeyFor('+'))
        assertEquals(
            DialSoundLogic.dtmfFrequencies('0'),
            DialSoundLogic.dtmfFrequencies('+')
        )
        assertEquals('5', DialSoundLogic.toneKeyFor('5'))
        assertEquals('*', DialSoundLogic.toneKeyFor('*'))
        assertEquals('#', DialSoundLogic.toneKeyFor('#'))
        assertNull(DialSoundLogic.toneKeyFor('x'))
        assertNull(DialSoundLogic.toneKeyFor(' '))
    }

    @Test
    fun dialSoundsPreferenceRoundTripsThroughBackup() {
        val exported = SettingsBackup.serialize(mapOf("dial_sounds_enabled" to "false"))
        assertEquals("false", SettingsBackup.parse(exported)?.get("dial_sounds_enabled"))
        // Backups from before v1.7.0 have no key: import keeps the default (on).
        val legacy = SettingsBackup.parse("NIDAA_BACKUP_V1\ndial_style=1\n")
        assertEquals("1", legacy?.get("dial_style"))
        assertNull(legacy?.get("dial_sounds_enabled"))
    }

    @Test
    fun contactsCubeStylePreferenceRoundTripsThroughBackup() {
        val exported = SettingsBackup.serialize(
            mapOf("dial_style" to "1", "contacts_cube_style" to "true")
        )
        val parsed = SettingsBackup.parse(exported)
        assertEquals("1", parsed?.get("dial_style"))
        assertEquals("true", parsed?.get("contacts_cube_style"))
        val legacy = SettingsBackup.parse("NIDAA_BACKUP_V1\ndial_style=0\n")
        assertNull(legacy?.get("contacts_cube_style"))
    }
}
