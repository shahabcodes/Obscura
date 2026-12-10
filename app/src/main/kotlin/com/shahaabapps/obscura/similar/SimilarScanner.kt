package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.shahaabapps.obscura.vault.EncryptedMediaDataSource
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.Dispatchers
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
        onProgress: (done: Int, total: Int) -> Unit,
    ) = withContext(Dispatchers.Default) {
        val dao = vault.database.embeddings()
        if (backingUp()) throw PausedForBackup()
        dao.dropOrphans()
        val pending = dao.pending(SimilarLogic.VERSION_HEX)
        onProgress(0, pending.size)
        if (pending.isEmpty()) return@withContext
        Embedder(context).use { model ->
            pending.forEachIndexed { index, file ->
                coroutineContext.ensureActive()
                if (backingUp()) throw PausedForBackup()
                var outOfMemory = false
                val vector = try {
                    look(vault, model, file)
                } catch (e: OutOfMemoryError) {
                    // Too big to look at right now; skipped, not marked, so it's tried again.
                    outOfMemory = true
                    null
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    null
                }
                when {
                    vector != null -> dao.putIfPresent(file.id, SimilarLogic.encode(vector))
                    outOfMemory -> Unit
                    !stillOpen() -> return@withContext
                    // Only a file whose sealed blob is really there is unreadable; one still
                    // being imported is tried again next time.
                    vault.files.blobFile(file.id).exists() -> dao.putIfPresent(file.id, SimilarLogic.unreadable())
                }
                onProgress(index + 1, pending.size)
            }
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

    private suspend fun look(vault: OpenVault, model: Embedder, file: VaultFile): FloatArray? = when (file.kind) {
        FileKind.VIDEO -> videoFrames(vault, file).takeIf { it.isNotEmpty() }?.let { frames ->
            SimilarLogic.average(frames.map { frame -> model.embed(frame).also { frame.recycle() } })
        } ?: vault.thumbnails.thumbnail(file)?.let(model::embed)
        else -> vault.thumbnails.thumbnail(file)?.let(model::embed)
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
