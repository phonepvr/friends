package com.phonepvr.friends.data.interactions

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.phonepvr.friends.data.settings.SettingsRepository
import com.phonepvr.friends.domain.interactions.InteractionImportSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Naming rules for the interactions folder. Pure logic, tested on the JVM.
 *
 * Any `*.json` file in the folder is imported. Once a file has been read, it is
 * renamed to `<name>.imported` so it is not read again; the import itself is
 * idempotent anyway (dedup on each entry's id), so a folder whose provider
 * can't rename files is merely re-read, never double-counted.
 */
object InteractionDropFiles {
    const val DONE_SUFFIX = ".imported"

    fun isPending(name: String): Boolean = name.endsWith(".json", ignoreCase = true)

    fun doneName(name: String): String = name + DONE_SUFFIX

    /** The one line the Backup screen shows about the last folder import. */
    fun describe(files: Int, failed: Int, summary: InteractionImportSummary): String = buildString {
        if (files == 0 && failed == 0) {
            append("No new files")
            return@buildString
        }
        append("${summary.added} added")
        if (summary.duplicates > 0) append(", ${summary.duplicates} already there")
        if (summary.unmatched > 0) append(", ${summary.unmatched} with no matching bond")
        if (summary.invalid > 0) append(", ${summary.invalid} invalid")
        append(" from ${plural(files, "file")}")
        if (failed > 0) append("; ${plural(failed, "file")} could not be read")
    }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
}

/**
 * Imports interaction files the user (or their own tooling, e.g. a sync app)
 * drops into a folder picked with the system folder picker. Bondwidth gets
 * access to that one folder only, reads it locally, and only ever adds timeline
 * entries — see [InteractionImporter]. Runs when the app comes to the
 * foreground and on "Import now".
 */
@Singleton
class InteractionDropFolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val importer: InteractionImporter,
) {
    sealed interface Outcome {
        data object NoFolder : Outcome
        data class Done(val files: Int, val failed: Int, val summary: InteractionImportSummary) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    /** Foreground start and "Import now" can overlap; one pass at a time. */
    private val running = Mutex()

    /**
     * Imports every pending file in the folder. [reportNothingNew] is for "Import
     * now": the user asked, so "No new files" is worth showing.
     */
    suspend fun importPending(reportNothingNew: Boolean = false): Outcome = running.withLock {
        withContext(Dispatchers.IO) {
            val folder = settingsRepository.settings.first().interactionImportFolderUri
                ?: return@withContext Outcome.NoFolder
            val outcome = try {
                scan(Uri.parse(folder))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Outcome.Failed("The folder could not be read.")
            }
            val line = when (outcome) {
                is Outcome.Done -> InteractionDropFiles.describe(outcome.files, outcome.failed, outcome.summary)
                is Outcome.Failed -> outcome.reason
                Outcome.NoFolder -> null
            }
            // Don't rewrite settings (and wake every settings observer) on each
            // foreground when the folder simply had nothing new.
            val nothingNew = outcome is Outcome.Done && outcome.files == 0 && outcome.failed == 0
            if (line != null && (!nothingNew || reportNothingNew)) {
                settingsRepository.recordInteractionImport(System.currentTimeMillis(), line)
            }
            outcome
        }
    }

    private suspend fun scan(tree: Uri): Outcome {
        val resolver = context.contentResolver
        val readable = resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
        if (!readable) {
            return Outcome.Failed("Bondwidth no longer has access to the interactions folder. Choose it again.")
        }
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val pending = mutableListOf<Pair<String, String>>() // document id to name
        resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId),
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1).orEmpty()
                val isDirectory = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                if (!isDirectory && InteractionDropFiles.isPending(name)) pending += id to name
            }
        }
        var files = 0
        var failed = 0
        var total = InteractionImportSummary.EMPTY
        // Oldest name first, so files a script numbers or timestamps go in order.
        for ((id, name) in pending.sortedBy { it.second }) {
            val document = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            val summary = try {
                importer.import(importer.read(document))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A bad file stays where it is, unrenamed, so the user can fix it.
                failed++
                continue
            }
            files++
            total += summary
            runCatching { DocumentsContract.renameDocument(resolver, document, InteractionDropFiles.doneName(name)) }
        }
        return Outcome.Done(files = files, failed = failed, summary = total)
    }
}
