package com.shahaabapps.obscura.duplicates

import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import kotlin.math.abs

enum class DuplicateKind(val label: String) {
    EXACT("Exact copies"),
    LOOK_ALIKE("Look-alikes"),
    BURST("Bursts"),
}

/** Files that are the same or nearly the same. [best] is the copy suggested to keep. */
data class DuplicateGroup(val kind: DuplicateKind, val files: List<VaultFile>, val best: VaultFile) {
    val extras: List<VaultFile> get() = files.filter { it.id != best.id }
    val reclaimableBytes: Long get() = extras.sumOf { it.sizeBytes }

    /** Names this exact set of files, for remembering that the user kept them all. */
    val key: String get() = files.map { it.id }.sorted().joinToString(",")
}

/**
 * Pure duplicate detection, free of Android so it can be unit-tested:
 * - exact copies share a SHA-256 of their contents (any file type);
 * - look-alikes are photos whose visual fingerprints differ in at most [LOOK_ALIKE_BITS] bits
 *   (re-saved, resized or lightly edited copies);
 * - bursts are photos taken within [BURST_WINDOW_MS] of each other that are still fairly similar;
 * - look-alike videos are the same clip saved twice (re-encoded, resized, sent through a chat app):
 *   the frame halfway through looks the same, the clips last the same time, and (checked by the
 *   caller) frames a quarter, half and three quarters in look the same, in edges and colour. Videos are never
 *   grouped with photos, and have no bursts.
 */
object DuplicateLogic {
    const val LOOK_ALIKE_BITS = 6
    const val BURST_BITS = 16
    const val BURST_WINDOW_MS = 5_000L

    /** Re-encoding blurs a frame more than re-saving a photo, so a little more room. */
    const val VIDEO_LOOK_ALIKE_BITS = 8

    /** Same clip: lengths within a second, or 2% of a long one (encoders round differently). */
    const val VIDEO_DURATION_SLACK_MS = 1_000L

    /** Two lengths close enough to be the same clip. Unknown lengths never match. */
    fun sameLength(a: Long?, b: Long?): Boolean {
        if (a == null || b == null || a <= 0 || b <= 0) return false
        return abs(a - b) <= maxOf(VIDEO_DURATION_SLACK_MS, maxOf(a, b) / 50)
    }

    /** Average colour difference (0-255) two frames of the same clip stay within, re-encoded. */
    const val VIDEO_COLOUR_SLACK = 24

    /** Two video frames show the same picture: the same edges and, roughly, the same colours. */
    fun sameFrame(edgesA: Long, edgesB: Long, coloursA: IntArray, coloursB: IntArray): Boolean {
        if (distance(edgesA, edgesB) > VIDEO_LOOK_ALIKE_BITS) return false
        if (coloursA.size != coloursB.size || coloursA.isEmpty()) return false
        val diff = coloursA.indices.sumOf { abs(coloursA[it] - coloursB[it]) } / coloursA.size
        return diff <= VIDEO_COLOUR_SLACK
    }

    /**
     * A fingerprint with almost no edges in it (a black, white or single-colour frame) says
     * nothing about what the video is, so it can't be used to call two videos the same.
     */
    fun telling(hash: Long): Boolean = java.lang.Long.bitCount(hash) in 4..60

    /**
     * Difference hash of a 9×8 greyscale image (row-major, 72 values): each bit says whether a
     * pixel is brighter than its right neighbour. Robust to scaling, compression and colour shifts.
     */
    fun dHash(luma: IntArray): Long {
        require(luma.size == 72) { "dHash needs 9x8 pixels" }
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (luma[y * 9 + x] > luma[y * 9 + x + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Where in a video the frames that confirm a match are taken. */
    val VIDEO_CHECKPOINTS = listOf(0.25, 0.5, 0.75)

    /** One confirming frame: its edges (dHash) and its colours (4×4 RGB, 48 values 0-255). */
    class VideoFrame(val edges: Long, val colours: IntArray)

    /** Packs confirming frames for storing: 8 bytes of edges and 48 of colour each. */
    fun packFrames(frames: List<VideoFrame>): ByteArray {
        val out = java.nio.ByteBuffer.allocate(frames.size * 56)
        frames.forEach { f ->
            out.putLong(f.edges)
            f.colours.forEach { out.put(it.toByte()) }
        }
        return out.array()
    }

    /** The reverse of [packFrames]; null for an empty (unreadable) or damaged record. */
    fun unpackFrames(bytes: ByteArray?): List<VideoFrame>? {
        if (bytes == null || bytes.isEmpty() || bytes.size % 56 != 0) return null
        val buf = java.nio.ByteBuffer.wrap(bytes)
        return List(bytes.size / 56) {
            val edges = buf.getLong()
            VideoFrame(edges, IntArray(48) { buf.get().toInt() and 0xFF })
        }
    }

    /** Two videos are the same clip at every confirming frame. */
    fun sameFrames(a: List<VideoFrame>, b: List<VideoFrame>): Boolean =
        a.size == b.size && a.indices.all { sameFrame(a[it].edges, b[it].edges, a[it].colours, b[it].colours) }

    private fun exactExtras(files: List<VaultFile>): Set<String> =
        files.groupBy { it.sha256 }.values.filter { it.size > 1 }.flatMap { same ->
            val best = same.minWith(compareBy<VaultFile> { it.sealedAt }.thenBy { it.id })
            same.filter { it.id != best.id }.map { it.id }
        }.toSet()

    private fun comparableVideos(files: List<VaultFile>, exactExtras: Set<String>) = files.filter {
        it.kind == FileKind.VIDEO && it.phash != null && telling(it.phash) && it.id !in exactExtras
    }

    private fun mightBeSameVideo(a: VaultFile, b: VaultFile) =
        sameLength(a.durationMs, b.durationMs) && distance(a.phash!!, b.phash!!) <= VIDEO_LOOK_ALIKE_BITS

    /**
     * Videos that match another on length and middle frame, so need their confirming frames
     * read before [find] can decide. Usually a handful; every other video is settled already.
     */
    fun videoCandidates(files: List<VaultFile>): List<VaultFile> {
        val videos = comparableVideos(files, exactExtras(files))
        val out = LinkedHashSet<VaultFile>()
        for (i in videos.indices) for (j in i + 1 until videos.size) {
            if (mightBeSameVideo(videos[i], videos[j])) { out += videos[i]; out += videos[j] }
        }
        return out.toList()
    }

    /**
     * [sameVideo] gets the last word on two videos whose middle frames and lengths match: one
     * frame is a hint, not proof, so the scanner compares more of each clip there.
     */
    fun find(files: List<VaultFile>, sameVideo: (VaultFile, VaultFile) -> Boolean = { _, _ -> true }): List<DuplicateGroup> {
        val groups = mutableListOf<DuplicateGroup>()

        // Exact copies: identical contents. Keep the one sealed first (the original import).
        val exactExtras = mutableSetOf<String>()
        files.groupBy { it.sha256 }.values.filter { it.size > 1 }.forEach { same ->
            val best = same.minWith(compareBy<VaultFile> { it.sealedAt }.thenBy { it.id })
            groups += DuplicateGroup(DuplicateKind.EXACT, same.sortedBy { it.sealedAt }, best)
            exactExtras += same.filter { it.id != best.id }.map { it.id }
        }

        // Photos for visual comparison; exact extras are already accounted for.
        val photos = files.filter { it.kind == FileKind.PHOTO && it.phash != null && it.id !in exactExtras }
        val parent = IntArray(photos.size) { it }
        fun root(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            var c = i
            while (parent[c] != r) { val next = parent[c]; parent[c] = r; c = next }
            return r
        }
        val lookAlikeEdge = BooleanArray(photos.size)
        for (i in photos.indices) {
            val hi = photos[i].phash!!
            for (j in i + 1 until photos.size) {
                val d = distance(hi, photos[j].phash!!)
                val lookAlike = d <= LOOK_ALIKE_BITS
                val burst = !lookAlike && d <= BURST_BITS && abs(photos[i].takenAt - photos[j].takenAt) <= BURST_WINDOW_MS
                if (lookAlike || burst) {
                    val ri = root(i)
                    val rj = root(j)
                    if (ri != rj) parent[ri] = rj
                    if (lookAlike) { lookAlikeEdge[i] = true; lookAlikeEdge[j] = true }
                }
            }
        }
        photos.indices.groupBy(::root).values.filter { it.size > 1 }.forEach { members ->
            val list = members.map { photos[it] }
            val kind = if (members.any { lookAlikeEdge[it] }) DuplicateKind.LOOK_ALIKE else DuplicateKind.BURST
            groups += DuplicateGroup(kind, list.sortedBy { it.takenAt }, bestPhoto(list))
        }

        // Videos: the same clip saved more than once.
        val videos = comparableVideos(files, exactExtras)
        val videoParent = IntArray(videos.size) { it }
        fun videoRoot(i: Int): Int {
            var r = i
            while (videoParent[r] != r) r = videoParent[r]
            return r
        }
        for (i in videos.indices) {
            for (j in i + 1 until videos.size) {
                if (!mightBeSameVideo(videos[i], videos[j])) continue
                if (!sameVideo(videos[i], videos[j])) continue
                val ri = videoRoot(i)
                val rj = videoRoot(j)
                if (ri != rj) videoParent[ri] = rj
            }
        }
        videos.indices.groupBy(::videoRoot).values.filter { it.size > 1 }.forEach { members ->
            val list = members.map { videos[it] }
            groups += DuplicateGroup(DuplicateKind.LOOK_ALIKE, list.sortedBy { it.takenAt }, bestPhoto(list))
        }
        return groups.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * The copies to suggest shredding: each set's extras, except a file that is the copy kept in
     * another set. A photo can be the original of two exact copies and also the smaller of two
     * look-alikes; marking it there would leave the exact set with nothing kept.
     */
    fun suggestedToShred(groups: List<DuplicateGroup>, kept: List<DuplicateGroup> = emptyList()): Set<String> {
        // Nothing from a set the user chose to keep whole, either, even if it's also in another set.
        val protected = groups.map { it.best.id }.toSet() + kept.flatMap { g -> g.files.map { it.id } }
        return groups.flatMap { g -> g.extras.map { it.id } }.filter { it !in protected }.toSet()
    }

    /** Sets where every copy is marked: shredding would leave none of that picture. */
    fun setsLosingEveryCopy(groups: List<DuplicateGroup>, marked: Set<String>): Int =
        groups.count { g -> g.files.all { it.id in marked } }

    /** Highest resolution wins, then the larger (less compressed) file, then the earliest. Videos too. */
    fun bestPhoto(list: List<VaultFile>): VaultFile = list.maxWith(
        compareBy<VaultFile> { (it.width ?: 0).toLong() * (it.height ?: 0) }
            .thenBy { it.sizeBytes }
            .thenByDescending { it.takenAt }
            .thenByDescending { it.id },
    )
}
