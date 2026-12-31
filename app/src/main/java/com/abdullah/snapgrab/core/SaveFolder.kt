package com.abdullah.snapgrab.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.abdullah.snapgrab.R
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * A folder the user picked for finished downloads, through the Storage Access Framework
 * (`ACTION_OPEN_DOCUMENT_TREE`). SAF needs no storage permission: the picker itself
 * grants access to that one folder, and [choose] makes the grant survive a restart.
 *
 * Only the *finished* file goes there. yt-dlp still downloads into app-private
 * `work/job_<id>/` (it can only write plain paths, and a folder on an SD card is not one),
 * so pause, resume and Retry are untouched by where the file ends up.
 *
 * The folder can stop working at any time — the SD card is taken out, the folder is
 * deleted, the grant is gone after a restore — so every save checks it first and falls
 * back to the default gallery folders ([SaveRouter]). A download is never lost to it.
 */
object SaveFolder {

    private const val TAG = "SaveFolder"

    /** The provider behind the phone's own storage and SD cards in the system picker. */
    internal const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    private const val FLAGS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /** The chosen folder (a tree uri), or null for the default folders. */
    fun current(context: Context): Uri? = DownloadPrefs.saveFolder(context)

    /**
     * Keeps [tree] as the save folder. False when Android would not let the grant be
     * kept, in which case nothing changes.
     */
    fun choose(context: Context, tree: Uri): Boolean {
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(tree, FLAGS)
        }.onFailure { Log.w(TAG, "could not keep access to the chosen folder", it) }.isSuccess
        if (granted) DownloadPrefs.setSaveFolder(context, tree)
        return granted
    }

    /**
     * What Settings shows: null for the default folders, otherwise the picked folder's
     * name and whether a save would go there right now. Asks the provider, so not on the
     * main thread.
     */
    fun status(context: Context): FolderStatus? {
        val tree = current(context) ?: return null
        return FolderStatus(label(context, tree), SaveRouter.usable(tree, DocumentFolderAccess(context)))
    }

    /** Back to the default folders. */
    fun reset(context: Context) = DownloadPrefs.setSaveFolder(context, null)

    /**
     * Trees a finished file is being copied into right now, with how many copies. A grant
     * is never given up under a running copy, even if the setting changed meanwhile.
     */
    private val writing = ConcurrentHashMap<Uri, Int>()

    /**
     * Gives up the grant on [tree], unless it is the current folder, a file is being
     * saved into it, or downloads saved there still need it: Open, Remove and the player
     * go through that same grant, and without it every file already in the folder would
     * become unreachable from the Downloads list.
     */
    fun releaseIfUnused(context: Context, tree: Uri, savedUris: Collection<String?>) {
        if (tree == current(context) || writing.containsKey(tree) || isUsedBy(tree, savedUris)) return
        runCatching { context.contentResolver.releasePersistableUriPermission(tree, FLAGS) }
            .onFailure { Log.w(TAG, "could not release an old folder", it) }
    }

    /**
     * [releaseIfUnused] for every folder the app still holds a grant to. Run after rows
     * are removed (Remove, Clear finished) and at startup, so an old folder's grant goes
     * once nothing in the list points into it any more.
     */
    fun releaseUnused(context: Context, savedUris: Collection<String?>) {
        grantedTrees(context).forEach { releaseIfUnused(context, it, savedUris) }
    }

    /** Folders (tree uris) the app holds a kept grant to. */
    private fun grantedTrees(context: Context): List<Uri> =
        context.contentResolver.persistedUriPermissions
            .map { it.uri }
            .filter { runCatching { DocumentsContract.isTreeUri(it) }.getOrDefault(false) }

    /**
     * Deletes what an interrupted save left behind: a copy is written under a hidden
     * temporary name ([FolderWriter.partName]) and renamed only once complete, so a
     * process killed mid-copy leaves `.Clip.mp4.snapgrab-part`, never a cut-off
     * `Clip.mp4`. Run at startup before any job may save. Only the phone's own storage and
     * SD cards are looked at; a cloud folder would make startup wait on the network.
     */
    fun sweepPartials(context: Context) {
        val store = ResolverDocumentStore(context)
        grantedTrees(context)
            .filter { it.authority == EXTERNAL_STORAGE_AUTHORITY }
            .forEach { tree ->
                runCatching {
                    children(context, tree)
                        .filter { (_, name) -> FolderWriter.isPart(name) }
                        .forEach { (document, _) -> FolderWriter.discard(store, document) }
                }.onFailure { Log.w(TAG, "could not look for leftovers in a folder", it) }
            }
    }

    private fun children(context: Context, tree: Uri): List<Pair<Uri, String>> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        return context.contentResolver.query(list, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    add(DocumentsContract.buildDocumentUriUsingTree(tree, id) to name)
                }
            }
        }.orEmpty()
    }

    /** Whether any of [savedUris] is a file inside [tree], as [writeInto] names them. */
    internal fun isUsedBy(tree: Uri, savedUris: Collection<String?>): Boolean {
        val prefix = "$tree/document/"
        return savedUris.any { it != null && it.startsWith(prefix) }
    }

    /** Whether the app still holds write access to [tree]. */
    internal fun hasPermission(context: Context, tree: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }

    /**
     * Whether [tree] is there right now as a folder. False when the SD card is out or the
     * folder was deleted: the provider then has no document for it.
     */
    internal fun isReachable(context: Context, tree: Uri): Boolean = runCatching {
        val folder = folderDocument(tree)
        context.contentResolver.query(
            folder, arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null,
        )?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR
        } ?: false
    }.getOrDefault(false)

    /**
     * Copies [source] into [tree] and says how it went ([FolderWriter.write]). The grant
     * on [tree] is held for the whole copy (see [releaseIfUnused]).
     */
    internal fun writeInto(context: Context, tree: Uri, source: File, mimeType: String): WriteResult =
        holding(tree) {
            FolderWriter.write(
                ResolverDocumentStore(context), folderDocument(tree), source, mimeType, isOnSdCard(tree),
            )
        }

    /** Runs [block] with [tree] marked as being written, so its grant is not released. */
    internal fun <T> holding(tree: Uri, block: () -> T): T {
        writing.merge(tree, 1, Int::plus)
        try {
            return block()
        } finally {
            writing.computeIfPresent(tree) { _, count -> (count - 1).takeIf { it > 0 } }
        }
    }

    /**
     * Whether [tree] is on removable storage the system picker calls an SD card or USB
     * drive: anything on the external-storage provider but the phone's own volume.
     */
    internal fun isOnSdCard(tree: Uri): Boolean {
        if (tree.authority != EXTERNAL_STORAGE_AUTHORITY) return false
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return false
        return id.substringBefore(':') != "primary"
    }

    /**
     * The picked folder a saved file's document uri lives in, or null when [document] is
     * not a file in a picked folder (a gallery entry, say).
     */
    fun treeOf(document: Uri): Uri? = runCatching {
        DocumentsContract.buildTreeDocumentUri(document.authority, DocumentsContract.getTreeDocumentId(document))
    }.getOrNull()

    /** What Settings and the saved message call [tree]. */
    fun label(context: Context, tree: Uri): String {
        val names = FolderNames(
            phone = context.getString(R.string.save_folder_phone),
            sdCard = context.getString(R.string.save_folder_sd_card),
        )
        return FolderLabel.forTree(tree, names) ?: displayName(context, tree) ?: tree.lastPathSegment.orEmpty()
    }

    private fun displayName(context: Context, tree: Uri): String? = runCatching {
        context.contentResolver.query(
            folderDocument(tree), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private fun folderDocument(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
}

/** A picked folder as Settings shows it. */
data class FolderStatus(val label: String, val usable: Boolean)

/** The words for the two kinds of storage the system picker offers. */
internal data class FolderNames(val phone: String, val sdCard: String)

/** Turns a picked folder into words a person recognises. Pure, so it is unit-tested. */
internal object FolderLabel {

    /**
     * "Phone storage › Download/Videos" or "SD card › Movies", read from the tree's
     * document id (`primary:Download/Videos`, `1A2B-3C4D:Movies`). Null for a folder from
     * another provider, whose ids mean nothing to a person; its display name is used then.
     */
    fun forTree(tree: Uri, names: FolderNames): String? {
        if (tree.authority != SaveFolder.EXTERNAL_STORAGE_AUTHORITY) return null
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        return forDocumentId(id, names)
    }

    fun forDocumentId(id: String, names: FolderNames): String? {
        val volume = id.substringBefore(':', missingDelimiterValue = "")
        if (volume.isEmpty()) return null
        val path = id.substringAfter(':').trim('/')
        val place = if (volume == "primary") names.phone else names.sdCard
        return if (path.isEmpty()) place else "$place › $path"
    }
}

/** Where a finished file was saved. */
internal sealed interface SavedIn {

    /** The gallery folders, Movies/AHGrab and Music/AHGrab, as always. */
    data object Default : SavedIn

    /** The folder the user picked, called [label]. */
    data class Chosen(val label: String) : SavedIn

    /** The default folders, because the picked one ([label]) could not be used. */
    data class DefaultInstead(val label: String, val problem: FolderProblem) : SavedIn
}

/** Why a picked folder was not used. Each one gets its own advice. */
internal enum class FolderProblem {
    /** The app no longer holds the grant: choosing the folder again fixes it. */
    PERMISSION_LOST,

    /** No such folder right now: the SD card is out, or the folder was deleted. */
    UNREACHABLE,

    /** The folder is there, but writing failed — most likely it is full. */
    WRITE_FAILED,

    /**
     * Over 4 GB on an SD card: cards formatted FAT32 cannot hold a file that big. The
     * format cannot be asked through SAF, so this is the likely reason, not a certain one.
     */
    TOO_LARGE,
}

/** How saving one finished file went. */
internal sealed interface SaveOutcome {

    /** Saved at [uri], in [savedIn]. */
    data class Saved(val uri: Uri, val savedIn: SavedIn) : SaveOutcome

    /**
     * Nothing was saved; the caller keeps the file for Retry. When the picked folder
     * failed first, [folderLabel] and [problem] say why; [needsStoragePermission] when the
     * default folders could not even be tried (Android 8–9 without storage access).
     */
    data class NotSaved(
        val folderLabel: String? = null,
        val problem: FolderProblem? = null,
        val needsStoragePermission: Boolean = false,
    ) : SaveOutcome
}

/** What writing into a picked folder came to. */
internal sealed interface WriteResult {
    data class Written(val uri: Uri) : WriteResult
    data class Failed(val problem: FolderProblem) : WriteResult
}

/**
 * What a picked folder looks like to [SaveRouter]. An interface so the decision can be
 * tested without a real DocumentsProvider.
 */
internal interface FolderAccess {
    fun hasPermission(tree: Uri): Boolean
    fun isReachable(tree: Uri): Boolean
    fun label(tree: Uri): String

    /** Copies the file in, saying how it went. */
    fun write(tree: Uri): WriteResult
}

/**
 * Decides where one finished file goes. The picked folder when it works; otherwise the
 * default folders, saying why, so the user is told and the download is kept. Null only
 * when the default folders failed too — the caller then keeps the file for Retry.
 */
internal object SaveRouter {

    /**
     * [defaultNeedsPermission]: the default folders cannot be written right now (Android
     * 8–9 without storage access), so a failed folder is not followed by a save that is
     * bound to fail as well, and the caller can say which of the two to fix.
     */
    fun publish(
        chosen: Uri?,
        folder: FolderAccess,
        defaultNeedsPermission: Boolean = false,
        toDefault: () -> Uri?,
    ): SaveOutcome {
        if (chosen == null) {
            if (defaultNeedsPermission) return SaveOutcome.NotSaved(needsStoragePermission = true)
            return toDefault()?.let { SaveOutcome.Saved(it, SavedIn.Default) } ?: SaveOutcome.NotSaved()
        }

        val problem = when {
            !folder.hasPermission(chosen) -> FolderProblem.PERMISSION_LOST
            !folder.isReachable(chosen) -> FolderProblem.UNREACHABLE
            else -> when (val written = folder.write(chosen)) {
                is WriteResult.Written -> return SaveOutcome.Saved(written.uri, SavedIn.Chosen(folder.label(chosen)))
                is WriteResult.Failed -> written.problem
            }
        }
        val label = folder.label(chosen)
        if (defaultNeedsPermission) return SaveOutcome.NotSaved(label, problem, needsStoragePermission = true)
        val fallback = toDefault() ?: return SaveOutcome.NotSaved(label, problem)
        return SaveOutcome.Saved(fallback, SavedIn.DefaultInstead(label, problem))
    }

    /** Whether a save would go to [chosen] if it ran now. What Settings shows. */
    fun usable(chosen: Uri?, folder: FolderAccess): Boolean =
        chosen != null && folder.hasPermission(chosen) && folder.isReachable(chosen)
}

/**
 * The few DocumentsProvider calls a copy into a picked folder makes. An interface so the
 * copy, and above all its cleanup when something fails halfway, can be tested.
 */
internal interface DocumentStore {
    /** The new document's uri, or null when the provider made none. */
    fun create(folder: Uri, mimeType: String, name: String): Uri?
    fun openForWrite(document: Uri): OutputStream?

    /** The document's uri after the rename (it may change), or null when not renamed. */
    fun rename(document: Uri, name: String): Uri?
    fun delete(document: Uri): Boolean
}

/** The real [DocumentStore]: [DocumentsContract] on the app's resolver. */
internal class ResolverDocumentStore(context: Context) : DocumentStore {
    private val resolver = context.contentResolver
    override fun create(folder: Uri, mimeType: String, name: String): Uri? =
        DocumentsContract.createDocument(resolver, folder, mimeType, name)
    override fun openForWrite(document: Uri): OutputStream? = resolver.openOutputStream(document, "w")
    override fun rename(document: Uri, name: String): Uri? = DocumentsContract.renameDocument(resolver, document, name)
    override fun delete(document: Uri): Boolean = DocumentsContract.deleteDocument(resolver, document)
}

/**
 * Copies one finished file into a picked folder without ever leaving a cut-off file
 * under the real name: the bytes go to a hidden `.Clip.mp4.snapgrab-part`, renamed to
 * `Clip.mp4` only when complete. Anything half-written is deleted again on failure, and
 * what a killed process leaves behind is swept at startup ([SaveFolder.sweepPartials]).
 */
internal object FolderWriter {

    private const val TAG = "FolderWriter"
    private const val PART_SUFFIX = ".snapgrab-part"

    /** So the provider keeps the name as given rather than adding an extension. */
    private const val PART_MIME = "application/octet-stream"

    /** The largest file FAT32, the usual SD card format, can hold. */
    const val FAT32_MAX_BYTES = 4L * 1024 * 1024 * 1024 - 1

    fun partName(name: String) = ".$name$PART_SUFFIX"

    /**
     * Whether [name] is one of our temporary copies. The provider may have made it unique
     * (`.Clip.mp4 (1).snapgrab-part`), so only the two ends are checked.
     */
    fun isPart(name: String) = name.startsWith(".") && name.endsWith(PART_SUFFIX)

    fun write(store: DocumentStore, folder: Uri, source: File, mimeType: String, onSdCard: Boolean): WriteResult {
        val part = try {
            store.create(folder, PART_MIME, partName(source.name))
        } catch (e: Exception) {
            Log.w(TAG, "could not create the file in the chosen folder", e)
            return WriteResult.Failed(problemFor(e, source.length(), onSdCard))
        } ?: return WriteResult.Failed(FolderProblem.WRITE_FAILED)

        copy(store, part, source)?.let { failure ->
            discard(store, part)
            return WriteResult.Failed(problemFor(failure, source.length(), onSdCard))
        }

        val renamed = try {
            store.rename(part, source.name)
        } catch (e: Exception) {
            Log.w(TAG, "could not rename the finished copy", e)
            null
        }
        if (renamed != null) return WriteResult.Written(renamed)

        // A provider that cannot rename (some cloud folders): write under the real name
        // directly, as a plain copy would. The temporary copy goes first.
        discard(store, part)
        val direct = try {
            store.create(folder, mimeType, source.name)
        } catch (e: Exception) {
            return WriteResult.Failed(problemFor(e, source.length(), onSdCard))
        } ?: return WriteResult.Failed(FolderProblem.WRITE_FAILED)
        copy(store, direct, source)?.let { failure ->
            discard(store, direct)
            return WriteResult.Failed(problemFor(failure, source.length(), onSdCard))
        }
        return WriteResult.Written(direct)
    }

    /** Null when [source] was copied into [document] in full; the failure otherwise. */
    private fun copy(store: DocumentStore, document: Uri, source: File): Exception? = try {
        val out = store.openForWrite(document) ?: throw FileNotFoundException("no output stream")
        out.use { stream -> source.inputStream().use { it.copyTo(stream) } }
        null
    } catch (e: Exception) {
        Log.w(TAG, "could not write into the chosen folder", e)
        e
    }

    /**
     * Deletes a half-written copy. With the SD card pulled out this fails too, and the
     * copy stays until the next startup's sweep; it is logged so that is not silent.
     */
    fun discard(store: DocumentStore, document: Uri) {
        val deleted = try {
            store.delete(document)
        } catch (e: Exception) {
            Log.w(TAG, "could not delete a half-written copy", e)
            return
        }
        if (!deleted) Log.w(TAG, "could not delete a half-written copy")
    }

    /** Why a write failed, as well as can be told from the outside. */
    fun problemFor(error: Throwable, size: Long, onSdCard: Boolean): FolderProblem = when {
        error is SecurityException -> FolderProblem.PERMISSION_LOST
        onSdCard && size > FAT32_MAX_BYTES -> FolderProblem.TOO_LARGE
        else -> FolderProblem.WRITE_FAILED
    }
}

/** The real [FolderAccess], for one [source] file. */
internal class DocumentFolderAccess(
    private val context: Context,
    private val source: File? = null,
    private val mimeType: String = "",
) : FolderAccess {
    override fun hasPermission(tree: Uri) = SaveFolder.hasPermission(context, tree)
    override fun isReachable(tree: Uri) = SaveFolder.isReachable(context, tree)
    override fun label(tree: Uri) = SaveFolder.label(context, tree)
    override fun write(tree: Uri): WriteResult =
        source?.let { SaveFolder.writeInto(context, tree, it, mimeType) }
            ?: WriteResult.Failed(FolderProblem.WRITE_FAILED)
}
