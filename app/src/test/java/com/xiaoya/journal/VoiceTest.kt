package com.xiaoya.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTest {
    private val now = 1_800_000_000_000L
    private fun parse(text: String, sleeping: Long = 0) = parseVoiceCommand(text, now, sleeping) { "id-${counter++}" }
    private var counter = 0

    @Test fun parsesBottleFeedWithDigitsAndChineseNumerals() {
        val result = parse("小芽小芽，帮我记一笔60毫升喂奶记录")
        assertEquals(1, result.entries.size)
        val entry = result.entries.single()
        assertEquals(Kind.MEAL, entry.kind)
        assertEquals(60, entry.formula)
        assertEquals(0, entry.breast)
        assertEquals(0L, entry.nursing)
        assertEquals(now, entry.time)
        assertTrue(result.issues.isEmpty())

        val chinese = parse("喂了一百二十毫升奶粉").entries.single()
        assertEquals(120, chinese.formula)
    }

    @Test fun distinguishesExpressedMilkFromFormula() {
        assertEquals(60, parse("母乳瓶喂60毫升").entries.single().breast)
        assertEquals(0, parse("母乳瓶喂60毫升").entries.single().formula)
        assertEquals(90, parse("瓶喂 90 ml").entries.single().formula)
    }

    @Test fun parsesNursingMinutesAndSides() {
        val total = parse("亲喂20分钟").entries.single()
        assertEquals(Kind.MEAL, total.kind)
        assertEquals(1200L, total.nursing)
        assertEquals(0L, total.left)

        val sides = parse("亲喂，左边10分钟，右边5分钟").entries.single()
        assertEquals(600L, sides.left)
        assertEquals(300L, sides.right)
        assertEquals(900L, sides.nursing)
    }

    @Test fun mergesMixedFeedIntoOneMealEntry() {
        val entries = parse("亲喂15分钟，又喝了60毫升奶粉").entries
        val entry = entries.single()
        assertEquals(900L, entry.nursing)
        assertEquals(60, entry.formula)
    }

    @Test fun sleepDurationBecomesFinishedRecordEndingNow() {
        val result = parse("宝宝睡了1小时30分")
        val entry = result.entries.single()
        assertEquals(Kind.SLEEP, entry.kind)
        assertEquals(now, entry.end)
        assertEquals(now - 5_400_000L, entry.time)

        val half = parse("睡了半小时").entries.single()
        assertEquals(now - 1_800_000L, half.time)

        val minutes = parse("睡了九十分钟").entries.single()
        assertEquals(now - 5_400_000L, minutes.time)
    }

    @Test fun wakingWithActiveTimerProposesFinishedSleep() {
        val start = now - 3_600_000L
        val result = parse("醒了", sleeping = start)
        val entry = result.entries.single()
        assertEquals(Kind.SLEEP, entry.kind)
        assertEquals(start, entry.time)
        assertEquals(now, entry.end)
        assertTrue(result.finishesSleep)

        val noTimer = parse("醒了")
        assertTrue(noTimer.entries.isEmpty())
        assertFalse(noTimer.finishesSleep)
        assertTrue(noTimer.issues.single().contains("没有睡眠计时"))
    }

    @Test fun missingSleepDurationExplainsInsteadOfGuessing() {
        val result = parse("宝宝睡了")
        assertTrue(result.entries.isEmpty())
        assertTrue(result.issues.single().contains("睡了 1 小时"))
    }

    @Test fun parsesDiaperTypes() {
        assertEquals(1, parse("尿了").entries.single().value)
        assertEquals(2, parse("拉了").entries.single().value)
        assertEquals(2, parse("宝宝拉便便了").entries.single().value)
        assertEquals(3, parse("又尿又拉").entries.single().value)
        assertEquals(Kind.DIAPER, parse("拉了").entries.single().kind)
    }

    @Test fun bareDiaperChangeAsksForDetailWithoutInventingType() {
        val result = parse("换了尿布")
        assertTrue(result.entries.isEmpty())
        assertTrue(result.issues.single().contains("尿了"))
    }

    @Test fun parsesPumpingSeparatelyFromFeeding() {
        val entry = parse("吸奶60毫升").entries.single()
        assertEquals(Kind.PUMP, entry.kind)
        assertEquals(60, entry.value)
        assertTrue(parse("吸奶").entries.single().value == 0)
    }

    @Test fun relativeTimeMovesRecordTimeBack() {
        val result = parse("20分钟前拉了")
        val entry = result.entries.single()
        assertEquals(Kind.DIAPER, entry.kind)
        assertEquals(now - 1_200_000L, entry.time)
    }

    @Test fun multipleIntentsBecomeSeparateEntries() {
        val result = parse("喂了60毫升奶粉，然后拉了")
        assertEquals(2, result.entries.size)
        assertEquals(setOf(Kind.MEAL, Kind.DIAPER), result.entries.map { it.kind }.toSet())
        assertEquals(60, result.entries.first { it.kind == Kind.MEAL }.formula)
        assertEquals(2, result.entries.first { it.kind == Kind.DIAPER }.value)
    }

    @Test fun unrecognizedSpeechSuggestsExamples() {
        val result = parse("今天天气不错")
        assertTrue(result.entries.isEmpty())
        assertTrue(result.issues.single().contains("喂了 60 毫升奶粉"))
    }
}
