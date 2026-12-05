package com.xiaoya.journal

internal data class RecentCareTiming(val sleeping: Boolean, val minutes: Long?)

internal fun recentCareTiming(kind: Kind, last: Entry?, sleeping: Long, now: Long): RecentCareTiming {
    val active = kind == Kind.SLEEP && sleeping > 0
    val basis = if (active) sleeping else last?.eventTime
    return RecentCareTiming(active, basis?.let { (now - it).coerceAtLeast(0) / 60_000 })
}
