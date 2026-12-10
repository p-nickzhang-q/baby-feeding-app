package com.xiaoya.journal

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal class LocalJournal(context: Context) {
    private val prefs = context.getSharedPreferences("journal", Context.MODE_PRIVATE)
    private var privateEntries by mutableStateOf(readEntries())
    private var privateGrowth by mutableStateOf(readGrowth())
    private val sharingRaw = prefs.getString("sharing_v1", null)
    var sharing by mutableStateOf(sharingRaw?.let { runCatching { decodeSharing(it) }.getOrNull() })
        private set
    val sharingUnreadable = sharingRaw != null && sharing == null
    var sharingPaused by mutableStateOf(sharingRaw != null && prefs.getBoolean("sharing_paused", false))
        private set
    var sharingChange by mutableIntStateOf(0)
        private set

    fun pauseSharing(paused: Boolean): Boolean {
        if (sharing == null || !prefs.edit().putBoolean("sharing_paused", paused).commit()) return false
        sharingPaused = paused
        return true
    }
    val localOnlyCount: Int get() = privateEntries.size + privateGrowth.size
    val entries: List<Entry> get() {
        val shared = sharing?.visible.orEmpty()
        if (privateEntries.isEmpty()) return shared
        val localIds = privateEntries.mapTo(HashSet(), Entry::id)
        return privateEntries + shared.filterNot { it.id in localIds }
    }
    val growth: List<Growth> get() {
        val shared = sharing?.visibleGrowth.orEmpty()
        if (privateGrowth.isEmpty()) return shared
        val localIds = privateGrowth.mapTo(HashSet(), Growth::id)
        return privateGrowth + shared.filterNot { it.id in localIds }
    }
    val localGrowthOnlyCount: Int get() = privateGrowth.size

    fun putGrowth(growth: Growth): Boolean {
        val shared = sharing
        return if (shared != null && privateGrowth.none { it.id == growth.id }) {
            saveSharing(shared.save(growth)).also { if (it) sharingChange++ }
        } else writeGrowth(privateGrowth.filterNot { it.id == growth.id } + growth)
    }

    fun deleteGrowth(growth: Growth): Boolean {
        val shared = sharing
        return if (shared != null && growth.id in shared.heads && privateGrowth.none { it.id == growth.id }) {
            saveSharing(shared.delete(growth.id)).also { if (it) sharingChange++ }
        } else writeGrowth(privateGrowth.filterNot { it.id == growth.id })
    }

    var rules by mutableStateOf(Kind.entries.associateWith(::readRule))
        private set
    var sleeping by mutableStateOf(prefs.getLong("sleeping", 0))
        private set
    // 0 follows the system, 1 is light, 2 is dark.
    var theme by mutableStateOf(prefs.getInt("theme", 0))
        private set

    fun put(entry: Entry, finishSleep: Boolean = false): Boolean {
        val shared = sharing
        return if (shared != null && privateEntries.none { it.id == entry.id }) {
            saveSharing(shared.save(entry), finishSleep).also { if (it) sharingChange++ }
        } else write(privateEntries.filterNot { it.id == entry.id } + entry, finishSleep)
    }

    fun delete(entry: Entry): Boolean {
        val shared = sharing
        return if (shared != null && entry.id in shared.heads && privateEntries.none { it.id == entry.id }) {
            saveSharing(shared.delete(entry.id)).also { if (it) sharingChange++ }
        } else write(privateEntries.filterNot { it.id == entry.id })
    }

    fun enableSharing(target: SharingTarget): Boolean {
        if (sharingUnreadable || sharing != null) return false
        return saveSharing(JournalSharing(target))
    }

    fun switchSharing(from: SharingTarget, to: SharingTarget, encryptedConfig: String): Boolean {
        val current = sharing?.takeIf { it.target == from } ?: return false
        val raw = JSONArray(prefs.getString("entries", "[]"))
        if (raw.length() != privateEntries.size || !privateEntries.indices.all {
                raw.getJSONObject(it).toLocalEntry() == privateEntries[it]
            }) return false
        val next = current.startOn(to)
        val retained = (privateEntries + current.visible).distinctBy(Entry::id)
        val retainedGrowth = (privateGrowth + current.visibleGrowth).distinctBy(Growth::id)
        // Keep the destination, local copies and fresh outbox in the same disk transaction.
        if (!prefs.edit().putString(FeishuConfigStore.CONFIG, encryptedConfig)
                .putString("sharing_archive_${java.util.UUID.randomUUID()}", current.encode())
                .putString("entries", JSONArray(retained.map { it.toLocalJson() }).toString())
                .putString("growth_v1", JSONArray(retainedGrowth.map { it.toLocalJson() }).toString())
                .putString("sharing_v1", next.encode()).putBoolean("sharing_paused", true).commit()) return false
        privateEntries = retained
        privateGrowth = retainedGrowth
        sharing = next
        sharingPaused = true
        sharingChange++
        return true
    }

    fun queueLocalHistory(target: SharingTarget, confirmedCount: Int): Boolean {
        val current = sharing?.takeIf { it.target == target } ?: return false
        val total = privateEntries.size + privateGrowth.size
        if (sharingPaused || confirmedCount <= 0 || total != confirmedCount) return false
        val raw = JSONArray(prefs.getString("entries", "[]"))
        val rawGrowth = JSONArray(prefs.getString("growth_v1", "[]"))
        if (raw.length() != privateEntries.size || rawGrowth.length() != privateGrowth.size) return false
        if (!privateEntries.indices.all { raw.getJSONObject(it).toLocalEntry() == privateEntries[it] }) return false
        if (!privateGrowth.indices.all { rawGrowth.getJSONObject(it).toLocalGrowth() == privateGrowth[it] }) return false
        val next = current.enqueueHistory(privateEntries, privateGrowth)
        // Move the records into the local shared journal and queue them in the same commit.
        if (!prefs.edit().putString("sharing_v1", next.encode())
                .putString("entries", "[]").putString("growth_v1", "[]").commit()) return false
        sharing = next
        privateEntries = emptyList()
        privateGrowth = emptyList()
        sharingChange++
        return true
    }

    fun isSharedRecord(id: String): Boolean = sharing?.heads?.containsKey(id) == true &&
        privateEntries.none { it.id == id } && privateGrowth.none { it.id == id }

    fun mergeSharing(target: SharingTarget, remote: Collection<JournalRevision>): Boolean {
        val current = sharing?.takeIf { it.target == target } ?: return false
        val next = current.merge(remote)
        return if (next.revisions == current.revisions && next.pending == current.pending) true else saveSharing(next)
    }

    fun resolveSharing(id: String, displayed: Set<String>, keep: String): Boolean =
        sharing?.let { saveSharing(it.resolve(id, displayed, keep)) } ?: false

    private fun saveSharing(next: JournalSharing, finishSleep: Boolean = false): Boolean {
        // A shared entry and its outbox marker are committed in the same preference value.
        val editor = prefs.edit().putString("sharing_v1", next.encode())
        if (finishSleep) editor.remove("sleeping")
        if (!editor.commit()) return false
        sharing = next
        if (finishSleep) sleeping = 0
        return true
    }

    private fun writeGrowth(next: List<Growth>): Boolean {
        if (!prefs.edit().putString("growth_v1", JSONArray(next.map { it.toLocalJson() }).toString()).commit()) return false
        privateGrowth = next
        sharingChange++
        return true
    }

    private fun readGrowth(): List<Growth> = runCatching {
        val data = JSONArray(prefs.getString("growth_v1", "[]"))
        (0 until data.length()).mapNotNull { i ->
            runCatching { data.getJSONObject(i).toLocalGrowth() }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun write(next: List<Entry>, finishSleep: Boolean = false): Boolean {
        val editor = prefs.edit().putString("entries", JSONArray(next.map { it.toLocalJson() }).toString())
        if (finishSleep) editor.remove("sleeping")
        if (!editor.commit()) return false
        privateEntries = next
        if (finishSleep) sleeping = 0
        return true
    }
    private fun readEntries(): List<Entry> = runCatching {
        val data = JSONArray(prefs.getString("entries", "[]"))
        (0 until data.length()).mapNotNull { i ->
            runCatching {
                data.getJSONObject(i).toLocalEntry()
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
    fun beginSleep(start: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (sleeping != 0L || !canBeginSleep(entries, start, now)) return false
        if (!prefs.edit().putLong("sleeping", start).commit()) return false
        sleeping = start
        return true
    }
    fun cancelSleep(expectedStart: Long): Boolean {
        if (expectedStart <= 0 || sleeping != expectedStart || prefs.getLong("sleeping", 0) != expectedStart) return false
        if (!prefs.edit().remove("sleeping").commit()) return false
        sleeping = 0
        return true
    }
    fun changeTheme(value: Int) {
        prefs.edit().putInt("theme", value).apply()
        theme = value
    }
    fun next(kind: Kind, now: Long = System.currentTimeMillis()) = schedule(rules.getValue(kind), kind, entries, now, ZoneId.systemDefault(), sleeping)
}
