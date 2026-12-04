package com.xiaoya.journal

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

internal fun routineMinuteAt(y: Float, top: Float, height: Float): Int {
    if (!y.isFinite() || !top.isFinite() || !height.isFinite() || height <= 0f) return 0
    return (((y - top) / height).coerceIn(0f, 1f) * 1440).roundToInt()
}

internal fun routineTimeLabel(minute: Int): String {
    val bounded = minute.coerceIn(0, 1440)
    return "${(bounded / 60).toString().padStart(2, '0')}:${(bounded % 60).toString().padStart(2, '0')}"
}

internal data class RoutineMark(
    val id: String, val kind: Kind, val day: LocalDate,
    val fromMinute: Float, val toMinute: Float, val ongoing: Boolean = false,
)

internal fun routineMarks(entries: List<Entry>, days: List<LocalDate>, zone: ZoneId, now: Long,
    sleeping: Long = 0): List<RoutineMark> {
    fun minute(time: Long, day: LocalDate): Float = when {
        time <= startOf(day, zone) -> 0f
        time >= startOf(day.plusDays(1), zone) -> 1440f
        else -> Instant.ofEpochMilli(time).atZone(zone).toLocalTime().toSecondOfDay() / 60f
    }
    val result = mutableListOf<RoutineMark>()
    for (day in days) {
        val start = startOf(day, zone)
        val end = startOf(day.plusDays(1), zone)
        for (entry in entries) {
            val finish = when {
                entry.kind == Kind.SLEEP -> entry.end
                entry.kind == Kind.MEAL && entry.nursing > 0 -> entry.time + entry.nursing * 1000
                else -> entry.time
            }
            if (finish > entry.time) {
                if (entry.time < end && finish > start && entry.time <= now) {
                    val from = minute(maxOf(start, entry.time), day)
                    result += RoutineMark(entry.id, entry.kind, day, from,
                        minute(minOf(finish, end, now), day).coerceAtLeast(from))
                }
            } else if (entry.time in start until end && entry.time <= now) {
                val at = minute(entry.time, day)
                result += RoutineMark(entry.id, entry.kind, day, at, at)
            }
        }
        if (sleeping > 0 && sleeping < minOf(now, end) && now > start) {
            val from = minute(maxOf(start, sleeping), day)
            result += RoutineMark("active-sleep", Kind.SLEEP, day, from,
                minute(minOf(now, end), day).coerceAtLeast(from), ongoing = true)
        }
    }
    return result
}
