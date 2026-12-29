package com.shahaabapps.obscura.vault

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

enum class FileKind { PHOTO, GIF, VIDEO, AUDIO, DOCUMENT, OTHER }

/** One sealed file. Its name, dates and per-file key live only inside the encrypted database. */
@Entity(tableName = "files", indices = [Index("kind"), Index("takenAt"), Index("sha256"), Index("albumId")])
data class VaultFile(
    @PrimaryKey val id: String,
    val name: String,
    val mimeType: String,
    val kind: FileKind,
    val sizeBytes: Long,
    /** When the photo/video was taken, or the file's own date; used for month grouping. */
    val takenAt: Long,
    val sealedAt: Long,
    /** Per-file key wrapped by the master key. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val wrappedKey: ByteArray,
    val sha256: String,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val favorite: Boolean = false,
    val albumId: String? = null,
    /** 64-bit visual fingerprint (dHash) of a photo, or of a video's middle frame, for finding look-alikes. Computed on demand. */
    val phash: Long? = null,
    /**
     * A video's frames a quarter, half and three quarters in, as Duplicates compares them (see
     * DuplicateLogic.VideoFrames). Read only for videos that might be copies of another, and
     * kept so a scan cut short doesn't read them again. Empty when the video couldn't be read.
     */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vframes: ByteArray? = null,
) {
    override fun equals(other: Any?) = other is VaultFile && other.id == id && other.sha256 == sha256 && other.name == name &&
        other.favorite == favorite && other.albumId == albumId

    override fun hashCode() = id.hashCode()
}

/**
 * A set of files Duplicates showed together that the user chose to keep, all of them: "these
 * aren't duplicates". [key] is the set's file ids, sorted and joined, so the same set isn't
 * suggested again, while a new copy joining it brings it back. Lives only in the encrypted index.
 */
@Entity(tableName = "kept_sets")
data class KeptSet(@PrimaryKey val key: String)

@Dao
interface KeptSetDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun keep(set: KeptSet)

    @Query("DELETE FROM kept_sets WHERE `key` = :key")
    suspend fun forget(key: String)

    @Query("SELECT `key` FROM kept_sets")
    suspend fun all(): List<String>
}

/**
 * What a photo or video looks like to the on-device image model, for finding similar ones.
 * [vector] is a version byte followed by the model's output, normalised and stored as signed
 * bytes; a lone version byte means the file was tried and has nothing to compare (a damaged
 * video, say), so it isn't tried again on every scan. Lives only inside the encrypted database.
 */
@Entity(tableName = "embeddings")
data class FileEmbedding(
    @PrimaryKey val id: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
) {
    override fun equals(other: Any?) = other is FileEmbedding && other.id == id && other.vector.contentEquals(vector)
    override fun hashCode() = id.hashCode()
}

/**
 * What a photo or video means to the on-device search model, so typed words can find it. Same
 * layout as [FileEmbedding]: a version byte, then the vector as signed bytes, or a lone version
 * byte for a file the model couldn't read. Lives only inside the encrypted database.
 */
@Entity(tableName = "clip_embeddings")
data class ClipEmbedding(
    @PrimaryKey val id: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
) {
    override fun equals(other: Any?) = other is ClipEmbedding && other.id == id && other.vector.contentEquals(vector)
    override fun hashCode() = id.hashCode()
}

/**
 * A file the user has shredded but can still take back for a few seconds (see [ShredUndo]). The
 * whole row is moved here out of `files`, so nothing in the app lists, plays, exports or counts
 * it meanwhile; undo moves it back, and otherwise the row and its key are destroyed.
 */
@Entity(tableName = "shredding", primaryKeys = ["id"])
data class ShreddingFile(@androidx.room.Embedded val file: VaultFile)

/** Where the user stopped in a longer video. Lives only inside the encrypted database. */
@Entity(tableName = "playback_positions")
data class PlaybackPosition(@PrimaryKey val id: String, val positionMs: Long)

@Dao
interface PlaybackPositionDao {
    @Query("SELECT * FROM playback_positions")
    suspend fun all(): List<PlaybackPosition>

    /** Kept only for a file still in the vault, so a shred racing the player leaves nothing. */
    @Query("INSERT OR REPLACE INTO playback_positions (id, positionMs) SELECT :id, :positionMs WHERE EXISTS (SELECT 1 FROM files WHERE id = :id)")
    suspend fun put(id: String, positionMs: Long)

    @Query("DELETE FROM playback_positions WHERE id = :id")
    suspend fun forget(id: String)
}

@Dao
abstract class ShreddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun hold(files: List<ShreddingFile>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertFiles(files: List<VaultFile>)

    @Query("SELECT * FROM files WHERE id IN (:ids)")
    protected abstract suspend fun filesNow(ids: List<String>): List<VaultFile>

    @Query("DELETE FROM files WHERE id IN (:ids)")
    protected abstract suspend fun leaveFiles(ids: List<String>)

    @Query("DELETE FROM shredding WHERE id IN (:ids)")
    protected abstract suspend fun release(ids: List<String>)

    /** An album deleted meanwhile must not come back as one that isn't there. */
    @Query("UPDATE files SET albumId = NULL WHERE id IN (:ids) AND albumId IS NOT NULL AND albumId NOT IN (SELECT id FROM albums)")
    protected abstract suspend fun dropMissingAlbums(ids: List<String>)

    @Query("SELECT * FROM shredding ORDER BY id LIMIT :limit")
    abstract suspend fun next(limit: Int): List<ShreddingFile>

    @Query("SELECT COUNT(*) FROM shredding")
    abstract suspend fun count(): Int

    /** Sets files aside, as they are in the index now. Returns how many there were. */
    @androidx.room.Transaction
    open suspend fun setAside(ids: List<String>): Int {
        val rows = filesNow(ids)
        hold(rows.map(::ShreddingFile))
        leaveFiles(rows.map { it.id })
        return rows.size
    }

    /** Those of [ids] that are set aside. */
    @Query("SELECT * FROM shredding WHERE id IN (:ids)")
    abstract suspend fun byIds(ids: List<String>): List<ShreddingFile>

    /** Puts files set aside back where they were. */
    @androidx.room.Transaction
    open suspend fun putBack(rows: List<ShreddingFile>) {
        val ids = rows.map { it.file.id }
        insertFiles(rows.map { it.file })
        release(ids)
        dropMissingAlbums(ids)
    }
}

data class KindTotal(val kind: FileKind, val count: Int, val bytes: Long)

/** A named group of files. Names live only inside the encrypted database. */
@Entity(tableName = "albums")
data class Album(
    @PrimaryKey val id: String,
    val name: String,
    /** ARGB colour of the album card. */
    val color: Long,
    val createdAt: Long,
)

data class AlbumSummary(
    val id: String,
    val name: String,
    val color: Long,
    val count: Int,
    val bytes: Long,
    /** Newest photo or video in the album, used as its cover. */
    val coverId: String?,
)

@Dao
abstract class AlbumDao {
    @Insert
    abstract suspend fun insert(album: Album)

    @Query("UPDATE albums SET name = :name, color = :color WHERE id = :id")
    abstract suspend fun update(id: String, name: String, color: Long)

    /** Deleting an album only ungroups its files; nothing is shredded. */
    @Query("UPDATE files SET albumId = NULL WHERE albumId = :id")
    protected abstract suspend fun releaseFiles(id: String)

    @Query("DELETE FROM albums WHERE id = :id")
    protected abstract suspend fun deleteRow(id: String)

    @androidx.room.Transaction
    open suspend fun delete(id: String) {
        releaseFiles(id)
        deleteRow(id)
    }

    @Query(
        """
        SELECT a.id, a.name, a.color,
               COUNT(f.id) AS count,
               COALESCE(SUM(f.sizeBytes), 0) AS bytes,
               (SELECT c.id FROM files c WHERE c.albumId = a.id AND c.kind IN ('PHOTO', 'VIDEO') ORDER BY c.takenAt DESC LIMIT 1) AS coverId
        FROM albums a LEFT JOIN files f ON f.albumId = a.id
        GROUP BY a.id ORDER BY a.createdAt DESC
        """,
    )
    abstract fun observeSummaries(): Flow<List<AlbumSummary>>

    @Query("SELECT * FROM albums WHERE id = :id")
    abstract fun observe(id: String): Flow<Album?>

    @Query("SELECT * FROM albums")
    abstract suspend fun all(): List<Album>
}

@Dao
interface FileDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(file: VaultFile)

    @Query("SELECT * FROM files WHERE id = :id")
    suspend fun get(id: String): VaultFile?

    /** Callers pass at most [BULK_CHUNK] ids at a time. */
    @Query("SELECT * FROM files WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<VaultFile>

    /** Which of [ids] are in the vault, again whenever that changes. At most [BULK_CHUNK] at a time. */
    @Query("SELECT id FROM files WHERE id IN (:ids)")
    fun observePresent(ids: List<String>): Flow<List<String>>

    /** The ids of every file of these kinds (by name, as stored). */
    @Query("SELECT id FROM files WHERE kind IN (:kinds)")
    suspend fun idsOfKinds(kinds: List<String>): List<String>

    @Query("SELECT * FROM files ORDER BY takenAt DESC")
    fun observeAll(): Flow<List<VaultFile>>

    /** When each photo, GIF and video was taken; again whenever any file changes. */
    @Query("SELECT takenAt FROM files WHERE kind IN ('PHOTO', 'GIF', 'VIDEO')")
    fun observeMediaTimes(): Flow<List<Long>>

    /** Files of these kinds (by name, as stored) taken from [first] to [last], both included. */
    @Query("SELECT * FROM files WHERE takenAt BETWEEN :first AND :last AND kind IN (:kinds)")
    suspend fun mediaBetween(first: Long, last: Long, kinds: List<String>): List<VaultFile>

    @Query("SELECT kind, COUNT(*) AS count, COALESCE(SUM(sizeBytes), 0) AS bytes FROM files GROUP BY kind")
    fun observeTotals(): Flow<List<KindTotal>>

    @Query("SELECT COUNT(*) FROM files WHERE sha256 = :sha256")
    suspend fun countWithHash(sha256: String): Int

    @Query("DELETE FROM files WHERE id = :id")
    suspend fun delete(id: String)

    /** A shredded file's look must go with it. */
    @Query("DELETE FROM embeddings WHERE id = :id")
    suspend fun deleteEmbedding(id: String)

    /** Where the user stopped in it. */
    @Query("DELETE FROM playback_positions WHERE id = :id")
    suspend fun deletePosition(id: String)

    @Query("DELETE FROM shredding WHERE id = :id")
    suspend fun deleteSetAside(id: String)

    /** And what the search model saw in it. */
    @Query("DELETE FROM clip_embeddings WHERE id = :id")
    suspend fun deleteClipEmbedding(id: String)

    @Query("UPDATE files SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE files SET albumId = :albumId WHERE id = :id")
    suspend fun setAlbum(id: String, albumId: String?)

    /** Bulk versions for multi-select; callers pass at most [BULK_CHUNK] ids at a time. */
    @Query("UPDATE files SET favorite = :favorite WHERE id IN (:ids)")
    suspend fun setFavoriteAll(ids: List<String>, favorite: Boolean)

    @Query("UPDATE files SET albumId = :albumId WHERE id IN (:ids)")
    suspend fun setAlbumAll(ids: List<String>, albumId: String?)

    @Query("UPDATE files SET phash = :phash WHERE id = :id")
    suspend fun setPhash(id: String, phash: Long)

    @Query("UPDATE files SET vframes = :frames WHERE id = :id")
    suspend fun setVideoFrames(id: String, frames: ByteArray)

    @Query("SELECT * FROM files")
    suspend fun all(): List<VaultFile>

    @Query("SELECT COUNT(*) FROM files")
    suspend fun count(): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM files")
    suspend fun totalBytes(): Long

    /**
     * One page of files, walked by id rather than by position, so that exporting a vault of
     * hundreds of thousands of files never holds them all in memory and never gets slower the
     * further through it gets. Start with an empty [afterId].
     */
    @Query("SELECT * FROM files WHERE id > :afterId ORDER BY id LIMIT :limit")
    suspend fun pageAfter(afterId: String, limit: Int): List<VaultFile>

    @Query("SELECT * FROM files WHERE albumId = :albumId ORDER BY takenAt DESC")
    fun observeInAlbum(albumId: String): Flow<List<VaultFile>>

    @Query("SELECT * FROM files WHERE favorite = 1 ORDER BY takenAt DESC")
    fun observeFavorites(): Flow<List<VaultFile>>

    /**
     * Case-insensitive name search. [pattern] must already be a LIKE pattern with `%`, `_` and
     * `\` escaped (see [likePattern]).
     */
    @Query("SELECT * FROM files WHERE name LIKE :pattern ESCAPE '\\' ORDER BY takenAt DESC LIMIT 300")
    fun search(pattern: String): Flow<List<VaultFile>>
}

@Dao
interface EmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(embedding: FileEmbedding)

    @Query("SELECT vector FROM embeddings WHERE id = :id")
    suspend fun vector(id: String): ByteArray?

    /**
     * Photos, GIFs and videos the current model ([versionHex], e.g. "01") hasn't looked at yet,
     * oldest sealed first. Looks from an older model count as not looked at.
     */
    @Query("SELECT f.* FROM files f LEFT JOIN embeddings e ON e.id = f.id WHERE (e.id IS NULL OR hex(substr(e.vector, 1, 1)) != :versionHex) AND f.kind IN ('PHOTO', 'GIF', 'VIDEO') ORDER BY f.sealedAt")
    suspend fun pending(versionHex: String): List<VaultFile>

    /**
     * Photos, GIFs and videos missing a current look from either model: the similarity one
     * ([similarHex]) or the search one ([clipHex]). Oldest sealed first.
     */
    @Query(
        "SELECT f.* FROM files f LEFT JOIN embeddings e ON e.id = f.id LEFT JOIN clip_embeddings c ON c.id = f.id " +
            "WHERE (e.id IS NULL OR hex(substr(e.vector, 1, 1)) != :similarHex OR c.id IS NULL OR hex(substr(c.vector, 1, 1)) != :clipHex) " +
            "AND f.kind IN ('PHOTO', 'GIF', 'VIDEO') ORDER BY f.sealedAt",
    )
    suspend fun pendingEither(similarHex: String, clipHex: String): List<VaultFile>

    /** Stores a look only while its file is still there, so a shred racing a scan leaves nothing. */
    @Query("INSERT OR REPLACE INTO embeddings (id, vector) SELECT :id, :vector WHERE EXISTS (SELECT 1 FROM files WHERE id = :id)")
    suspend fun putIfPresent(id: String, vector: ByteArray)

    /** One page of looks, walked by id so a large vault is never held in memory at once. */
    @Query("SELECT e.* FROM embeddings e INNER JOIN files f ON f.id = e.id WHERE e.id > :afterId ORDER BY e.id LIMIT :limit")
    suspend fun pageAfter(afterId: String, limit: Int): List<FileEmbedding>

    /** Looks left behind by files that are gone (removed before this table existed, or mid-shred). */
    @Query("DELETE FROM embeddings WHERE id NOT IN (SELECT id FROM files)")
    suspend fun dropOrphans()

    /** Both looks for a list of files; callers pass at most [BULK_CHUNK] ids at a time. */
    @Query("SELECT * FROM clip_embeddings WHERE id IN (:ids)")
    suspend fun clipVectors(ids: List<String>): List<ClipEmbedding>

    @Query("SELECT * FROM embeddings WHERE id IN (:ids)")
    suspend fun vectors(ids: List<String>): List<FileEmbedding>

    @Query("SELECT vector FROM clip_embeddings WHERE id = :id")
    suspend fun clipVector(id: String): ByteArray?

    /** Stores a search look only while its file is still there. */
    @Query("INSERT OR REPLACE INTO clip_embeddings (id, vector) SELECT :id, :vector WHERE EXISTS (SELECT 1 FROM files WHERE id = :id)")
    suspend fun putClipIfPresent(id: String, vector: ByteArray)

    /** One page of search looks, walked by id. */
    @Query("SELECT c.* FROM clip_embeddings c INNER JOIN files f ON f.id = c.id WHERE c.id > :afterId ORDER BY c.id LIMIT :limit")
    suspend fun clipPageAfter(afterId: String, limit: Int): List<ClipEmbedding>

    @Query("DELETE FROM clip_embeddings WHERE id NOT IN (SELECT id FROM files)")
    suspend fun dropClipOrphans()

    /** Photos, GIFs and videos, and how many of them the search model has a current look at. */
    @Query("SELECT COUNT(*) FROM files WHERE kind IN ('PHOTO', 'GIF', 'VIDEO')")
    suspend fun mediaCount(): Int

    @Query("SELECT COUNT(*) FROM clip_embeddings c INNER JOIN files f ON f.id = c.id WHERE hex(substr(c.vector, 1, 1)) = :clipHex")
    suspend fun clipCount(clipHex: String): Int
}

/** "50% off_sale" → "%50\% off\_sale%": matches the text literally anywhere in a name. */
fun likePattern(query: String): String =
    "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

@Database(
    entities = [VaultFile::class, Album::class, FileEmbedding::class, ClipEmbedding::class, KeptSet::class, ShreddingFile::class, PlaybackPosition::class],
    version = 9,
    exportSchema = true,
    autoMigrations = [androidx.room.AutoMigration(from = 1, to = 2), androidx.room.AutoMigration(from = 2, to = 3), androidx.room.AutoMigration(from = 4, to = 5), androidx.room.AutoMigration(from = 5, to = 6), androidx.room.AutoMigration(from = 6, to = 7), androidx.room.AutoMigration(from = 7, to = 8), androidx.room.AutoMigration(from = 8, to = 9)],
)
abstract class IndexDatabase : RoomDatabase() {
    abstract fun files(): FileDao
    abstract fun albums(): AlbumDao
    abstract fun embeddings(): EmbeddingDao
    abstract fun keptSets(): KeptSetDao
    abstract fun shredding(): ShreddingDao
    abstract fun positions(): PlaybackPositionDao

    companion object {
        init {
            System.loadLibrary("sqlcipher")
        }

        /**
         * Opens the SQLCipher database with [key] (256 bits derived from the master key).
         * SQLCipher reuses the same array whenever it opens another connection, so the caller
         * must keep it intact until the database is closed, and wipe it afterwards.
         */
        fun open(context: Context, file: File, key: ByteArray): IndexDatabase {
            file.parentFile?.mkdirs()
            return Room.databaseBuilder(context, IndexDatabase::class.java, file.absolutePath)
                .openHelperFactory(SupportOpenHelperFactory(key))
                .addMigrations(GIFS_GET_THEIR_OWN_KIND)
                .build()
        }
    }
}

/**
 * GIFs used to count as photos. The column is unchanged, so only the rows need rewriting; files
 * already in the vault move to the new kind on first unlock.
 */
val GIFS_GET_THEIR_OWN_KIND = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // Matches FileStore.normalise: case and any parameter after ';' are ignored.
        db.execSQL(
            "UPDATE files SET kind = 'GIF' WHERE " +
                "lower(trim(CASE WHEN instr(mimeType, ';') > 0 THEN substr(mimeType, 1, instr(mimeType, ';') - 1) ELSE mimeType END)) = 'image/gif'",
        )
    }
}

/** SQLite caps the number of bound parameters; bulk updates go in chunks of this size. */
const val BULK_CHUNK = 500

/**
 * Keeps a screen's reading of the index from bringing the app down when its vault goes away.
 *
 * These flows are watching an encrypted database that can be closed, or destroyed outright, at
 * any moment: the vault locks, the user deletes it, ten wrong attempts wipe it. A query already
 * on its way then fails on a closed connection — or on a file that is no longer the database it
 * was — and that lands on the collector rather than anywhere it could be handled.
 *
 * There is nothing to show once the vault is gone, and the screen is on its way to the lock
 * screen anyway, so the flow ends quietly with [fallback] instead.
 */
fun <T> Flow<T>.whileOpen(fallback: T): Flow<T> = catch { emit(fallback) }
