package com.xiaoya.journal

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal class LocalJournal(context: Context) {
    private val prefs = context.getSharedPreferences("journal", Context.MODE_PRIVATE)
    var entries by mutableStateOf(readEntries())
        private set
    var rules by mutableStateOf(Kind.entries.associateWith(::readRule))
        private set
    var sleeping by mutableStateOf(prefs.getLong("sleeping", 0))
        private set
    // 0 follows the system, 1 is light, 2 is dark.
    var theme by mutableStateOf(prefs.getInt("theme", 0))
        private set

    fun put(entry: Entry, finishSleep: Boolean = false) = write(entries.filterNot { it.id == entry.id } + entry, finishSleep)
    fun delete(entry: Entry) = write(entries.filterNot { it.id == entry.id })
    private fun write(next: List<Entry>, finishSleep: Boolean = false): Boolean {
        val data = JSONArray()
        next.forEach { e ->
            data.put(JSONObject().put("id", e.id).put("kind", e.kind.name).put("time", e.time).put("end", e.end)
                .put("nursing", e.nursing).put("left", e.left).put("right", e.right).put("breast", e.breast)
                .put("formula", e.formula).put("value", e.value).put("note", e.note))
        }
        val editor = prefs.edit().putString("entries", data.toString())
        if (finishSleep) editor.remove("sleeping")
        if (!editor.commit()) return false
        entries = next
        if (finishSleep) sleeping = 0
        return true
    }
    private fun readEntries(): List<Entry> = runCatching {
        val data = JSONArray(prefs.getString("entries", "[]"))
        (0 until data.length()).mapNotNull { i ->
            runCatching {
                val e = data.getJSONObject(i)
                Entry(e.getString("id"), Kind.valueOf(e.getString("kind")), e.getLong("time"), e.optLong("end"),
                    e.optLong("nursing"), e.optLong("left"), e.optLong("right"), e.optInt("breast"), e.optInt("formula"),
                    e.optInt("value"), e.optString("note"))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
    private fun readRule(kind: Kind): Rule = runCatching {
        val json = JSONObject(prefs.getString("rule_${kind.name}", null) ?: "{}")
        Rule(Mode.valueOf(json.optString("mode", "OFF")), json.optInt("minutes", 180), json.optInt("fixed", 1260),
            json.optInt("days", 127), json.optLong("initial"), json.optBoolean("exact"))
    }.getOrDefault(Rule())
    fun putRule(kind: Kind, rule: Rule): Boolean {
        val json = JSONObject().put("mode", rule.mode.name).put("minutes", rule.minutes).put("fixed", rule.fixedMinute)
            .put("days", rule.weekdays).put("initial", rule.initial).put("exact", rule.exact)
        if (!prefs.edit().putString("rule_${kind.name}", json.toString()).commit()) return false
        rules = rules + (kind to rule)
        return true
    }
    fun beginSleep(now: Long): Boolean {
        if (!prefs.edit().putLong("sleeping", now).commit()) return false
        sleeping = now
        return true
    }
    fun changeTheme(value: Int) {
        prefs.edit().putInt("theme", value).apply()
        theme = value
    }
    fun next(kind: Kind, now: Long = System.currentTimeMillis()) = schedule(rules.getValue(kind), kind, entries, now, ZoneId.systemDefault())
}
