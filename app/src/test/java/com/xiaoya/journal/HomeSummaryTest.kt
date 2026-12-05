package com.xiaoya.journal

import org.junit.Assert.*
import org.junit.Test

class HomeSummaryTest {
    private val now = 10_000_000L
    private val saved = Entry("nap", Kind.SLEEP, now - 8 * 3600_000, end = now - 6 * 3600_000)

    @Test fun activeSleepShowsElapsedFromStartNotPreviousWake() {
        assertEquals(RecentCareTiming(true, 35), recentCareTiming(Kind.SLEEP, saved, now - 35 * 60_000, now))
        assertEquals(RecentCareTiming(true, 35), recentCareTiming(Kind.SLEEP, null, now - 35 * 60_000, now))
        assertEquals(RecentCareTiming(true, 80), recentCareTiming(Kind.SLEEP, saved, now - 80 * 60_000, now))
    }

    @Test fun completedSleepReturnsToTimeSinceWakeAndEmptyStateIsPreserved() {
        assertEquals(RecentCareTiming(false, 360), recentCareTiming(Kind.SLEEP, saved, 0, now))
        assertEquals(RecentCareTiming(false, null), recentCareTiming(Kind.SLEEP, null, 0, now))
        val justSaved = saved.copy(end = now)
        assertEquals(RecentCareTiming(false, 0), recentCareTiming(Kind.SLEEP, justSaved, 0, now))
    }

    @Test fun sleepTimerDoesNotChangeOtherCardsOrProduceNegativeElapsedTime() {
        val meal = Entry("meal", Kind.MEAL, now - 50 * 60_000)
        assertEquals(RecentCareTiming(false, 50), recentCareTiming(Kind.MEAL, meal, now - 35 * 60_000, now))
        assertEquals(RecentCareTiming(false, null), recentCareTiming(Kind.DIAPER, null, now - 35 * 60_000, now))
        assertEquals(RecentCareTiming(true, 0), recentCareTiming(Kind.SLEEP, saved, now + 1000, now))
    }

    @Test fun nursingTotalsUseHoursAndMinutesAtOneHourWithoutChangingRecordedDuration() {
        assertEquals("0 分", sleepSummary(0))
        assertEquals("59 分", sleepSummary(3599))
        assertEquals("1 小时 0 分", sleepSummary(3600))
        assertEquals("1 小时 31 分", sleepSummary(91 * 60))
        assertEquals("2 小时 5 分", sleepSummary(125 * 60))
    }
}
