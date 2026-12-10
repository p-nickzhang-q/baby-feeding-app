package com.xiaoya.journal

import org.json.JSONArray
import java.time.Instant
import org.json.JSONObject

internal object SharingFields {
    private const val REV = "同步版本"
    private const val PARENTS = "上一版本"
    private const val STATUS = "状态"
    private const val ACTIVE = "有效"
    private const val DELETED = "删除"
    private val extra = listOf(REV, PARENTS, STATUS)
    private fun prefix(trial: Boolean) = if (trial) "小芽手记试用" else "小芽手记"
    fun partition(trial: Boolean) = Regex("${prefix(trial)} ([1-9][0-9]{3}) 共享日记 v1(?:-([2-9]|[1-9][0-9]))?")

    fun tableName(year: Int, part: Int, trial: Boolean): String {
        require(year in 1970..9999 && part in 1..99)
        return "${prefix(trial)} $year 共享日记 v1" + if (part == 1) "" else "-$part"
    }

    private const val KIND = "类型"
    private const val DAY = "测量日期"
    private const val WEIGHT = "体重 kg"
    private const val HEIGHT = "身高 cm"
    private const val GROWTH_KIND = "成长"

    fun growthPartition(trial: Boolean) = Regex("${prefix(trial)} ([1-9][0-9]{3}) 成长 v1(?:-([2-9]|[1-9][0-9]))?")

    fun growthTableName(year: Int, part: Int, trial: Boolean): String {
        require(year in 1970..9999 && part in 1..99)
        return "${prefix(trial)} $year 成长 v1" + if (part == 1) "" else "-$part"
    }

    // Measurements keep their own table so existing diary tables, which have no weight column, stay valid.
    fun growthSchema() = JSONArray().apply {
        put(JSONObject().put("field_name", FeishuTrialRecords.ID).put("type", 1))
        put(JSONObject().put("field_name", KIND).put("type", 1))
        put(JSONObject().put("field_name", DAY).put("type", 5)
            .put("property", JSONObject().put("date_formatter", "yyyy/MM/dd").put("auto_fill", false)))
        put(JSONObject().put("field_name", WEIGHT).put("type", 2))
        put(JSONObject().put("field_name", HEIGHT).put("type", 2))
        put(JSONObject().put("field_name", "备注").put("type", 1))
        extra.forEach { put(JSONObject().put("field_name", it).put("type", 1)) }
    }

    fun encodeGrowth(row: JournalRevision): JSONObject {
        val growth = row.growth ?: throw SharingFormatError()
        return JSONObject().put(FeishuTrialRecords.ID, growth.id).put(KIND, GROWTH_KIND)
            .put(DAY, growth.date.atStartOfDay(growthZone).toInstant().toEpochMilli())
            .put(WEIGHT, growth.weightG?.let { it / 1000.0 } ?: JSONObject.NULL)
            .put(HEIGHT, growth.heightMm?.let { it / 10.0 } ?: JSONObject.NULL)
            .put("备注", growth.note)
            .put(REV, row.id).put(PARENTS, row.parents.sorted().joinToString(","))
            .put(STATUS, if (row.growth == null) DELETED else ACTIVE)
    }

    fun readGrowth(record: JSONObject, year: Int): JournalRevision? = with(FeishuTrialRecords) {
        val fields = record.getJSONObject("fields")
        if (fields.length() == 0) return null
        val id = fields.text(ID)
        val parentList = if (fields.isNull(PARENTS)) emptyList() else fields.text(PARENTS).split(',').filter { it.isNotEmpty() }
        if (parentList.size != parentList.toSet().size) throw SharingFormatError()
        val status = fields.text(STATUS)
        val growth = when (status) {
            ACTIVE -> {
                if (fields.text(KIND) != GROWTH_KIND) throw SharingFormatError()
                val day = Instant.ofEpochMilli(number(fields, DAY)).atZone(growthZone).toLocalDate()
                Growth(id, growthDayOf(day), weightGrams(fields), heightMillimetres(fields),
                    if (fields.isNull("备注")) "" else fields.text("备注"))
            }
            DELETED -> null
            else -> throw SharingFormatError()
        }
        if (growth != null && growth.year != year) throw SharingFormatError()
        JournalRevision(fields.text(REV), id, year, parentList.toSet(), null, growth)
    }

    private fun number(fields: JSONObject, key: String): Long {
        val value = fields.opt(key) as? Number ?: throw SharingFormatError()
        val rounded = Math.round(value.toDouble())
        if (kotlin.math.abs(value.toDouble() - rounded) > 1e-6) throw SharingFormatError()
        return rounded
    }

    private fun weightGrams(fields: JSONObject): Int? {
        if (fields.isNull(WEIGHT)) return null
        val value = fields.opt(WEIGHT) as? Number ?: throw SharingFormatError()
        val grams = Math.round(value.toDouble() * 1000)
        if (kotlin.math.abs(value.toDouble() * 1000 - grams) > 1e-6) throw SharingFormatError()
        return grams.toInt()
    }

    private fun heightMillimetres(fields: JSONObject): Int? {
        if (fields.isNull(HEIGHT)) return null
        val value = fields.opt(HEIGHT) as? Number ?: throw SharingFormatError()
        val mm = Math.round(value.toDouble() * 10)
        if (kotlin.math.abs(value.toDouble() * 10 - mm) > 1e-6) throw SharingFormatError()
        return mm.toInt()
    }

    fun schema() = FeishuTrialRecords.schema().apply {
        extra.forEach { put(JSONObject().put("field_name", it).put("type", 1)) }
    }

    fun encode(row: JournalRevision) = (row.entry?.let(FeishuTrialRecords::encode) ?: JSONObject().put(FeishuTrialRecords.ID, row.recordId))
        .put(REV, row.id).put(PARENTS, row.parents.sorted().joinToString(",")).put(STATUS, if (row.entry == null) DELETED else ACTIVE)

    fun read(record: JSONObject, year: Int): JournalRevision? = with(FeishuTrialRecords) {
        val fields = record.getJSONObject("fields")
        if (fields.length() == 0) return null // Base can create an empty starter row.
        val status = fields.text(STATUS)
        val id = fields.text(ID)
        val parentList = if (fields.isNull(PARENTS)) emptyList() else fields.text(PARENTS).split(',').filter { it.isNotEmpty() }
        if (parentList.size != parentList.toSet().size) throw SharingFormatError()
        val entry = when (status) {
            ACTIVE -> decode(fields, id)
            DELETED -> null
            else -> throw SharingFormatError()
        }
        JournalRevision(fields.text(REV), id, year, parentList.toSet(), entry)
    }

    fun search(id: String) = JSONObject().put("filter", JSONObject().put("conjunction", "and")
        .put("conditions", JSONArray().put(JSONObject().put("field_name", REV).put("operator", "is")
            .put("value", JSONArray().put(id)))))
}