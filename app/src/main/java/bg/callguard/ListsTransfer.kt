package bg.callguard

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.view.View
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/**
 * "Export lists" and "Import lists" below the lists in "Home". The file is picked in the system
 * dialog (Storage Access Framework): no permissions are needed, and the user decides where it goes
 * (Downloads, Google Drive, USB). The format is in [ListsFile].
 */
class ListsTransfer(private val a: MainActivity) {

    private val store = a.store

    init {
        a.findViewById<View>(R.id.exportLists).setOnClickListener { exportLists() }
        a.findViewById<View>(R.id.importLists).setOnClickListener { importLists() }
    }

    /** The result from the system dialog; false if [requestCode] is not from here. */
    fun onActivityResult(requestCode: Int, uri: Uri?): Boolean {
        when (requestCode) {
            REQ_EXPORT -> uri?.let { writeLists(it) }
            REQ_IMPORT -> uri?.let { readLists(it) }
            else -> return false
        }
        return true
    }

    private fun exportLists() {
        val lists = store.lists()
        if (lists.white.isEmpty() && lists.black.isEmpty()) {
            a.toast(a.getString(R.string.lists_export_empty))
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "callguard-lists-${LocalDate.now()}.txt")
        startForResult(intent, REQ_EXPORT, R.string.lists_export_failed)
    }

    private fun importLists() {
        // Not just text/plain: Drive and some file managers give a .txt file a different type.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
        startForResult(intent, REQ_IMPORT, R.string.lists_import_failed)
    }

    private fun startForResult(intent: Intent, requestCode: Int, failed: Int) {
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(intent, requestCode)
        } catch (e: ActivityNotFoundException) {
            a.toast(a.getString(failed))
        }
    }

    private fun writeLists(uri: Uri) {
        val resolver = a.contentResolver
        a.load({
            val lists = store.lists()
            // ACTION_CREATE_DOCUMENT has just created a new empty file, so "w" is enough: "wt" is not
            // supported by every provider (some cloud providers and file managers).
            val ok = try {
                resolver.openOutputStream(uri, "w")?.use { it.write(ListsFile.serialize(lists).toByteArray()) } != null
            } catch (e: Exception) {
                false
            }
            // So no empty file is left behind that looks like exported lists.
            if (!ok) {
                try {
                    DocumentsContract.deleteDocument(resolver, uri)
                } catch (e: Exception) {
                    // The provider does not allow deleting: the file stays, but the message says it was not saved.
                }
            }
            if (ok) lists.white.size + lists.black.size else null
        }) { n ->
            a.toast(if (n != null) a.resources.getQuantityString(R.plurals.lists_exported, n, n) else a.getString(R.string.lists_export_failed))
        }
    }

    private fun readLists(uri: Uri) {
        val home = a.home()
        // What was read, or the error text.
        a.load({
            try {
                readText(uri)?.let { ListsFile.parse(it, home, System.currentTimeMillis()) to 0 }
                    ?: (null to R.string.lists_import_failed)
            } catch (e: FileTooBig) {
                null to R.string.lists_import_too_big
            } catch (e: Exception) {
                null to R.string.lists_import_failed
            }
        }) { (parsed, error) ->
            when {
                parsed == null -> a.toast(a.getString(error))
                parsed.size == 0 -> a.toast(a.getString(R.string.lists_import_empty))
                parsed.size > ListsFile.MAX_ENTRIES -> toastTooMany()
                else -> confirmImport(parsed)
            }
        }
    }

    private class FileTooBig : Exception()

    /** The file's text; [FileTooBig] above [MAX_IMPORT_BYTES], so an unrelated file is not read into memory whole. */
    private fun readText(uri: Uri): String? = a.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_IMPORT_BYTES) throw FileTooBig()
        }
        out.toString(Charsets.UTF_8.name())
    }

    /** Add to the current ones or replace: replacing removes the entries that are not in the file. */
    private fun confirmImport(parsed: ListsFile.Parsed) {
        val message = buildString {
            append(a.resources.getQuantityString(R.plurals.lists_import_found, parsed.size, parsed.size))
            if (parsed.skipped > 0) {
                append(' ').append(a.resources.getQuantityString(R.plurals.lists_import_skipped, parsed.skipped, parsed.skipped))
            }
            append("\n\n").append(a.getString(R.string.lists_import_question))
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.lists_import_title)
            .setMessage(message)
            .setPositiveButton(R.string.lists_import_merge) { _, _ -> applyImport(parsed, replace = false) }
            .setNeutralButton(R.string.lists_import_replace) { _, _ -> confirmReplace(parsed) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Replacing deletes everything not in the file, with no undo: we ask a second time if anything will be deleted. */
    private fun confirmReplace(parsed: ListsFile.Parsed) {
        val removed = ListsFile.removed(store.lists(), parsed.lists)
        if (removed == 0) {
            applyImport(parsed, replace = true)
            return
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.lists_replace_title)
            .setMessage(a.resources.getQuantityString(R.plurals.lists_replace_text, removed, removed))
            .setPositiveButton(R.string.lists_import_replace) { _, _ -> applyImport(parsed, replace = true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The screen is refreshed by the lists listener, as when adding by hand. */
    private fun applyImport(parsed: ListsFile.Parsed, replace: Boolean) {
        val result = store.importLists(parsed.lists, replace)
        if (result == null) {
            toastTooMany()
            return
        }
        // Otherwise the list search could hide the imported entries.
        a.clearListSearch()
        a.toast(
            if (replace) a.resources.getQuantityString(R.plurals.lists_replaced, result.total, result.total, result.removed)
            else a.getString(R.string.lists_imported, result.added, parsed.skipped),
        )
    }

    private fun toastTooMany() = a.toast(a.getString(R.string.lists_import_too_many, ListsFile.MAX_ENTRIES))

    companion object {
        /** The request codes in MainActivity: 1 is for the role. */
        private const val REQ_EXPORT = 5
        private const val REQ_IMPORT = 6
        /** [ListsFile.MAX_ENTRIES] entries with notes are under 100 KB; that leaves room for comments. */
        private const val MAX_IMPORT_BYTES = 256 * 1024
    }
}
