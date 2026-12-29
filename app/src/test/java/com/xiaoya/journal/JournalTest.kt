package com.xiaoya.journal

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class JournalTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 1)
    private fun at(dateTime: String) = LocalDateTime.parse("2026-12-$dateTime").atZone(zone).toInstant().toEpochMilli()
    private val meal = Entry("mixed", Kind.MEAL, at("01T10:30"), nursing = 720, breast = 30, formula = 40)
    private val bottle = Entry("bottle", Kind.MEAL, at("01T11:00"), formula = 40)
    private val pump = Entry("pump", Kind.PUMP, at("01T09:00"), value = 90)
    private val interval = Rule(Mode.INTERVAL, minutes = 180)

    @Test fun mixedMealCountsOnceAndPumpedMilkIsNotIntake() {
        assertEquals(Totals(1, 720, 30, 40, 1, 0), totals(listOf(meal, pump,
            Entry("diaper", Kind.DIAPER, at("01T10:40"), value = 3)), day, zone))
    }

    @Test fun overnightSleepIsSplitAcrossCalendarDaysAndReminderStartsAtWakeUp() {
        val sleep = Entry("overnight", Kind.SLEEP, at("01T23:45"), end = at("02T00:15"))
        assertEquals(900L, totals(listOf(sleep), day, zone).sleep)
        assertEquals(900L, totals(listOf(sleep), day.plusDays(1), zone).sleep)
        assertEquals(at("02T03:15"), schedule(interval, Kind.SLEEP, listOf(sleep), at("02T01:00"), zone).time)
    }

    @Test fun sleepSummaryShowsHoursAndMinutesFromOneHour() {
        assertEquals("0 分", sleepSummary(0))
        assertEquals("59 分", sleepSummary(3599))
        assertEquals("1 小时 0 分", sleepSummary(3600))
        val sleep = Entry("nap", Kind.SLEEP, at("01T12:30"), end = at("01T14:05"))
        assertEquals("1 小时 35 分", sleepSummary(totals(listOf(sleep), day, zone).sleep))
    }

    @Test fun changingDateKeepsTimeAndChangingTimeKeepsTheSelectedDate() {
        val original = at("02T10:26:51.018")
        val yesterday = recordOnDate(original, day, zone)
        assertEquals(at("01T10:26:51.018"), yesterday)
        assertEquals(at("01T21:45"), recordAtTime(yesterday, 21, 45, zone))
        assertEquals(at("02T08:15"), recordAtTime(original, 8, 15, zone))
    }

    @Test fun pumpReminderUsesLatestNursingOrPumpingButNotBottles() {
        val now = at("01T11:10")
        assertEquals(at("01T12:00"), schedule(interval, Kind.PUMP, listOf(pump, bottle), now, zone).time)
        assertEquals(at("01T13:30"), schedule(interval, Kind.PUMP, listOf(meal, bottle, pump), now, zone).time)
        val latestPump = pump.copy(id = "later", time = at("01T11:05"))
        assertEquals(at("01T14:05"), schedule(interval, Kind.PUMP, listOf(meal, latestPump, pump), now, zone).time)
    }

    @Test fun intervalRemindersStartAtTheDisplayedMinuteForEveryKind() {
        val recordTime = at("01T10:26:51.018")
        val due = at("01T12:52")
        val rule = Rule(Mode.INTERVAL, minutes = 146)
        for (kind in Kind.entries) {
            val entry = if (kind == Kind.SLEEP) Entry("record", kind, recordTime - 60_000, end = recordTime)
                else Entry("record", kind, recordTime)
            assertEquals(Schedule(Due.UPCOMING, due, entry), schedule(rule, kind, listOf(entry), due - 1, zone))
            assertEquals(Schedule(Due.DUE, due, entry), schedule(rule, kind, listOf(entry), due, zone))
        }
    }

    @Test fun intervalFromAnInitialTimeAlignsAcrossMidnight() {
        val initial = at("01T23:59:59.999")
        val rule = Rule(Mode.INTERVAL, minutes = 1, initial = initial)
        assertEquals(Schedule(Due.UPCOMING, at("02T00:00")), schedule(rule, Kind.MEAL, emptyList(), initial, zone))
    }

    @Test fun missingOrOverdueRecordsDoNotCreateAnUpcomingReminder() {
        val now = at("01T15:00")
        assertEquals(Due.WAITING, schedule(interval, Kind.PUMP, listOf(bottle), now, zone).state)
        assertEquals(Due.DUE, schedule(interval, Kind.PUMP, listOf(meal), now, zone).state)
        assertEquals(at("01T18:00"), schedule(interval.copy(initial = now), Kind.PUMP, emptyList(), now, zone).time)
    }

    @Test fun activeSleepSuppressesFixedAndIntervalSleepRemindersWithoutChangingRules() {
        val now = at("01T15:00")
        val fixed = Rule(Mode.FIXED, fixedMinute = 21 * 60)
        val sleep = Entry("nap", Kind.SLEEP, at("01T10:00"), end = at("01T11:00"))
        for (rule in listOf(fixed, interval)) {
            val args = listOf(sleep)
            assertEquals(Schedule(Due.WAITING), schedule(rule, Kind.SLEEP, args, now, zone, at("01T14:30")))
            assertEquals(schedule(rule, Kind.SLEEP, args, now, zone),
                schedule(rule, Kind.SLEEP, args, now, zone, 0))
        }
    }

    @Test fun sleepSuppressionLeavesOtherRemindersAndDisabledRulesAlone() {
        val now = at("01T11:10")
        for (kind in listOf(Kind.MEAL, Kind.DIAPER, Kind.PUMP)) {
            assertEquals(schedule(interval, kind, listOf(meal, pump), now, zone),
                schedule(interval, kind, listOf(meal, pump), now, zone, at("01T11:00")))
            assertEquals(false, sleepReminderSuppressed(kind, at("01T11:00")))
        }
        assertEquals(Schedule(Due.OFF), schedule(Rule(), Kind.SLEEP, emptyList(), now, zone, now))
        assertEquals(true, sleepReminderSuppressed(Kind.SLEEP, now))
        assertEquals(false, sleepReminderSuppressed(Kind.SLEEP, 0))
    }

    @Test fun wakingRestoresIntervalFromNewWakeAndCancellationKeepsOriginalBasis() {
        val now = at("01T15:00")
        val previous = Entry("nap", Kind.SLEEP, at("01T10:00"), end = at("01T11:00"))
        assertEquals(Due.DUE, schedule(interval, Kind.SLEEP, listOf(previous), now, zone, 0).state)
        val finished = Entry("later", Kind.SLEEP, at("01T14:00"), end = now)
        assertEquals(at("01T18:00"), schedule(interval, Kind.SLEEP, listOf(previous, finished), now, zone, 0).time)
    }

    @Test fun sleepShorterThanFifteenMinutesIsNotRecordable() {
        val start = at("01T10:00")
        assertEquals(false, isRecordableSleep(start, start + 14 * 60_000 + 59_999))
        assertEquals(true, isRecordableSleep(start, start + 15 * 60_000))
        assertEquals(true, isRecordableSleep(start, start + 16 * 60_000))
    }

    @Test fun overlappingSleepFindsActualConflictAndIgnoresAdjacentOrEditedRecord() {
        val sleep = Entry("saved", Kind.SLEEP, at("01T05:30"), end = at("01T07:40"))
        assertEquals(sleep, overlappingSleep(listOf(sleep), at("01T05:33"), at("01T07:52")))
        assertEquals(null, overlappingSleep(listOf(sleep), at("01T07:40"), at("01T08:00")))
        assertEquals(null, overlappingSleep(listOf(sleep), at("01T05:00"), at("01T05:30")))
        assertEquals(null, overlappingSleep(listOf(sleep), at("01T05:33"), at("01T07:52"), "saved"))
        assertEquals(null, overlappingSleep(listOf(sleep.copy(kind = Kind.MEAL)), at("01T05:33"), at("01T07:52")))
        assertEquals(null, overlappingSleep(listOf(sleep), at("02T05:33"), at("02T07:52")))
    }

    @Test fun fixedReminderUsesSelectedWeekdaysAndIgnoresRecords() {
        val wednesday = Rule(Mode.FIXED, fixedMinute = 21 * 60, weekdays = 1 shl 2)
        assertEquals(at("02T21:00"), schedule(wednesday, Kind.PUMP, listOf(meal, pump), at("01T11:00"), zone).time)
        assertEquals(at("09T21:00"), schedule(wednesday, Kind.PUMP, emptyList(), at("02T21:00"), zone).time)
    }

    @Test fun changingSideStopsPreviousTimerAndPauseStopsAccumulation() {
        val active = NursingTimer().toggle(1, 10_000).toggle(2, 25_000)
        assertEquals(15L, active.seconds(1, 30_000))
        assertEquals(5L, active.seconds(2, 30_000))
        val paused = active.toggle(2, 35_000)
        assertEquals(10L, paused.seconds(2, 60_000))
    }
}
