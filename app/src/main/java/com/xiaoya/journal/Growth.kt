package com.xiaoya.journal

import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * A measurement of the baby's body, not a care event: it never enters the
 * timeline, daily totals or reminders.
 */
internal data class Growth(
    val id: String,
    val day: Int,                 // epoch day in the family's calendar, so it is timezone-free
    val weightG: Int? = null,
    val heightMm: Int? = null,
    val note: String = "",
) {
    val date: LocalDate get() = LocalDate.ofEpochDay(day.toLong())
    val year: Int get() = date.year
}

internal val growthZone: ZoneId = ZoneId.of("Asia/Shanghai")

// Wide enough for a newborn through adolescence, narrow enough to catch a mistyped unit.
private const val MIN_WEIGHT_G = 200
private const val MAX_WEIGHT_G = 60_000
private const val MIN_HEIGHT_MM = 200
private const val MAX_HEIGHT_MM = 1_500

internal fun Growth.isShareable(): Boolean =
    isJournalUuid(id) && day in 0..47_000 && note.length <= 500 &&
        (weightG == null || weightG in MIN_WEIGHT_G..MAX_WEIGHT_G) &&
        (heightMm == null || heightMm in MIN_HEIGHT_MM..MAX_HEIGHT_MM) &&
        (weightG != null || heightMm != null)

internal fun growthWeightText(grams: Int): String {
    val kg = java.math.BigDecimal(grams).movePointLeft(3).stripTrailingZeros()
    return "${kg.toPlainString()} kg"
}

internal fun growthHeightText(mm: Int): String {
    val cm = java.math.BigDecimal(mm).movePointLeft(1).stripTrailingZeros()
    return "${cm.toPlainString()} cm"
}

internal fun growthDayOf(date: LocalDate): Int = date.toEpochDay().toInt()

internal fun growthToday(now: Long = System.currentTimeMillis()): LocalDate =
    java.time.Instant.ofEpochMilli(now).atZone(growthZone).toLocalDate()

/** Newest first, which is how the list reads. */
internal fun List<Growth>.newestFirst(): List<Growth> = sortedWith(compareByDescending<Growth> { it.day }.thenBy { it.id })

/** The measurement this one is compared against: the newest one strictly before it. */
internal fun previousOf(growth: Growth, all: List<Growth>): Growth? =
    all.filter { it.id != growth.id && it.day < growth.day }
        .maxWithOrNull(compareBy<Growth> { it.day }.thenBy { it.id })

internal fun weightDelta(g: Growth, previous: Growth?): Int? =
    if (g.weightG == null || previous?.weightG == null) null else g.weightG - previous.weightG

internal fun heightDelta(g: Growth, previous: Growth?): Int? =
    if (g.heightMm == null || previous?.heightMm == null) null else g.heightMm - previous.heightMm

internal fun deltaText(value: Int, unit: String): String {
    val sign = if (value > 0) "+" else if (value < 0) "−" else "±"
    val abs = kotlin.math.abs(value)
    return "$sign$abs $unit"
}

/** Parses what the user typed into grams: "6.35", "6.3", "6" all mean kilograms. */
internal fun parseWeightGrams(text: String): Int? {
    val clean = text.trim().removeSuffix("kg").removeSuffix("KG").trim()
    if (clean.isEmpty()) return null
    val value = clean.toBigDecimalOrNull() ?: return null
    // Two decimals is what a baby scale shows; anything finer is a typo, not precision.
    if (value.stripTrailingZeros().scale() > 2) return null
    val grams = value.multiply(java.math.BigDecimal(1000)).toBigIntegerExact().toInt()
    return grams.takeIf { it in MIN_WEIGHT_G..MAX_WEIGHT_G }
}

/** Parses centimetres into millimetres; one decimal is the precision we store. */
internal fun parseHeightMm(text: String): Int? {
    val clean = text.trim().removeSuffix("cm").removeSuffix("CM").trim()
    if (clean.isEmpty()) return null
    val value = clean.toBigDecimalOrNull() ?: return null
    if (value.stripTrailingZeros().scale() > 1) return null
    val mm = value.multiply(java.math.BigDecimal(10)).toBigIntegerExact().toInt()
    return mm.takeIf { it in MIN_HEIGHT_MM..MAX_HEIGHT_MM }
}

internal fun newGrowthId(): String = UUID.randomUUID().toString()
