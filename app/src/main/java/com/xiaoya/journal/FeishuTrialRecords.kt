package com.xiaoya.journal

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Structured fixtures only. This code never receives the phone's local journal. */
internal object FeishuTrialRecords {
    const val ID = "记录编号"
    private const val KIND = "类型"
    private const val START = "发生时间"
    private const val END = "醒来时间"
    private const val NOTE = "备注"
    private val quantities = listOf("亲喂秒数", "左侧秒数", "右侧秒数", "母乳瓶喂 mL", "奶粉 mL", "尿布类型", "吸奶量 mL")
    private val fields = linkedMapOf(ID to 1, KIND to 1, START to 5, END to 5).apply {
        quantities.forEach { put(it, 2) }
        put(NOTE, 1)
    }

    fun tableName(year: Int) = "小芽手记试用 $year 四类记录"

    fun schema() = JSONArray().apply {
        fields.forEach { (name, type) ->
            val field = JSONObject().put("field_name", name).put("type", type)
            if (type == 5) field.put("property", JSONObject().put("date_formatter", "yyyy/MM/dd HH:mm").put("auto_fill", false))
            put(field)
        }
    }

    fun examples(base: String, year: Int): List<Entry> {
        require(year in 1000..9999)
        val start = LocalDate.of(year - 1, 12, 31).atTime(23, 45)
            .atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        fun entry(kind: Kind, time: Long) = Entry(fixtureId(base, year, kind), kind, time, note = "虚构测试数据")
        return listOf(
            entry(Kind.MEAL, start + 3_600_000).copy(nursing = 481, left = 301, right = 180, breast = 30, formula = 40),
            entry(Kind.SLEEP, start).copy(end = start + 4_500_000),
            entry(Kind.DIAPER, start + 4_800_000).copy(value = 3),
            entry(Kind.PUMP, start + 5_400_000).copy(value = 75),
        )
    }

    fun encode(entry: Entry): JSONObject = JSONObject().put(ID, entry.id).put(KIND, entry.kind.label)
        .put(START, entry.time).put(NOTE, entry.note).apply {
            when (entry.kind) {
                Kind.MEAL -> put(quantities[0], entry.nursing).put(quantities[1], entry.left)
                    .put(quantities[2], entry.right).put(quantities[3], entry.breast).put(quantities[4], entry.formula)
                Kind.SLEEP -> put(END, entry.end)
                Kind.DIAPER -> put(quantities[5], entry.value)
                Kind.PUMP -> put(quantities[6], entry.value)
            }
        }

    fun query(entries: List<Entry>): JSONObject = JSONObject().put("field_names", JSONArray(fields.keys.toList()))
        .put("filter", JSONObject().put("conjunction", "or").put("conditions", JSONArray().apply {
            entries.forEach { entry -> put(JSONObject().put("field_name", ID).put("operator", "is")
                .put("value", JSONArray().put(entry.id))) }
        }))

    fun verifyRows(data: JSONObject, expected: List<Entry>): Set<String> {
        if (data.getBoolean("has_more")) throw FeishuTrialMismatch()
        val items = data.optJSONArray("items")
        if (items == null && data.has("items") && !data.isNull("items")) throw FeishuTrialMismatch()
        val byId = expected.associateBy(Entry::id)
        val found = mutableSetOf<String>()
        for (i in 0 until (items?.length() ?: 0)) {
            val row = items!!.getJSONObject(i).getJSONObject("fields")
            val id = row.text(ID)
            val entry = byId[id] ?: throw FeishuTrialMismatch()
            if (!found.add(id)) throw FeishuTrialMismatch()
            val wanted = encode(entry)
            fields.forEach { (key, type) ->
                if (!wanted.has(key)) {
                    if (!row.isNull(key)) throw FeishuTrialMismatch()
                } else if (type == 1) {
                    if (row.text(key) != wanted.getString(key)) throw FeishuTrialMismatch()
                } else {
                    val number = row.opt(key) as? Number ?: throw FeishuTrialMismatch()
                    if (number.toLong() != wanted.getLong(key) || number.toDouble() != number.toLong().toDouble()) throw FeishuTrialMismatch()
                }
            }
        }
        return found
    }

    fun decode(row: JSONObject, recordId: String): Entry {
        val kind = Kind.entries.singleOrNull { it.label == row.text(KIND) } ?: throw SharingFormatError()
        fun number(key: String): Long {
            val value = row.opt(key) as? Number ?: throw SharingFormatError()
            val result = value.toLong()
            if (result.toDouble() != value.toDouble()) throw SharingFormatError()
            return result
        }
        fun integer(index: Int) = Math.toIntExact(number(quantities[index]))
        val entry = Entry(recordId, kind, number(START), note = if (row.isNull(NOTE)) "" else row.text(NOTE))
        return when (kind) {
            Kind.MEAL -> entry.copy(nursing = number(quantities[0]), left = number(quantities[1]), right = number(quantities[2]),
                breast = integer(3), formula = integer(4))
            Kind.SLEEP -> entry.copy(end = number(END))
            Kind.DIAPER -> entry.copy(value = integer(5))
            Kind.PUMP -> entry.copy(value = integer(6))
        }
    }

    fun JSONObject.text(key: String): String = when (val value = opt(key)) {
        is String -> value
        is JSONArray -> (0 until value.length()).joinToString("") { value.getJSONObject(it).getString("text") }
        else -> throw FeishuTrialMismatch()
    }

    private fun fixtureId(base: String, year: Int, kind: Kind): String {
        // Keep the same Feishu client_token on retries, even after an interrupted batch.
        val digest = MessageDigest.getInstance("SHA-256").digest("xiaoya-fixture-v1:$base:$year:${kind.name}".toByteArray())
        digest[6] = ((digest[6].toInt() and 15) or 64).toByte()
        digest[8] = ((digest[8].toInt() and 63) or 128).toByte()
        val bytes = ByteBuffer.wrap(digest)
        return UUID(bytes.long, bytes.long).toString()
    }
}

internal class FeishuTrialMismatch : IOException()
