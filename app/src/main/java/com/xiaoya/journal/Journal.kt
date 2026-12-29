package com.xiaoya.journal

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal enum class Kind(val label: String) { MEAL("喂奶"), SLEEP("睡眠"), DIAPER("换尿布"), PUMP("吸奶") }
internal enum class Mode { OFF, FIXED, INTERVAL }
internal enum class Due { OFF, WAITING, UPCOMING, DUE }

internal data class Entry(
    val id: String, val kind: Kind, val time: Long, val end: Long = 0,
    val nursing: Long = 0, val left: Long = 0, val right: Long = 0,
    val breast: Int = 0, val formula: Int = 0, val value: Int = 0, val note: String = "",
) {
    val eventTime: Long get() = if (kind == Kind.SLEEP) end else time
}
internal data class Totals(val meals: Int, val nursing: Long, val breast: Int, val formula: Int, val diapers: Int, val sleep: Long)
internal data class Rule(val mode: Mode = Mode.OFF, val minutes: Int = 180, val fixedMinute: Int = 1260,
                         val weekdays: Int = 127, val initial: Long = 0, val exact: Boolean = false)
internal data class Schedule(val state: Due, val time: Long = 0, val basis: Entry? = null)

internal fun recordOnDate(time: Long, date: LocalDate, zone: ZoneId): Long {
    val at = Instant.ofEpochMilli(time).atZone(zone)
    return ZonedDateTime.ofLocal(date.atTime(at.toLocalTime()), zone, at.offset).toInstant().toEpochMilli()
}

internal fun recordAtTime(time: Long, hour: Int, minute: Int, zone: ZoneId): Long {
    val at = Instant.ofEpochMilli(time).atZone(zone)
    return ZonedDateTime.ofLocal(at.toLocalDate().atTime(hour, minute), zone, at.offset).toInstant().toEpochMilli()
}

internal fun sleepSummary(seconds: Long): String {
    val minutes = seconds / 60
    return if (minutes < 60) "$minutes 分" else "${minutes / 60} 小时 ${minutes % 60} 分"
}

internal const val MIN_SLEEP_DURATION_MS = 15 * 60_000L

internal fun isRecordableSleep(start: Long, end: Long): Boolean = end - start >= MIN_SLEEP_DURATION_MS

internal fun canBeginSleep(entries: List<Entry>, start: Long, now: Long): Boolean =
    start > 0 && start <= now && entries.none {
        it.kind == Kind.SLEEP && it.time <= now && it.end > start
    }

internal fun overlappingSleep(entries: List<Entry>, start: Long, end: Long, excluding: String? = null): Entry? =
    entries.filter { it.kind == Kind.SLEEP && it.id != excluding && it.time < end && it.end > start }
        .minByOrNull(Entry::time)

internal fun startOf(day: LocalDate, zone: ZoneId) = day.atStartOfDay(zone).toInstant().toEpochMilli()
internal fun Entry.overlaps(start: Long, end: Long) = if (kind == Kind.SLEEP) time < end && this.end > start else time in start until end
internal fun totals(entries: List<Entry>, day: LocalDate, zone: ZoneId): Totals {
    val start = startOf(day, zone)
    val end = startOf(day.plusDays(1), zone)
    val rows = entries.filter { it.overlaps(start, end) }
    val meals = rows.filter { it.kind == Kind.MEAL }
    return Totals(meals.size, meals.sumOf { it.nursing }, meals.sumOf { it.breast }, meals.sumOf { it.formula },
        rows.count { it.kind == Kind.DIAPER }, rows.filter { it.kind == Kind.SLEEP }.sumOf { (minOf(end, it.end) - maxOf(start, it.time)) / 1000 })
}
internal fun List<Entry>.latest(kind: Kind) = filter { it.kind == kind }.maxByOrNull(Entry::eventTime)
internal fun anchor(entries: List<Entry>, kind: Kind) = entries.filter {
    it.kind == kind || (kind == Kind.PUMP && it.kind == Kind.MEAL && it.nursing > 0)
}.maxByOrNull(Entry::eventTime)

internal fun sleepReminderSuppressed(kind: Kind, sleeping: Long) = kind == Kind.SLEEP && sleeping > 0

internal fun schedule(rule: Rule, kind: Kind, entries: List<Entry>, now: Long, zone: ZoneId,
    sleeping: Long = 0): Schedule = if (rule.mode != Mode.OFF && sleepReminderSuppressed(kind, sleeping))
    Schedule(Due.WAITING) else when (rule.mode) {
    Mode.OFF -> Schedule(Due.OFF)
    Mode.FIXED -> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val next = (0L..7L).asSequence().map { today.plusDays(it) }
            .filter { rule.weekdays and (1 shl (it.dayOfWeek.value - 1)) != 0 }
            .map { it.atStartOfDay().plusMinutes(rule.fixedMinute.toLong()).atZone(zone).toInstant().toEpochMilli() }
            .firstOrNull { it > now }
        if (next == null) Schedule(Due.WAITING) else Schedule(Due.UPCOMING, next)
    }
    Mode.INTERVAL -> {
        val basis = anchor(entries.filter { it.eventTime <= now }, kind)
        val start = basis?.eventTime ?: rule.initial
        if (start == 0L) Schedule(Due.WAITING) else {
            val whenDue = Instant.ofEpochMilli(start + rule.minutes * 60_000L).atZone(zone)
                .truncatedTo(ChronoUnit.MINUTES).toInstant().toEpochMilli()
            Schedule(if (whenDue > now) Due.UPCOMING else Due.DUE, whenDue, basis)
        }
    }
}

internal data class NursingTimer(val leftMs: Long = 0, val rightMs: Long = 0, val side: Int = 0, val since: Long = 0) {
    fun toggle(next: Int, now: Long): NursingTimer {
        val delta = if (side == 0) 0 else (now - since).coerceAtLeast(0)
        return NursingTimer(leftMs + if (side == 1) delta else 0, rightMs + if (side == 2) delta else 0,
            if (next == side) 0 else next, now)
    }
    fun seconds(which: Int, now: Long): Long = ((if (which == 1) leftMs else rightMs) +
        if (side == which) (now - since).coerceAtLeast(0) else 0) / 1000
}
