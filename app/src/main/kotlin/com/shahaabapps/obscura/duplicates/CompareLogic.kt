package com.shahaabapps.obscura.duplicates

import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import kotlin.math.abs

/** The rules behind playing two copies of a video side by side. */
object CompareLogic {
    /** How far apart the two copies may drift while playing before the second is put back in step. */
    const val DRIFT_MS = 250L

    /** "1920×1080", or null when the size was never recorded. */
    fun dimensions(file: VaultFile): String? {
        val w = file.width ?: return null
        val h = file.height ?: return null
        return if (w > 0 && h > 0) "$w×$h" else null
    }

    /** The videos of a set that can be played against each other, the suggested copy first. */
    fun videos(group: DuplicateGroup): List<VaultFile> {
        val videos = group.files.filter { it.kind == FileKind.VIDEO }
        return videos.sortedByDescending { it.id == group.best.id }
    }

    /** A set worth comparing by playing: two or more videos that are not byte-for-byte the same. */
    fun canCompare(group: DuplicateGroup): Boolean =
        group.kind != DuplicateKind.EXACT && videos(group).size >= 2

    /** The copy shown in a pane after [current], skipping the one the other pane shows. */
    fun nextCopy(count: Int, current: Int, other: Int): Int {
        if (count < 3) return current
        var next = (current + 1) % count
        if (next == other) next = (next + 1) % count
        return next
    }

    /** The second copy has wandered far enough from the first to be seeked back in step. */
    fun drifted(leadMs: Long, followMs: Long, followDurationMs: Long): Boolean {
        // Past the end of a slightly shorter copy there is nothing to line up with.
        if (followDurationMs in 1..leadMs) return false
        return abs(leadMs - followMs) > DRIFT_MS
    }
}
