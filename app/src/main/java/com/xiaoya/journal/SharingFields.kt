package com.xiaoya.journal

import org.json.JSONArray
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