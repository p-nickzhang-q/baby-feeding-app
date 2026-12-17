package com.xiaoya.journal

import java.util.UUID

internal data class VoiceResult(
    val entries: List<Entry>,
    val issues: List<String> = emptyList(),
    val finishesSleep: Boolean = false,
)

private val chineseNumeral = Regex("[零〇一二两三四五六七八九十百]+")
private val halfHours = Regex("([0-9零〇一二两三四五六七八九十百]+)个半(?:小时|钟头)")
private val agoPattern = Regex("(\\d+)(分钟|小时|秒)前")
private val sideLeft = Regex("左(?:侧|边)?(\\d+)(?:分钟|分)")
private val sideRight = Regex("右(?:侧|边)?(\\d+)(?:分钟|分)")
private val hoursMinutes = Regex("(\\d+)小时(?:(\\d+)分钟?)?")
private val minutesOnly = Regex("(\\d+)分钟")
private val halfHourToken = Regex("(\\d+)个小时")
private val volumePattern = Regex("(\\d+(?:\\.\\d+)?)毫升")
private val filler = Regex("小芽|帮我|帮忙|请|给我|宝宝|宝贝|孩子|记一笔|记一下|记下|记录一下|记录|一下|嗯|呃|那个")
private val clauseBreaks = Regex("[，,。.；;！!？?、\\n]")
private val clauseJoiners = Regex("然后|还有|另外|接着")

private fun chineseDigit(c: Char): Int? = when (c) {
    '零', '〇' -> 0
    '一' -> 1
    '二', '两' -> 2
    '三' -> 3
    '四' -> 4
    '五' -> 5
    '六' -> 6
    '七' -> 7
    '八' -> 8
    '九' -> 9
    else -> null
}

internal fun parseChineseNumber(text: String): Int? {
    if (text.isEmpty()) return null
    var total = 0
    var number = 0
    var afterHundred = false
    var tensAfterHundred = false
    for (c in text) {
        when (c) {
            '十' -> {
                total += (if (number == 0) 1 else number) * 10
                number = 0
                if (afterHundred) tensAfterHundred = true
            }
            '百' -> {
                if (number == 0) return null
                total += number * 100
                number = 0
                afterHundred = true
            }
            else -> {
                val digit = chineseDigit(c) ?: return null
                number = number * 10 + digit
            }
        }
    }
    // 一百二 is colloquially 120, not 102.
    if (afterHundred && number in 1..9 && !tensAfterHundred) return total + number * 10
    return total + number
}

private fun numberValue(token: String): Int? = token.toIntOrNull() ?: parseChineseNumber(token)

private fun normalizeVoiceText(raw: String): String {
    val ascii = buildString {
        for (c in raw) {
            when {
                c in '０'..'９' -> append('0' + (c - '０'))
                c.isWhitespace() -> {}
                else -> append(c.lowercaseChar())
            }
        }
    }
    var text = ascii
        .replace("ml", "毫升")
        .replace("钟头", "小时")
        .replace("个小时", "小时")
        .replace("mins", "分钟")
    text = halfHours.replace(text) { m ->
        val hours = numberValue(m.groupValues[1])
        if (hours == null) m.value else "${hours * 60 + 30}分钟"
    }
    text = text.replace(halfHourToken, "30分钟").replace("半小时", "30分钟")
    text = chineseNumeral.replace(text) { m -> parseChineseNumber(m.value)?.toString() ?: m.value }
    return text
}

private fun findDuration(text: String): Long? {
    hoursMinutes.find(text)?.let { m ->
        val hours = m.groupValues[1].toLongOrNull() ?: return@let
        val minutes = m.groupValues[2].let { it.ifEmpty { "0" } }.toLongOrNull() ?: 0
        if (hours in 0..48 && minutes in 0..59) return hours * 3600 + minutes * 60
    }
    minutesOnly.find(text)?.let { return it.groupValues[1].toLong() * 60 }
    return null
}

private fun findVolume(text: String): Int? =
    volumePattern.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.let { kotlin.math.round(it).toInt() }

private fun findAgo(text: String): Long {
    val m = agoPattern.find(text) ?: return 0
    val value = m.groupValues[1].toLongOrNull() ?: return 0
    return when (m.groupValues[2]) {
        "小时" -> value * 3_600_000
        "分钟" -> value * 60_000
        else -> value * 1000
    }
}

private fun classify(clause: String): Kind? {
    if (Regex("吸奶|吸出|吸了\\d+毫升").containsMatchIn(clause)) return Kind.PUMP
    if (clause.contains("睡") || clause.contains("醒")) return Kind.SLEEP
    if (Regex("尿|便|拉|臭臭|粑").containsMatchIn(clause)) return Kind.DIAPER
    if (Regex("喂|奶|毫升|喝|吃|(?:左|右)(?:侧|边)?\\d+(?:分钟|分)").containsMatchIn(clause)) return Kind.MEAL
    return null
}

private data class MealTotals(
    var nursing: Long = 0,
    var left: Long = 0,
    var right: Long = 0,
    var breast: Int = 0,
    var formula: Int = 0,
    var time: Long = 0,
    var touched: Boolean = false,
)

internal fun parseVoiceCommand(raw: String, now: Long, sleeping: Long = 0,
    newId: () -> String = { UUID.randomUUID().toString() }): VoiceResult {
    val text = normalizeVoiceText(raw).replace(filler, "")
    val clauses = text.split(clauseBreaks).flatMap { it.split(clauseJoiners) }.map { it.trim() }.filter { it.isNotEmpty() }
    val entries = mutableListOf<Entry>()
    val issues = mutableListOf<String>()
    val meal = MealTotals(time = now)
    var finishesSleep = false
    var diaperMissing = false
    val mealIssues = mutableListOf<String>()

    fun flushMeal() {
        if (!meal.touched) return
        entries.add(Entry(newId(), Kind.MEAL, meal.time, nursing = meal.nursing,
            left = meal.left, right = meal.right, breast = meal.breast, formula = meal.formula))
        meal.touched = false
    }

    clauses.forEach { clause ->
        val kind = classify(clause) ?: return@forEach
        val ago = findAgo(clause)
        val body = clause.replace(agoPattern, "")
        val time = now - ago
        when (kind) {
            Kind.MEAL -> {
                val volume = findVolume(body)
                val nurseWords = body.contains("亲喂") || body.contains("吃奶") || (body.contains("母乳") && volume == null)
                val left = sideLeft.find(body)?.groupValues?.get(1)?.toLongOrNull()?.times(60)
                val right = sideRight.find(body)?.groupValues?.get(1)?.toLongOrNull()?.times(60)
                val duration = findDuration(body)
                var got = false
                var specificIssue = false
                if (volume != null && volume in 1..2000) {
                    if (body.contains("母乳")) meal.breast += volume else meal.formula += volume
                    got = true
                }
                if (nurseWords || left != null || right != null) {
                    when {
                        left != null || right != null -> {
                            val l = left ?: 0
                            val r = right ?: 0
                            meal.left += l
                            meal.right += r
                            meal.nursing += l + r
                            got = true
                        }
                        duration != null && duration in 1..86_400 -> {
                            meal.nursing += duration
                            got = true
                        }
                        else -> {
                            mealIssues.add("亲喂要带上时长，比如“亲喂 15 分钟”")
                            specificIssue = true
                        }
                    }
                }
                if (got) {
                    meal.touched = true
                    meal.time = minOf(meal.time, time)
                } else if (volume != null) {
                    mealIssues.add("奶量请在 1–2000 毫升之间")
                } else if (volume == null && !specificIssue) {
                    mealIssues.add("没听出奶量或时长，比如“喂了 60 毫升奶粉”")
                }
            }
            Kind.SLEEP -> {
                val duration = findDuration(body)
                when {
                    duration != null && duration in 60..86_400 ->
                        entries.add(Entry(newId(), Kind.SLEEP, now - duration * 1000, end = now))
                    body.contains("醒") && sleeping > 0 -> {
                        entries.add(Entry(newId(), Kind.SLEEP, sleeping, end = now))
                        finishesSleep = true
                    }
                    body.contains("醒") -> issues.add("现在没有睡眠计时；补记睡眠请说“睡了 1 小时”")
                    else -> issues.add("睡眠要带上多久，比如“睡了 1 小时 30 分”；要现在开始睡，请点“记睡眠”")
                }
            }
            Kind.DIAPER -> {
                val stripped = body.replace(Regex("尿布|尿片|尿不湿|尿裤"), "")
                val wet = stripped.contains("尿") || stripped.contains("湿")
                val dirty = Regex("便|拉|臭臭|粑").containsMatchIn(stripped)
                when {
                    wet && dirty -> entries.add(Entry(newId(), Kind.DIAPER, time, value = 3))
                    dirty -> entries.add(Entry(newId(), Kind.DIAPER, time, value = 2))
                    wet -> entries.add(Entry(newId(), Kind.DIAPER, time, value = 1))
                    else -> diaperMissing = true
                }
            }
            Kind.PUMP -> entries.add(Entry(newId(), Kind.PUMP, time, value = findVolume(body) ?: 0))
        }
    }
    if (meal.touched) flushMeal() else issues.addAll(mealIssues)
    if (diaperMissing && entries.none { it.kind == Kind.DIAPER }) {
        issues.add("尿布要说“尿了”“拉了”或“又尿又拉”")
    }
    if (entries.isEmpty() && issues.isEmpty()) {
        issues.add("没听出要记什么，可以说“喂了 60 毫升奶粉”“亲喂 15 分钟”“睡了 1 小时”或“拉了”")
    }
    return VoiceResult(entries.sortedBy(Entry::time), issues, finishesSleep)
}
