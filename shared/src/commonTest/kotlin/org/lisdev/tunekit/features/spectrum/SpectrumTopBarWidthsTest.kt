package org.lisdev.tunekit.features.spectrum

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests of [spectrumTopBarWidths]: the pure width arithmetic shared by the
 * recording-indicator placement check and the top bar layout constants.
 */
class SpectrumTopBarWidthsTest {

    @Test
    fun shortTabKeepsIndicatorWidthPlusHorizontalPadding() {
        // "С+К"/"S+M" text is narrower than the 36dp underline, but the 2dp
        // padding on each side still adds up: 36 + 4 = 40dp.
        val widths = spectrumTopBarWidths(
            tabTextWidths = listOf(27f),
            actionTextWidths = listOf(54f),
            actionHasDot = listOf(false),
            timerTextWidth = 36f,
            compact = true,
            landscape = false,
            valuesWidth = 0f,
        )

        assertEquals(40f, widths.tabs, 0.001f)
    }

    @Test
    fun portraitCompactWidthsMatchTopBarConstants() {
        val widths = spectrumTopBarWidths(
            tabTextWidths = listOf(54f, 45f, 27f),
            actionTextWidths = listOf(27f, 45f, 45f, 54f),
            actionHasDot = listOf(true, true, false, false),
            timerTextWidth = 36f,
            compact = true,
            landscape = false,
            valuesWidth = 338f,
        )

        // Tabs: (54+4) + (45+4) + (max(27, 36)+4) = 147.
        assertEquals(147f, widths.tabs, 0.001f)
        // Actions: 36 + 54 + 47 + 56 + 3*2 spacing = 199.
        // Indicator: 1*2 dot padding + 5 dot + 2 spacing + 36 timer + 2 end = 47.
        // Controls: 47 + 2 spacing + 199 = 248.
        assertEquals(248f, widths.controls, 0.001f)
        // Values are not part of the portrait controls row.
        assertEquals(395f, widths.required, 0.001f)
    }

    @Test
    fun landscapeRegularWidthsIncludeValuesBlock() {
        val widths = spectrumTopBarWidths(
            tabTextWidths = listOf(54f, 45f, 27f),
            actionTextWidths = listOf(27f, 45f, 45f, 54f),
            actionHasDot = listOf(true, true, false, false),
            timerTextWidth = 36f,
            compact = false,
            landscape = true,
            valuesWidth = 338f,
        )

        // Actions: 40 + 58 + 49 + 58 + 3*2 spacing = 211.
        // Indicator: 2*2 dot padding + 8 dot + 2 spacing + 36 timer + 4 end = 54.
        // Controls: 54 + 2 spacing + 211 = 267.
        assertEquals(267f, widths.controls, 0.001f)
        assertEquals(147f + 267f + 338f, widths.required, 0.001f)
    }

    @Test
    fun mapOnlyModeUsesSingleActionWithoutStatusDot() {
        val widths = spectrumTopBarWidths(
            tabTextWidths = listOf(54f, 45f, 27f),
            actionTextWidths = listOf(54f),
            actionHasDot = listOf(false),
            timerTextWidth = 36f,
            compact = true,
            landscape = false,
            valuesWidth = 338f,
        )

        // Single action: 54 + 2 padding = 56; controls: 47 + 2 + 56 = 105.
        assertEquals(105f, widths.controls, 0.001f)
        assertEquals(147f + 105f, widths.required, 0.001f)
    }

    @Test
    fun statusDotAddsGapAndDotWidth() {
        val withDot = spectrumTopBarWidths(
            tabTextWidths = emptyList(),
            actionTextWidths = listOf(45f),
            actionHasDot = listOf(true),
            timerTextWidth = 36f,
            compact = true,
            landscape = false,
            valuesWidth = 0f,
        )
        val withoutDot = spectrumTopBarWidths(
            tabTextWidths = emptyList(),
            actionTextWidths = listOf(45f),
            actionHasDot = listOf(false),
            timerTextWidth = 36f,
            compact = true,
            landscape = false,
            valuesWidth = 0f,
        )

        // Compact status dot: 2dp gap + 5dp dot = 7dp.
        assertEquals(7f, withDot.controls - withoutDot.controls, 0.001f)
    }
}
