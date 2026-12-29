package com.shahaabapps.obscura.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.shahaabapps.obscura.backup.BackupDir
import com.shahaabapps.obscura.backup.SafBackupDir
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExportProgress(
    val running: Boolean = false,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val exported: Int = 0,
    val failed: Int = 0,
    val bytesTotal: Long = 0,
    val bytesDone: Long = 0,
    /** Files already at the destination from an earlier run, counted as done without copying. */
    val skipped: Int = 0,
    /** Set when the system stopped a long export; running it again carries on where it left off. */
    val paused: Boolean = false,
    /** Set when the destination has not got the room: what is still needed, and what is free. */
    val shortBy: Long = 0,
    /** Copies taken away because the files they were made from are no longer in the vault. */
    val removed: Int = 0,
    /** The folder the copies went into, when it is not the usual [ExportManager.FOLDER]. */
    val folder: String? = null,
    val error: String? = null,
    /** Which vault the copies come from. The other one never sees it. */
    val inDecoy: Boolean = false,
) {
    /** Ended before it was done, which the user may not know if the vault locked. */
    val cutShort: Boolean get() = finished && (cancelled || paused)

    val fraction: Float
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            total > 0 -> done.toFloat() / total
            else -> 0f
        }
}

/**
 * Saves decrypted copies of sealed files outside the vault: into a folder or USB drive picked
 * with the system picker, or into a single file the user named. Copies leave the vault's
 * protection, so the UI asks first. Decryption streams straight into the destination; nothing
 * decrypted is written anywhere else. Runs in the background with the vault held open.
 */
@Singleton
class ExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: VaultSession,
    private val autoLock: AutoLock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("obscura.export", Context.MODE_PRIVATE)

    private val _progress = MutableStateFlow(ExportProgress())
    val progress: StateFlow<ExportProgress> = _progress.asStateFlow()

    /** One export: the vault it copies from, where to, and the one hold it has on the vault. */
    private inner class Run(val vault: OpenVault, val place: String) {
        lateinit var job: Job
        private val released = AtomicBoolean(false)

        fun release() {
            if (released.compareAndSet(false, true)) autoLock.release()
        }

        /** Whether the two could be writing to the same place, or are of the same vault. */
        fun meets(other: Run): Boolean = vault.isDecoy == other.vault.isDecoy ||
            place.startsWith(other.place) || other.place.startsWith(place)

        suspend fun stillGoing() {
            coroutineContext.ensureActive()
            if (session.openVault !== vault) throw CancellationException("The vault locked")
        }
    }

    /** The export being shown. One the lock cut off isn't, even while it lets go of a slow drive. */
    @Volatile private var current: Run? = null

    /** Every export whose work has not wound down yet, the cut-off ones among them. */
    private val unfinished = mutableListOf<Run>()

    /** True while any export, cut off or not, may still have a half-written copy to take away. */
    private val _windingDown = MutableStateFlow(false)
    val windingDown: StateFlow<Boolean> = _windingDown.asStateFlow()

    private fun report(of: Run, change: (ExportProgress) -> ExportProgress) = _progress.update { if (current === of) change(it) else it }

    init {
        // A lock of any kind stops an export at once, even mid-file.
        scope.launch {
            session.state.collect { state -> synchronized(this@ExportManager) { onVault(state) } }
        }
    }

    private fun onVault(state: VaultState) {
        val ended = current?.takeIf { session.openVault !== it.vault }
        if (ended != null) {
            // Over as far as anyone is told, though the file it was on may take a while to give
            // up: the next vault opened may be the other one, and must not find it still going.
            letGo(ended)
            _progress.update { if (it.running) it.copy(running = false, finished = true, cancelled = true) else it }
        }
        // Already exporting from the vault open now: what is shown is about that.
        if (current != null) return
        val last = _progress.value
        when {
            // Deleted or wiped: what it was exporting is nothing to do with the next one.
            state is VaultState.NoVault -> _progress.value = ExportProgress()
            // What is kept for its own vault is counts, never the name of a file.
            state !is VaultState.Unlocked -> _progress.update { it.copy(error = null) }
            // A run that finished has had its say by the next unlock. One that was cut short is
            // kept until its own vault is open again, so that vault can say so; the other vault
            // never sees it (see [onlyOwn]).
            !last.running && !last.cutShort -> _progress.value = ExportProgress()
            else -> _progress.update { it.copy(error = null) }
        }
    }

    /** Stops [run], and stops listening to it. */
    private fun letGo(run: Run) {
        run.job.cancel()
        run.release()
        if (current === run) current = null
    }

    /**
     * Starts [work] copying from the open vault to [place]; false when that vault is already
     * being exported.
     *
     * An export the lock cut off may still be stuck on a slow drive, with a half-written copy to
     * take away once it comes unstuck. A new one from the same vault, or into the same folder,
     * waits for that before touching anything: the copy taken away could otherwise be its own.
     */
    @Synchronized
    private fun begin(vault: OpenVault, place: String, startService: Boolean, progress: ExportProgress, work: suspend (Run) -> Unit): Boolean {
        current?.let {
            if (it.vault === vault && _progress.value.running) return false
            letGo(it)
        }
        if (startService && !startService()) return false
        val run = Run(vault, place)
        val before = unfinished.filter { it.meets(run) }.map { it.job }
        _progress.value = progress.copy(running = true, inDecoy = vault.isDecoy)
        current = run
        unfinished += run
        _windingDown.value = true
        autoLock.hold()
        // ATOMIC: a run stopped before its first step still gets to the finally below, which is
        // what lets go of the vault.
        run.job = scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                before.forEach { it.join() }
                run.stillGoing()
                work(run)
            } catch (e: CancellationException) {
                report(run) { it.copy(running = false, finished = true, cancelled = true, error = it.error.takeIf { session.openVault === vault }) }
            } catch (e: Exception) {
                // Failing because the vault closed is being stopped, and the reason can name a file.
                val open = session.openVault === vault
                report(run) {
                    it.copy(running = false, finished = true, cancelled = !open, error = if (open) "The export stopped: ${e.message}" else null)
                }
            } finally {
                synchronized(this@ExportManager) {
                    unfinished -= run
                    _windingDown.value = unfinished.isNotEmpty()
                    if (current === run) current = null
                }
                run.release()
            }
        }
        return true
    }

    /** Saves [files] into a folder picked with OpenDocumentTree. */
    fun exportToFolder(tree: Uri, files: List<VaultFile>, startService: Boolean = true): Boolean =
        exportToFolder(SafBackupDir(context, tree), files, startService)

    fun exportToFolder(folder: BackupDir, files: List<VaultFile>, startService: Boolean = true): Boolean {
        val taken = runCatching { folder.list().map { it.name.lowercase() }.toMutableSet() }.getOrDefault(mutableSetOf())
        return run(files, folder.place, startService) { file ->
            val name = uniqueName(file.name, taken)
            taken += name.lowercase()
            Target(open = { folder.write(name, file.mimeType) }, discard = { runCatching { folder.delete(name) } })
        }
    }

    /**
     * Saves a decrypted copy of everything in the vault into [tree], a folder picked with
     * OpenDocumentTree.
     *
     * Built for a vault far larger than memory: files are walked a page at a time rather than
     * listed in one go, and each one is streamed straight from the vault into the destination.
     * Copies go into one folder of its own making, with a list beside them recording what a
     * copy cannot carry itself: the date each file was taken, its album, and whether it was a
     * favourite.
     *
     * It can be run again. A copy already there under the same name and the same size is left
     * alone and counted as done, so a run that was interrupted — by the system's limit on how
     * long a background job may go on, by a drive being unplugged, or by the user — carries on
     * where it stopped instead of starting over or making a second copy of everything.
     */
    fun exportEverything(tree: Uri, startService: Boolean = true): Boolean =
        exportEverything(SafBackupDir(context, tree), startService)

    fun exportEverything(destination: BackupDir, startService: Boolean = true): Boolean {
        val vault = session.openVault ?: return false
        return begin(vault, destination.place, startService, ExportProgress()) { thisRun ->
            var index: java.io.Writer? = null
            try {
                val files = vault.database.files()
                val count = files.count()
                val bytes = files.totalBytes()
                report(thisRun) { it.copy(total = count, bytesTotal = bytes) }

                // Everything goes inside a folder Obscura makes, so the folder the user picked
                // is left as they had it and anything within this one can be taken as this
                // export's own work when carrying on later. With it comes what the last run into
                // it recorded: which file each copy is. Without that a copy is only a name and a
                // size, and a different file that happens to share both would be taken for
                // finished work.
                val mark = markOf(vault)
                val (folder, recorded) = folderFor(destination, vault, mark)
                if (folder.name.isNotEmpty() && folder.name != FOLDER) report(thisRun) { it.copy(folder = folder.name) }

                // Whether there is room, before anything is copied. Only what is missing counts:
                // a run being carried on may need far less than the whole vault.
                val free = destination.availableBytes()
                if (free != null) {
                    val needed = _progress.value.bytesTotal - alreadyThere(folder)
                    if (needed > free) {
                        report(thisRun) {
                            it.copy(
                                running = false,
                                finished = true,
                                shortBy = needed - free,
                                error = "There is not enough room in that folder.",
                            )
                        }
                        return@begin
                    }
                }

                // The folder as this run found it. A failure to read it stops the run rather
                // than passing for an empty folder, which would copy everything a second time.
                val here = folder.list().associate { it.name.lowercase() to it.size }.toMutableMap()

                // Every name this run is responsible for, whether it copied it or found it
                // already there.
                val mine = mutableSetOf<String>()

                // Which names more than one file in the vault wants. A file's name must depend
                // only on the file itself: working it out from the files walked before it would
                // mean that shredding one file changes another's name, and the copy left under
                // the old name could then be mistaken for that other file's finished work.
                val shared = sharedNames(files)

                val albums = runCatching { vault.database.albums().all().associate { it.id to it.name } }
                    .getOrDefault(emptyMap())
                // The list beside the copies is worth having, but it is not the copies. If
                // it cannot be written the files still go out, and that is said at the end
                // rather than reported as the whole export having failed.
                var indexFailed = false
                val rows = mutableListOf<String>()
                fun note(line: String) {
                    if (recorded.isNotEmpty()) rows += line
                    val writer = index
                    if (writer == null || indexFailed) return
                    // Flushed as it goes: a run that is killed outright cannot tidy up after
                    // itself, and an empty list beside real copies is worse than none at all.
                    runCatching {
                        writer.write(line)
                        writer.flush()
                    }.onFailure { indexFailed = true }
                }
                runCatching {
                    index = folder.write(INDEX, "text/csv").bufferedWriter()
                }.onFailure { indexFailed = true }
                val heading = "exported name,original name,taken,kind,size in bytes,album,favourite,id,$mark\n"
                note(heading)
                // What the last run knew goes back in at once, and this run's rows after it are
                // the ones that count. If this one is killed while copying, or its drive pulled
                // out, the next still knows every copy: which to skip, and which to take away
                // because its file has since been shredded.
                runCatching {
                    index?.let { writer ->
                        recorded.forEach { (name, copy) -> if (name in here) writer.write(copy.row + "\n") }
                        writer.flush()
                    }
                }.onFailure { indexFailed = true }

                var afterId = ""
                while (true) {
                    thisRun.stillGoing()
                    val page = files.pageAfter(afterId, PAGE)
                    if (page.isEmpty()) break
                    afterId = page.last().id

                    for (file in page) {
                        thisRun.stillGoing()

                        val name = exportName(file, shared)
                        mine += name.lowercase()
                        val start = _progress.value.bytesDone

                        // Already written, whole, by an earlier run: leave it be. A copy of the
                        // wrong size is this export's own half-written file from a run that was
                        // killed outright, and is written over rather than left behind.
                        if (here[name.lowercase()] == file.sizeBytes &&
                            recorded[name.lowercase()]?.id == file.id
                        ) {
                            note(indexRow(file, name, albums))
                            report(thisRun) {
                                it.copy(
                                    done = it.done + 1,
                                    skipped = it.skipped + 1,
                                    bytesDone = it.bytesDone + file.sizeBytes,
                                )
                            }
                            continue
                        }

                        val replacing = here.containsKey(name.lowercase())
                        here[name.lowercase()] = file.sizeBytes
                        try {
                            vault.files.open(file).use { input ->
                                // Only a rewrite needs the destination looked up; a new file is
                                // created straight out, which matters when there are thousands.
                                val out = if (replacing) folder.write(name, file.mimeType) else folder.writeNew(name, file.mimeType)
                                out.use {
                                    copy(input, it, stillOpen = { session.openVault === vault }) { n ->
                                        report(thisRun) { it.copy(bytesDone = start + n) }
                                    }
                                }
                            }
                            // Closing the copy can itself have waited on a slow drive.
                            thisRun.stillGoing()
                            // Best effort: most folders picked through the system picker will not
                            // allow it. The date inside a photo or video is carried across either
                            // way, and the index has it for everything.
                            runCatching { folder.setModified(name, file.takenAt) }
                            note(indexRow(file, name, albums))
                            report(thisRun) {
                                it.copy(done = it.done + 1, exported = it.exported + 1, bytesDone = start + file.sizeBytes)
                            }
                        } catch (e: CancellationException) {
                            runCatching { folder.delete(name) }
                            throw e
                        } catch (e: Exception) {
                            // A half-written copy is worse than none: the next run would take it
                            // for finished work if its size happened to match.
                            runCatching { folder.delete(name) }
                            // The vault closing mid-read surfaces as an ordinary failure from
                            // the cipher. It is not the file's fault and must not be counted
                            // against it: the run was stopped.
                            if (session.openVault !== vault) {
                                throw CancellationException("The vault locked")
                            }
                            here.remove(name.lowercase())
                            // A full drive will fail every remaining file in turn, which tells
                            // the user nothing useful. Say it once and stop.
                            val room = destination.availableBytes()
                            if (room != null && room < file.sizeBytes) {
                                report(thisRun) {
                                    it.copy(
                                        running = false,
                                        finished = true,
                                        done = it.done + 1,
                                        failed = it.failed + 1,
                                        shortBy = file.sizeBytes - room,
                                        error = "The folder ran out of room.",
                                    )
                                }
                                return@begin
                            }
                            report(thisRun) {
                                it.copy(
                                    done = it.done + 1,
                                    failed = it.failed + 1,
                                    bytesDone = start + file.sizeBytes,
                                    error = "A file could not be copied: ${e.message}",
                                )
                            }
                        }
                    }
                }
                // A file shredded from the vault leaves its decrypted copy sitting here, named
                // by nothing and expected by nobody -- the opposite of what shredding is for.
                // Only copies this export is known to have made are removed, so anything of the
                // user's own that shares the folder is left alone.
                var removed = 0
                var kept = 0
                recorded.keys.filterNot { it in mine }.forEach { gone ->
                    thisRun.stillGoing()
                    val actual = folder.list().firstOrNull { it.name.equals(gone, ignoreCase = true) }
                    if (actual != null) {
                        runCatching { folder.delete(actual.name) }
                            .onSuccess { removed++ }
                            .onFailure {
                                // Still known, so the next run tries again.
                                kept++
                                note(recorded.getValue(gone).row + "\n")
                            }
                    }
                }
                if (removed > 0) report(thisRun) { it.copy(removed = removed) }

                runCatching { index?.close() }.onFailure { indexFailed = true }
                index = null
                // Every copy is accounted for: the list again, without what the last run left in it.
                if (recorded.isNotEmpty() && !indexFailed) {
                    thisRun.stillGoing()
                    runCatching {
                        folder.write(INDEX, "text/csv").bufferedWriter().use { writer ->
                            // The heading out first: it is what says whose the folder is.
                            rows.forEachIndexed { i, row ->
                                writer.write(row)
                                if (i == 0) writer.flush()
                            }
                        }
                    }.onFailure { indexFailed = true }
                }
                report(thisRun) {
                    it.copy(
                        running = false,
                        finished = true,
                        error = when {
                            kept == 1 -> "1 copy of a file no longer in your vault could not be taken away. Delete it yourself, or export again."
                            kept > 0 -> "%,d copies of files no longer in your vault could not be taken away. Delete them yourself, or export again.".format(kept)
                            indexFailed -> "Every file was copied, but the list beside them could not be written."
                            else -> it.error
                        },
                    )
                }
            } finally {
                // The list is kept even when the run breaks off. A row is only written once its
                // file is actually there, and each one is flushed as it goes, so what survives
                // is a true account of how far the run got -- and it is what lets the next run
                // tell which copies are already its own work.
                runCatching { index?.close() }
            }
        }
    }

    /** What the last run wrote about one copy: the file it is of, and the whole row. */
    private class Recorded(val id: String, val row: String)

    /**
     * The folder for [vault]'s copies, and what is recorded in it. A folder holding another vault's
     * is left exactly as it is, and the next name tried: everything in the chosen one is this
     * vault's to write over and take away, and those may be the only copies there are.
     */
    private suspend fun folderFor(destination: BackupDir, vault: OpenVault, mark: String): Pair<BackupDir, Map<String, Recorded>> {
        var n = 1
        while (true) {
            val folder = destination.directory(if (n == 1) FOLDER else "$FOLDER $n")
            val (theirs, recorded) = readIndex(folder)
            val ours = when {
                theirs != null -> theirs == mark
                // A list from before vaults were marked is this one's if any file in it is.
                recorded.isNotEmpty() -> recorded.values.map { it.id }.chunked(PAGE).any { vault.database.files().getAll(it).isNotEmpty() }
                // Nothing says whose the copies are, so they are nobody's to write over.
                else -> folder.list().all { it.name.equals(INDEX, ignoreCase = true) }
            }
            if (ours) return folder to recorded
            n++
        }
    }

    /**
     * Tells one vault's list from another's. Made from the vault's own key, so it matches nothing
     * else the vault leaves about, a backup or a recovery sheet say, and gives nothing of it away.
     */
    private fun markOf(vault: OpenVault): String {
        val key = vault.keys.deriveKey("export-mark")
        try {
            return MARK + key.take(8).joinToString("") { "%02x".format(it) }
        } finally {
            key.fill(0)
        }
    }

    /**
     * Which vault the list here is of, and the copies a previous run recorded in it, by name.
     *
     * Empty when there is no list, or it is from a version that did not record the id. One that is
     * there but can't be read stops the export: its copies can't be told from anyone else's.
     */
    private fun readIndex(folder: BackupDir): Pair<String?, Map<String, Recorded>> {
        val node = folder.list().firstOrNull { it.name.equals(INDEX, ignoreCase = true) }
            ?: return null to emptyMap()
        var mark: String? = null
        val rows = mutableMapOf<String, Recorded>()
        node.read().bufferedReader().useLines { lines ->
            lines.forEachIndexed { at, line ->
                if (at == 0) {
                    mark = splitRow(line).lastOrNull()?.takeIf { it.startsWith(MARK) }
                    return@forEachIndexed
                }
                val fields = splitRow(line)
                if (fields.size >= 8) {
                    val name = fields[0]
                    val id = fields[7]
                    if (name.isNotEmpty() && id.isNotEmpty()) rows[name.lowercase()] = Recorded(id, line)
                }
            }
        }
        return mark to rows
    }

    /** Splits one row of the list, honouring the quotes it was written with. */
    private fun splitRow(line: String): List<String> {
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    field.append('"')
                    i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    fields += field.toString()
                    field.setLength(0)
                }
                else -> field.append(c)
            }
            i++
        }
        fields += field.toString()
        return fields
    }

    /** One line of the index: what a copy cannot carry on its own. */
    private fun indexRow(file: VaultFile, name: String, albums: Map<String, String>): String {
        fun quote(value: String) = '"' + value.replace("\"", "\"\"") + '"'
        val taken = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(java.time.ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(file.takenAt))
        return listOf(
            quote(name),
            quote(file.name),
            quote(taken),
            quote(file.kind.name.lowercase()),
            file.sizeBytes.toString(),
            quote(file.albumId?.let { albums[it] } ?: ""),
            if (file.favorite) "yes" else "no",
            // Which file in the vault this copy is. A later run reads it back to tell a finished
            // copy of this file from a copy of something else that shared its name and size.
            quote(file.id),
        ).joinToString(",") + "\n"
    }

    /**
     * The names that more than one file in the vault wants, so those files can be told apart by
     * something of their own rather than by the order they happen to be walked in.
     */
    private suspend fun sharedNames(files: com.shahaabapps.obscura.vault.FileDao): Set<String> {
        val seen = mutableSetOf<String>()
        val twice = mutableSetOf<String>()
        var afterId = ""
        while (true) {
            coroutineContext.ensureActive()
            val page = files.pageAfter(afterId, PAGE)
            if (page.isEmpty()) break
            afterId = page.last().id
            for (file in page) {
                val clean = uniqueName(file.name, emptySet()).lowercase()
                if (!seen.add(clean)) twice += clean
            }
        }
        return twice
    }

    /**
     * Remembers the folder an export is going to, with access that survives the app being
     * closed, so a run the system stopped can be carried on without picking it again.
     */
    fun rememberDestination(tree: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val previous = prefs.getString(destinationKey, null)?.let(Uri::parse)
        runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }
        // Hold on to one folder at a time: these grants are capped, and an old one is standing
        // write access to a folder holding a decrypted copy of the vault.
        if (previous != null && previous != tree) {
            runCatching { context.contentResolver.releasePersistableUriPermission(previous, flags) }
        }
        prefs.edit().putString(destinationKey, tree.toString()).apply()
    }

    /** The remembered folder, if access to it still holds. */
    fun destination(): Uri? {
        val uri = prefs.getString(destinationKey, null)?.let(Uri::parse) ?: return null
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        return uri.takeIf { granted }
    }

    fun forgetDestination() {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        prefs.getString(destinationKey, null)?.let(Uri::parse)?.let {
            runCatching { context.contentResolver.releasePersistableUriPermission(it, flags) }
        }
        prefs.edit().remove(destinationKey).apply()
    }

    /** Forgets both vaults' destinations, for a wipe that is meant to leave no trace. */
    fun forgetEveryDestination() {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        listOf("destination", "decoy.destination").forEach { key ->
            prefs.getString(key, null)?.let(Uri::parse)?.let {
                runCatching { context.contentResolver.releasePersistableUriPermission(it, flags) }
            }
        }
        prefs.edit().clear().apply()
    }

    /**
     * The decoy vault keeps its own destination, as backups do. Otherwise opening the decoy
     * would show that some other session had set up an export, and the whole point of it is that
     * there is nothing to see.
     */
    private val destinationKey: String
        get() = if (session.openVault?.isDecoy == true) "decoy.destination" else "destination"

    /** Carries on into the folder already chosen. */
    fun continueEverything(startService: Boolean = true): Boolean {
        val tree = destination() ?: return false
        return exportEverything(tree, startService)
    }

    /** How much of the vault is already sitting at the destination from an earlier run. */
    private fun alreadyThere(root: BackupDir): Long = runCatching {
        root.list().filter { !it.isDirectory }.sumOf { it.size }
    }.getOrDefault(0L)

    /** Stops the run and says it can be picked up again, for the system's own time limit. */
    fun pauseForTimeLimit() {
        if (!_progress.value.running) return
        _progress.update { it.copy(paused = true) }
        current?.job?.cancel()
    }

    /** Saves one file to a document created with CreateDocument. */
    fun exportFile(target: Uri, file: VaultFile, startService: Boolean = true): Boolean =
        run(listOf(file), target.toString(), startService) {
        Target(
            open = { context.contentResolver.openOutputStream(target, "wt") ?: error("That location can't be written to") },
            discard = { runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) } },
        )
    }

    fun cancel() {
        current?.job?.cancel()
    }

    /** Removes a document the save picker created for an export that didn't happen. */
    fun discard(target: Uri) {
        runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) }
    }

    /** Clears a finished run so the next export starts fresh. */
    fun reset() {
        if (!_progress.value.running) _progress.value = ExportProgress()
    }

    private class Target(val open: () -> OutputStream, val discard: () -> Unit)

    /** Brings the foreground service up, so the copying survives leaving the app. */
    private fun startService(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
        true
    } catch (e: Exception) {
        _progress.value = ExportProgress(finished = true, error = "The export couldn't start: ${e.message}", inDecoy = session.openVault?.isDecoy == true)
        false
    }

    private fun run(files: List<VaultFile>, place: String, startService: Boolean, targetFor: (VaultFile) -> Target): Boolean {
        val vault = session.openVault ?: return false
        if (files.isEmpty()) return false
        return begin(vault, place, startService, ExportProgress(total = files.size, bytesTotal = files.sumOf { it.sizeBytes })) { thisRun ->
            for (file in files) {
                thisRun.stillGoing()
                val start = _progress.value.bytesDone
                val target = targetFor(file)
                try {
                    vault.files.open(file).use { input ->
                        target.open().use { output ->
                            copy(input, output, stillOpen = { session.openVault === vault }) { n -> report(thisRun) { it.copy(bytesDone = start + n) } }
                        }
                    }
                    report(thisRun) { it.copy(done = it.done + 1, exported = it.exported + 1, bytesDone = start + file.sizeBytes) }
                } catch (e: CancellationException) {
                    target.discard()
                    throw e
                } catch (e: Exception) {
                    target.discard()
                    // The vault closing mid-read is the run being stopped, not the file
                    // failing to copy.
                    if (session.openVault !== vault) {
                        throw CancellationException("The vault locked")
                    }
                    report(thisRun) { it.copy(done = it.done + 1, failed = it.failed + 1, bytesDone = start + file.sizeBytes, error = "${file.name}: ${e.message}") }
                }
            }
            report(thisRun) { it.copy(running = false, finished = true) }
        }
    }

    private suspend fun copy(input: InputStream, output: OutputStream, stillOpen: () -> Boolean, onProgress: (Long) -> Unit) {
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        var reported = 0L
        while (true) {
            coroutineContext.ensureActive()
            if (!stillOpen()) throw CancellationException("The vault locked")
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            total += n
            if (total - reported >= 1 shl 20) {
                reported = total
                onProgress(total)
            }
        }
        output.flush()
    }

    companion object {
        /** How many rows are held at a time while walking the whole vault. */
        private const val PAGE = 500

        /**
         * Obscura makes this folder inside the one the user picked and treats what is in it as
         * its own, so carrying on later never has to guess whether a file is a copy it made or
         * something of the user's that happens to share a name.
         */
        const val FOLDER = "Obscura export"

        /** Begins the mark in the list's first line that says which vault it is of. */
        private const val MARK = "vault "

        /** Everything the copies cannot carry themselves: dates, albums, favourites. */
        const val INDEX = "Obscura index.csv"

        /**
         * What a file is called at the destination. It depends on the file alone: its own name,
         * and a short piece of its id when some other file in the vault wants that name too. So
         * a file keeps its name whatever else is added or shredded, which is what lets a later
         * run tell a finished copy from one that was never made.
         */
        fun exportName(file: VaultFile, shared: Set<String>): String {
            val clean = uniqueName(file.name, emptySet())
            // A name is contested when another file wants it, when it is the index's own name,
            // or when it already looks like a name this gives out -- otherwise a file called
            // "beach [1a2b3c].jpg" could be handed the very name meant for another file's copy.
            val contested = clean.lowercase() in shared ||
                clean.equals(INDEX, ignoreCase = true) ||
                LOOKS_MARKED.containsMatchIn(clean)
            if (!contested) return clean
            // The whole id, not a piece of it: two files that both want one name must never be
            // able to arrive at the same one, however many files the vault holds.
            val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
            return clean.substring(0, dot) + " [" + file.id + "]" + clean.substring(dot)
        }

        /** The shape of a name this gives out, so a file called that is never mistaken for one. */
        private val LOOKS_MARKED = Regex("""\[[0-9a-fA-F]{6,}]""")


        /** "beach.jpg", then "beach (2).jpg", "beach (3).jpg"… so exports never overwrite. */
        fun uniqueName(name: String, taken: Set<String>): String {
            val clean = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().ifEmpty { "file" }
            if (clean.lowercase() !in taken) return clean
            val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
            val (base, ext) = clean.substring(0, dot) to clean.substring(dot)
            var n = 2
            while ("$base ($n)$ext".lowercase() in taken) n++
            return "$base ($n)$ext"
        }
    }
}
