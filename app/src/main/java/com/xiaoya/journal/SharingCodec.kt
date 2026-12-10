package com.xiaoya.journal

import org.json.JSONArray
import org.json.JSONObject

internal fun Entry.toLocalJson() = JSONObject().put("id", id).put("kind", kind.name).put("time", time).put("end", end)
    .put("nursing", nursing).put("left", left).put("right", right).put("breast", breast)
    .put("formula", formula).put("value", value).put("note", note)

internal fun JSONObject.toLocalEntry() = Entry(getString("id"), Kind.valueOf(getString("kind")), getLong("time"), optLong("end"),
    optLong("nursing"), optLong("left"), optLong("right"), optInt("breast"), optInt("formula"), optInt("value"), optString("note"))

internal fun Growth.toLocalJson() = JSONObject().put("id", id).put("day", day)
    .put("weight", weightG ?: JSONObject.NULL).put("height", heightMm ?: JSONObject.NULL).put("note", note)

internal fun JSONObject.toLocalGrowth() = Growth(getString("id"), getInt("day"),
    if (isNull("weight")) null else getInt("weight"),
    if (isNull("height")) null else getInt("height"),
    optString("note"))

internal fun JournalSharing.encode() = JSONObject().put("version", 1).put("base", target.base).put("app", target.app)
    .put("pending", JSONArray(pending)).put("revisions", JSONArray(revisions.values.map { rev ->
        JSONObject().put("id", rev.id).put("record", rev.recordId).put("year", rev.year)
            .put("parents", JSONArray(rev.parents.toList())).put("entry", rev.entry?.toLocalJson() ?: JSONObject.NULL)
            .put("growth", rev.growth?.toLocalJson() ?: JSONObject.NULL)
    })).toString()

internal fun decodeSharing(raw: String): JournalSharing {
    val json = JSONObject(raw)
    if (json.getInt("version") != 1) throw SharingFormatError()
    val items = json.getJSONArray("revisions")
    val revisions = buildMap {
        repeat(items.length()) { index ->
            val row = items.getJSONObject(index)
            val change = JournalRevision(row.getString("id"), row.getString("record"), row.getInt("year"),
                row.getJSONArray("parents").strings().toSet(),
                row.get("entry").let { if (it == JSONObject.NULL) null else (it as JSONObject).toLocalEntry() },
                row.opt("growth").let { if (it is JSONObject) it.toLocalGrowth() else null })
            if (put(change.id, change) != null) throw SharingFormatError()
        }
    }
    return JournalSharing(SharingTarget(json.getString("base"), json.getString("app")), revisions, json.getJSONArray("pending").strings())
}

private fun JSONArray.strings() = List(length()) { getString(it) }