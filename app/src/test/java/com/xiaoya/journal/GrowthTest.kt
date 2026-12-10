package com.xiaoya.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GrowthTest {
    private fun g(day: String, weight: Int? = null, height: Int? = null,
                  id: String = "e0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11", note: String = "") =
        Growth(id, LocalDate.parse(day).toEpochDay().toInt(), weight, height, note)

    @Test fun parsesWeightAsGramsAndRejectsTooPreciseOrOutOfRange() {
        assertEquals(6350, parseWeightGrams("6.35"))
        assertEquals(6300, parseWeightGrams(" 6.3 "))
        assertEquals(6000, parseWeightGrams("6"))
        assertEquals(6350, parseWeightGrams("6.35kg"))
        assertNull(parseWeightGrams("6.355"))
        assertNull(parseWeightGrams("abc"))
        assertNull(parseWeightGrams("0.1"))
        assertNull(parseWeightGrams("61"))
        assertNull(parseWeightGrams(""))
    }

    @Test fun parsesHeightAsMillimetres() {
        assertEquals(685, parseHeightMm("68.5"))
        assertEquals(680, parseHeightMm("68"))
        assertEquals(685, parseHeightMm("68.5cm"))
        assertNull(parseHeightMm("68.55"))
        assertNull(parseHeightMm("15"))
        assertNull(parseHeightMm("151"))
    }

    @Test fun formatsWithoutTrailingNoise() {
        assertEquals("6.35 kg", growthWeightText(6350))
        assertEquals("6.3 kg", growthWeightText(6300))
        assertEquals("6 kg", growthWeightText(6000))
        assertEquals("68.5 cm", growthHeightText(685))
        assertEquals("68 cm", growthHeightText(680))
    }

    @Test fun shareableNeedsOneMeasureAndSaneRanges() {
        assertTrue(g("2026-12-10", 6350).isShareable())
        assertTrue(g("2026-12-10", height = 685).isShareable())
        assertFalse(g("2026-12-10").isShareable())
        assertFalse(g("2026-12-10", 100).isShareable())
        assertFalse(g("2026-12-10", height = 2_000).isShareable())
        assertFalse(g("2026-12-10", 6350, note = "x".repeat(501)).isShareable())
        assertFalse(g("2026-12-10", 6350, id = "not-a-uuid").isShareable())
    }

    @Test fun comparesWithTheNewestEarlierMeasurement() {
        val older = g("2026-11-01", 6000, 660, id = "6ba7b810-9dad-41d1-80b4-00c04fd430c8")
        val middle = g("2026-12-01", 6200, 675, id = "6ba7b811-9dad-41d1-80b4-00c04fd430c8")
        val newest = g("2026-12-10", 6350, 685, id = "6ba7b812-9dad-41d1-80b4-00c04fd430c8")
        val all = listOf(newest, older, middle)
        assertEquals(middle, previousOf(newest, all))
        assertEquals(older, previousOf(middle, all))
        assertNull(previousOf(older, all))
        assertEquals(150, weightDelta(newest, middle))
        assertEquals(10, heightDelta(newest, middle))
        assertNull(weightDelta(g("2026-12-11", height = 700), newest))
        assertEquals(listOf(newest, middle, older), all.newestFirst())
    }

    @Test fun deltaTextKeepsTheSign() {
        assertEquals("+150 g", deltaText(150, "g"))
        assertEquals("−20 g", deltaText(-20, "g"))
        assertEquals("±0 g", deltaText(0, "g"))
    }
}
