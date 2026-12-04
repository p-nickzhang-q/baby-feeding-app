package com.xiaoya.journal

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class RoutineTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val first = LocalDate.of(2026, 12, 3)
    private val days = listOf(first, first.plusDays(1))
    private fun at(value: String) = LocalDateTime.parse("2026-12-$value").atZone(zone).toInstant().toEpochMilli()

    @Test fun rulerMapsChartToRoundedMinutesAndClampsOutsideEdges() {
        assertEquals(0, routineMinuteAt(-30f, 10f, 560f))
        assertEquals(0, routineMinuteAt(10f, 10f, 560f))
        assertEquals(720, routineMinuteAt(290f, 10f, 560f))
        assertEquals(566, routineMinuteAt(10f + 560f * 566 / 1440, 10f, 560f))
        assertEquals(1440, routineMinuteAt(570f, 10f, 560f))
        assertEquals(1440, routineMinuteAt(900f, 10f, 560f))
        assertEquals(0, routineMinuteAt(1f, 0f, 0f))
        assertEquals(0, routineMinuteAt(Float.NaN, 0f, 560f))
    }

    @Test fun rulerLabelsRemainWallClockMinutesIncludingEndOfDay() {
        assertEquals("00:00", routineTimeLabel(0))
        assertEquals("09:26", routineTimeLabel(566))
        assertEquals("23:59", routineTimeLabel(1439))
        assertEquals("24:00", routineTimeLabel(1440))
        assertEquals("00:00", routineTimeLabel(-1))
        assertEquals("24:00", routineTimeLabel(1441))
        for (minute in 0..1440) {
            assertEquals(minute, routineMinuteAt(20f + 1234f * minute / 1440, 20f, 1234f))
        }
    }

    @Test fun sleepAndNursingSplitAtMidnightWithoutInventingBottleDuration() {
        val entries = listOf(
            Entry("sleep", Kind.SLEEP, at("03T23:00"), end = at("04T07:00")),
            Entry("nursing", Kind.MEAL, at("03T23:50"), nursing = 1200),
            Entry("bottle", Kind.MEAL, at("04T08:00"), formula = 42),
            Entry("diaper", Kind.DIAPER, at("04T09:00"), value = 3),
            Entry("pump", Kind.PUMP, at("04T10:00"), value = 65),
        )
        val marks = routineMarks(entries, days, zone, at("04T12:00"))
        val sleep = marks.filter { it.id == "sleep" }
        assertEquals(listOf(1380f, 0f), sleep.map { it.fromMinute })
        assertEquals(listOf(1440f, 420f), sleep.map { it.toMinute })
        val nursing = marks.filter { it.id == "nursing" }
        assertEquals(listOf(1430f, 0f), nursing.map { it.fromMinute })
        assertEquals(listOf(1440f, 10f), nursing.map { it.toMinute })
        for (id in listOf("bottle", "diaper", "pump")) {
            val mark = marks.single { it.id == id }
            assertEquals(mark.fromMinute, mark.toMinute)
        }
    }

    @Test fun ongoingSleepClipsToNowAndRemainsDistinctFromSavedRecords() {
        val marks = routineMarks(emptyList(), days, zone, at("04T09:15"), at("03T23:30"))
        assertEquals(2, marks.size)
        assertTrue(marks.all { it.ongoing && it.kind == Kind.SLEEP })
        assertEquals(555f, marks.last().toMinute)
        assertTrue(routineMarks(emptyList(), days, zone, at("04T09:15"), at("04T10:00")).isEmpty())
    }

    @Test fun eventsOutsideShownDaysAndFutureAreNotDrawn() {
        val entries = listOf(
            Entry("old", Kind.PUMP, at("02T12:00")),
            Entry("later", Kind.PUMP, at("04T13:00")),
            Entry("midnight", Kind.PUMP, at("04T00:00")),
            Entry("next", Kind.SLEEP, at("05T00:00"), end = at("05T01:00")),
        )
        val marks = routineMarks(entries, days, zone, at("04T12:00"))
        assertEquals("midnight", marks.single().id)
        assertEquals(first.plusDays(1), marks.single().day)
        assertEquals(0f, marks.single().fromMinute)
    }

    @Test fun customSleepStartRejectsFutureAndOverlapsButAllowsAdjacentSleep() {
        val saved = listOf(Entry("nap", Kind.SLEEP, at("04T08:00"), end = at("04T09:00")))
        val now = at("04T10:00")
        assertTrue(canBeginSleep(saved, at("04T09:00"), now))
        assertTrue(canBeginSleep(saved, now, now))
        assertFalse(canBeginSleep(saved, at("04T08:59"), now))
        assertFalse(canBeginSleep(saved, at("04T10:01"), now))
        assertFalse(canBeginSleep(saved, 0, now))
    }
}
