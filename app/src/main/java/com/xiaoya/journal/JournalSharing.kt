package com.xiaoya.journal

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

private val uuidV4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
internal fun isJournalUuid(value: String) = uuidV4.matches(value)

internal data class SharingTarget(val base: String, val app: String) {
    init {
        require(Regex("[A-Za-z0-9]{1,128}").matches(base) && Regex("cli_[A-Za-z0-9]{1,124}").matches(app))
    }
}

internal class SharingFormatError : IOException()
internal class SharingMissingHistory : IOException()
internal class SharingLimit : IOException()

internal data class JournalRevision(
    val id: String,
    val recordId: String,
    val year: Int,
    val parents: Set<String>,
    val entry: Entry?,           // null with growth == null is a tombstone, not an absent spreadsheet row.
    val growth: Growth? = null,  // measurements travel in their own annual table but share the revision graph.
) {
    init {
        require(isJournalUuid(id) && isJournalUuid(recordId) && id != recordId)
        require(year in 1970..9999 && id !in parents && parents.size <= 64 && parents.all(::isJournalUuid))
        require(entry == null || growth == null)
        val payload = entry?.let { it.id == recordId && sharingYear(it) == year && it.isShareable() } == true ||
            growth?.let { it.id == recordId && it.year == year && it.isShareable() } == true
        require(payload || (entry == null && growth == null && parents.isNotEmpty()))
    }
}

// A single family calendar zone keeps the same row in the same partition on every device.
internal fun sharingYear(entry: Entry): Int = Instant.ofEpochMilli(entry.eventTime)
    .atZone(ZoneId.of("Asia/Shanghai")).year

private fun Entry.isShareable(): Boolean {
    if (time <= 0 || note.length > 500) return false
    val noFeeding = nursing == 0L && left == 0L && right == 0L && breast == 0 && formula == 0
    return when (kind) {
        Kind.MEAL -> end == 0L && value == 0 && nursing in 0..86_400 && left in 0..nursing && right in 0..nursing &&
            (left + right == 0L || left + right == nursing) && breast in 0..2_000 && formula in 0..2_000 &&
            (nursing > 0 || breast > 0 || formula > 0)
        Kind.SLEEP -> end > time && noFeeding && value == 0
        Kind.DIAPER -> end == 0L && noFeeding && value in 1..3
        Kind.PUMP -> end == 0L && noFeeding && value in 0..2_000
    }
}

/** Immutable revisions preserve both sides of an offline edit, including edit versus delete. */
internal class JournalSharing(
    val target: SharingTarget,
    val revisions: Map<String, JournalRevision> = emptyMap(),
    val pending: List<String> = emptyList(),
) {
    val heads: Map<String, List<JournalRevision>>
    val conflicts: Map<String, List<JournalRevision>>
    val visible: List<Entry>
    val visibleGrowth: List<Growth>

    init {
        val replaced = HashSet<String>()
        for ((key, change) in revisions) {
            if (key != change.id) throw SharingFormatError()
            for (parentId in change.parents) {
                val parent = revisions[parentId] ?: throw SharingMissingHistory()
                if (parent.recordId != change.recordId) throw SharingFormatError()
                replaced += parentId
            }
        }
        // Walk backwards from all heads; a headless component or a reachable cycle is invalid.
        val childrenRemaining = mutableMapOf<String, Int>()
        revisions.values.forEach { change -> change.parents.forEach { childrenRemaining.merge(it, 1, Int::plus) } }
        val frontier = ArrayDeque(revisions.keys.filterNot { it in replaced })
        var visited = 0
        while (frontier.isNotEmpty()) {
            val current = revisions.getValue(frontier.removeFirst())
            visited++
            current.parents.forEach { parent ->
                val remaining = childrenRemaining.getValue(parent) - 1
                childrenRemaining[parent] = remaining
                if (remaining == 0) frontier.add(parent)
            }
        }
        if (visited != revisions.size) throw SharingFormatError()
        val pendingIds = pending.toSet()
        if (pendingIds.size != pending.size) throw SharingFormatError()
        val prior = mutableSetOf<String>()
        for (id in pending) {
            val revision = revisions[id] ?: throw SharingFormatError()
            if (revision.parents.any { it in pendingIds && it !in prior }) throw SharingFormatError()
            prior += id
        }
        heads = revisions.values.filterNot { it.id in replaced }.groupBy { it.recordId }
            .mapValues { (_, versions) -> versions.sortedBy { it.id } }
        conflicts = heads.filterValues { it.size > 1 }
        // A concurrent delete never hides an unresolved edit. No clock decides which branch wins.
        visible = heads.values.mapNotNull { branches -> branches.firstNotNullOfOrNull { it.entry } }
        visibleGrowth = heads.values.mapNotNull { branches -> branches.firstNotNullOfOrNull { it.growth } }
    }

    fun startOn(destination: SharingTarget): JournalSharing {
        require(destination.base != target.base && conflicts.isEmpty())
        return JournalSharing(destination)
    }

    fun save(entry: Entry): JournalSharing = change(entry.id, entry, null, sharingYear(entry))

    fun save(growth: Growth): JournalSharing = change(growth.id, null, growth, growth.year)

    fun enqueueHistory(entries: List<Entry>, growth: List<Growth> = emptyList()): JournalSharing {
        var next = enqueueCareHistory(entries)
        if (growth.isEmpty()) return next
        val revisions = next.revisions.toMutableMap()
        val queued = next.pending.toMutableList()
        for (item in growth) {
            val revision = JournalRevision(historyGrowthId(item), item.id, item.year, emptySet(), null, item)
            if (revisions[revision.id]?.let { it != revision } == true) throw SharingFormatError()
            if (revisions.putIfAbsent(revision.id, revision) == null) queued += revision.id
        }
        return JournalSharing(next.target, revisions, queued)
    }

    private fun enqueueCareHistory(entries: List<Entry>): JournalSharing {
        if (entries.isEmpty()) return this
        val next = revisions.toMutableMap()
        val queued = pending.toMutableList()
        val recordIds = HashSet<String>()
        for (entry in entries) {
            if (!recordIds.add(entry.id)) throw SharingFormatError()
            val revision = JournalRevision(historyRevisionId(entry), entry.id, sharingYear(entry), emptySet(), entry)
            if (next[revision.id]?.let { it != revision } == true) throw SharingFormatError()
            if (next.putIfAbsent(revision.id, revision) == null) queued += revision.id
        }
        return JournalSharing(target, next, queued)
    }

    fun delete(recordId: String): JournalSharing {
        val head = heads[recordId]?.singleOrNull()?.takeIf { it.entry != null || it.growth != null }
            ?: throw SharingFormatError()
        return change(recordId, null, null, head.year)
    }

    fun resolve(recordId: String, displayed: Set<String>, keep: String): JournalSharing {
        val branches = conflicts[recordId] ?: throw SharingFormatError()
        if (branches.map { it.id }.toSet() != displayed) throw SharingFormatError()
        val winner = branches.singleOrNull { it.id == keep } ?: throw SharingFormatError()
        return append(JournalRevision(newId(), recordId, winner.year, displayed, winner.entry, winner.growth))
    }

    fun merge(remote: Collection<JournalRevision>): JournalSharing {
        val next = revisions.toMutableMap()
        val received = mutableSetOf<String>()
        for (row in remote) {
            if (!received.add(row.id) || next[row.id]?.let { it != row } == true) throw SharingFormatError()
            next[row.id] = row
        }
        // Missing remote rows must not silently look like a deletion or a successful sync.
        val pendingIds = pending.toHashSet()
        if (revisions.keys.any { it !in received && it !in pendingIds }) throw SharingMissingHistory()
        if (remote.any { row -> row.parents.any { it !in received } }) throw SharingMissingHistory()
        val remaining = pending.filterNot { it in received }
        return JournalSharing(target, next, remaining)
    }

    private fun change(recordId: String, entry: Entry?, growth: Growth?, year: Int): JournalSharing {
        val branches = heads[recordId].orEmpty()
        val live = branches.singleOrNull()?.let { it.entry != null || it.growth != null } ?: (branches.isEmpty())
        if (branches.size > 1 || !live) throw SharingFormatError()
        return append(JournalRevision(newId(), recordId, year, branches.map { it.id }.toSet(), entry, growth))
    }

    private fun append(revision: JournalRevision) = JournalSharing(target, revisions + (revision.id to revision), pending + revision.id)

    companion object {
        private fun newId() = UUID.randomUUID().toString()

        // Identical legacy snapshots of the same record get the same revision on both phones.
        // Identical legacy snapshots of the same measurement get the same revision on both phones.
        private fun historyGrowthId(g: Growth): String {
            val input = ByteArrayOutputStream()
            DataOutputStream(input).use { out ->
                out.writeUTF("xiaoya-history-growth-v1")
                out.writeUTF(g.id)
                out.writeInt(g.day)
                out.writeInt(g.weightG ?: -1)
                out.writeInt(g.heightMm ?: -1)
                out.writeUTF(g.note)
            }
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
            bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
            val buffer = ByteBuffer.wrap(bytes)
            return UUID(buffer.long, buffer.long).toString()
        }

        private fun historyRevisionId(e: Entry): String {
            val input = ByteArrayOutputStream()
            DataOutputStream(input).use { out ->
                out.writeUTF("xiaoya-history-v1")
                out.writeUTF(e.id)
                out.writeUTF(e.kind.name)
                listOf(e.time, e.end, e.nursing, e.left, e.right).forEach(out::writeLong)
                listOf(e.breast, e.formula, e.value).forEach(out::writeInt)
                out.writeUTF(e.note)
            }
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
            bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
            val buffer = ByteBuffer.wrap(bytes)
            return UUID(buffer.long, buffer.long).toString()
        }
    }
}
