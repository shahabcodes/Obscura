package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.shahaabapps.obscura.vault.EncryptedMediaDataSource
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Teaches the encrypted index what each photo, GIF and video looks like, then ranks them
 * against one file. Each file is looked at once; the result is kept in the encrypted database.
 * Pictures are decoded in memory only, from the encrypted thumbnails and sealed videos.
 */
object SimilarScanner {

    /** Fractions of a video's length to look at; their average stands for the whole clip. */
    private val VIDEO_POINTS = floatArrayOf(0.15f, 0.5f, 0.85f)
    private const val FRAME_SIDE = 256
    private const val PAGE = 400

    /** The scan stopped because a backup started; the backup copies the index as it stands. */
    class PausedForBackup : Exception("Paused for a backup")

    /**
     * Looks at every file not yet in the index. [stillOpen] is asked before marking a file as
     * unreadable, so a vault locking mid-scan can't leave good files marked as bad. The scan
     * stops if [backingUp] turns true, so it never writes while a backup copies the index.
     */
    suspend fun index(
        context: Context,
        vault: OpenVault,
        stillOpen: () -> Boolean,
        backingUp: () -> Boolean = { false },
        /** Told about each file as it's stored, with what was stored for it by Find similar's model. */
        onLooked: suspend (id: String, stored: ByteArray) -> Unit = { _, _ -> },
        /** Files taken in this time are read before the others. */
        first: LongRange? = null,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ) = withContext(Dispatchers.Default) {
        val dao = vault.database.embeddings()
        if (backingUp()) throw PausedForBackup()
        dao.dropOrphans()
        dao.dropClipOrphans()
        val pending = dao.pendingEither(SimilarLogic.VERSION_HEX, TextSearchLogic.VERSION_HEX)
            .let { all -> if (first == null) all else all.sortedBy { it.takenAt !in first } }
        onProgress(0, pending.size)
        if (pending.isEmpty()) return@withContext
        Embedder(context).use { similar ->
            ClipImage(context).use { search ->
                pending.forEachIndexed { index, file ->
                    coroutineContext.ensureActive()
                    if (backingUp()) throw PausedForBackup()
                    // Each model is asked only for what it hasn't stored yet; a marked-unreadable
                    // file counts as stored.
                    val needSimilar = dao.vector(file.id)?.firstOrNull() != SimilarLogic.VERSION
                    val needSearch = dao.clipVector(file.id)?.firstOrNull() != TextSearchLogic.VERSION
                    var outOfMemory = false
                    var similarLook: FloatArray? = null
                    var searchLook: FloatArray? = null
                    try {
                        look(vault, file) { pictures ->
                            if (needSimilar) similarLook = SimilarLogic.average(pictures.map(similar::embed))
                            if (needSearch) searchLook = SimilarLogic.average(pictures.map(search::embed))
                        }
                    } catch (e: OutOfMemoryError) {
                        // Too big to look at right now; skipped, not marked, so it's tried again.
                        outOfMemory = true
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        // A full disk isn't the file's fault: skip it, don't mark it unreadable.
                        if (outOfSpace(e)) outOfMemory = true
                    }
                    // Only a file whose sealed blob is really there is unreadable; one still being
                    // imported is tried again next time. A vault locking mid-scan marks nothing.
                    val markable = !outOfMemory && stillOpen() && vault.files.blobFile(file.id).exists()
                    if (!outOfMemory && !stillOpen()) return@withContext
                    if (needSimilar) {
                        val stored = similarLook?.let(SimilarLogic::encode) ?: SimilarLogic.unreadable().takeIf { markable }
                        if (stored != null) {
                            dao.putIfPresent(file.id, stored)
                            onLooked(file.id, stored)
                        }
                    }
                    if (needSearch) {
                        val stored = searchLook?.let(TextSearchLogic::encode) ?: TextSearchLogic.unreadable().takeIf { markable }
                        if (stored != null) dao.putClipIfPresent(file.id, stored)
                    }
                    onProgress(index + 1, pending.size)
                }
            }
        }
    }

    /**
     * Where a search has got to: the best matches so far, and how far the vault-wide scan has
     * got. [running] is false once the scan has finished or stopped; [stopped] says why it
     * stopped early, if it did.
     */
    data class Live(
        val done: Int,
        val total: Int,
        val matches: List<SimilarLogic.Scored>,
        val running: Boolean,
        val stopped: SimilarIndexer.Stop?,
    )

    /** The model couldn't read the file searched for, so it can't be compared with anything. */
    class TargetUnreadable : Exception("Can't compare this file")

    /**
     * Reads one file now and stores what the model saw, for the file a search is about. Returns
     * what was stored, or null if nothing could be (the vault locked, or it was too big).
     */
    /** True when [e] (or something it wraps) is the disk being full, not the file being bad. */
    private fun outOfSpace(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is android.system.ErrnoException && t.errno == android.system.OsConstants.ENOSPC) return true
            if (t is java.io.IOException && t.message?.contains("ENOSPC") == true) return true
            if (t is java.io.IOException && t.message?.contains("No space left", ignoreCase = true) == true) return true
            t = t.cause
        }
        return false
    }

    suspend fun lookOne(context: Context, vault: OpenVault, file: VaultFile, stillOpen: () -> Boolean): ByteArray? =
        withContext(Dispatchers.Default) {
            val vector = try {
                Embedder(context).use { model ->
                    var seen: FloatArray? = null
                    look(vault, file) { pictures -> seen = SimilarLogic.average(pictures.map(model::embed)) }
                    seen
                }
            } catch (e: OutOfMemoryError) {
                return@withContext null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (outOfSpace(e)) return@withContext null
                null
            }
            val stored = when {
                vector != null -> SimilarLogic.encode(vector)
                !stillOpen() -> return@withContext null
                vault.files.blobFile(file.id).exists() -> SimilarLogic.unreadable()
                else -> return@withContext null
            }
            vault.embeddings().putIfPresent(file.id, stored)
            stored
        }

    /**
     * Ranks the vault against [target] while [indexer] reads the files the index is missing.
     * The target is read first if it has to be; everything already in the index is ranked at
     * once, and each file the indexer stores joins the ranking as it arrives. [onUpdate] hears
     * about it every [intervalMs] until the indexer has finished or stopped. Leaving (cancelling
     * this) leaves the indexer running: only [SimilarIndexer.stop] stops it.
     */
    suspend fun follow(
        context: Context,
        vault: OpenVault,
        target: VaultFile,
        indexer: IndexFeed,
        stillOpen: () -> Boolean,
        intervalMs: Long = 300,
        onUpdate: suspend (Live) -> Unit,
    ) = coroutineScope {
        val dao = vault.embeddings()
        // Listening before reading the index, so nothing stored in between is missed; a file
        // heard about twice is ranked once.
        val incoming = Channel<SimilarIndexer.Looked>(Channel.UNLIMITED)
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            indexer.looked.collect { if (it.vault === vault) incoming.send(it) }
        }
        try {
            val stored = dao.vector(target.id)?.takeIf { it.isNotEmpty() && it[0] == SimilarLogic.VERSION }
                ?: lookOne(context, vault, target, stillOpen)
                ?: throw TargetUnreadable()
            if (!SimilarLogic.usable(stored)) throw TargetUnreadable()
            val ranker = SimilarLogic.Ranker(stored, target.id)
            var after = ""
            while (true) {
                ensureActive()
                val page = dao.pageAfter(after, PAGE)
                if (page.isEmpty()) break
                page.forEach { ranker.offer(it.id, it.vector) }
                after = page.last().id
            }
            indexer.start(vault)
            while (true) {
                // Read the state before draining, so a scan that ends now is fully drained.
                val progress = indexer.progress.value
                while (true) {
                    val next = incoming.tryReceive().getOrNull() ?: break
                    ranker.offer(next.id, next.stored)
                }
                if (!progress.running) {
                    // Files the scan stored just before it ended may still be on their way to
                    // the listener: one last pass over the index catches them (a file already
                    // ranked is skipped).
                    var last = ""
                    while (true) {
                        val page = dao.pageAfter(last, PAGE)
                        if (page.isEmpty()) break
                        page.forEach { ranker.offer(it.id, it.vector) }
                        last = page.last().id
                    }
                    onUpdate(Live(progress.done, progress.total, ranker.results(), false, progress.stopped))
                    break
                }
                onUpdate(Live(progress.done, progress.total, ranker.results(), true, progress.stopped))
                delay(intervalMs)
            }
        } finally {
            listening.cancel()
        }
    }

    /** The files most like [targetId], most similar first. */
    suspend fun rank(vault: OpenVault, targetId: String): List<SimilarLogic.Scored>? = withContext(Dispatchers.Default) {
        val dao = vault.embeddings()
        val target = dao.vector(targetId)?.takeIf(SimilarLogic::usable) ?: return@withContext null
        val ranker = SimilarLogic.Ranker(target, targetId)
        var after = ""
        while (true) {
            coroutineContext.ensureActive()
            val page = dao.pageAfter(after, PAGE)
            if (page.isEmpty()) break
            page.forEach { ranker.offer(it.id, it.vector) }
            after = page.last().id
        }
        ranker.results()
    }

    private fun OpenVault.embeddings() = database.embeddings()

    /**
     * Hands [use] the pictures that stand for [file]: a few frames of a video, or the thumbnail
     * of anything else (or of a video whose frames can't be read). Nothing happens when there is
     * no picture to be had. Frames are recycled afterwards.
     */
    private suspend fun look(vault: OpenVault, file: VaultFile, use: (List<Bitmap>) -> Unit) {
        val frames = if (file.kind == FileKind.VIDEO) videoFrames(vault, file) else emptyList()
        try {
            if (frames.isNotEmpty()) use(frames)
            else vault.thumbnails.thumbnail(file)?.let { use(listOf(it)) }
        } finally {
            frames.forEach(Bitmap::recycle)
        }
    }

    /** A few frames spread through the clip, decoded straight from the sealed file. */
    private fun videoFrames(vault: OpenVault, file: VaultFile): List<Bitmap> {
        val source = EncryptedMediaDataSource(vault.keys.fileCipher, file, vault.files.blobFile(file.id))
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            val durationMs = file.durationMs
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: 0L
            if (durationMs <= 0L) return emptyList()
            VIDEO_POINTS.toList().mapNotNull { point ->
                val us = (durationMs * point).toLong() * 1000
                retriever.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, FRAME_SIDE, FRAME_SIDE)
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            retriever.release()
            source.close()
        }
    }
}
