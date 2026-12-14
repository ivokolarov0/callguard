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
 * "Изнеси списъците" и "Внеси списъци" под списъците в "Настройки". Файлът се избира от системния
 * диалог (Storage Access Framework): не трябват разрешения, а потребителят решава къде да е
 * (Изтегляния, Google Drive, USB). Форматът е в [ListsFile].
 */
class ListsTransfer(private val a: MainActivity) {

    private val store = a.store

    init {
        a.findViewById<View>(R.id.exportLists).setOnClickListener { exportLists() }
        a.findViewById<View>(R.id.importLists).setOnClickListener { importLists() }
    }

    /** Резултатът от системния диалог; false, ако [requestCode] не е от тук. */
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
        // Не само text/plain: Drive и някои файлови мениджъри дават на .txt файла друг тип.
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
            // ACTION_CREATE_DOCUMENT току-що е създал нов празен файл, затова стига "w": "wt" не се
            // поддържа от всеки доставчик (някои облачни и файлови мениджъри).
            val ok = try {
                resolver.openOutputStream(uri, "w")?.use { it.write(ListsFile.serialize(lists).toByteArray()) } != null
            } catch (e: Exception) {
                false
            }
            // Да не остане празен файл, който изглежда като изнесени списъци.
            if (!ok) {
                try {
                    DocumentsContract.deleteDocument(resolver, uri)
                } catch (e: Exception) {
                    // Доставчикът не позволява триене: файлът остава, но съобщението казва, че не е запазен.
                }
            }
            if (ok) lists.white.size + lists.black.size else null
        }) { n ->
            a.toast(if (n != null) a.resources.getQuantityString(R.plurals.lists_exported, n, n) else a.getString(R.string.lists_export_failed))
        }
    }

    private fun readLists(uri: Uri) {
        val home = a.home()
        // Прочетеното или текстът на грешката.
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

    /** Текстът на файла; [FileTooBig] над [MAX_IMPORT_BYTES], за да не се чете цял чужд файл в паметта. */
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

    /** Добави към сегашните или замени: при замяна записите, които ги няма във файла, се махат. */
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

    /** Замяната трие всичко, което го няма във файла, без връщане назад: питаме втори път, ако ще се трие нещо. */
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

    /** Екранът се опреснява от слушателя на списъците, както при добавяне на ръка. */
    private fun applyImport(parsed: ListsFile.Parsed, replace: Boolean) {
        val result = store.importLists(parsed.lists, replace)
        if (result == null) {
            toastTooMany()
            return
        }
        // Иначе търсенето в списъците може да скрие внесените записи.
        a.clearListSearch()
        a.toast(
            if (replace) a.resources.getQuantityString(R.plurals.lists_replaced, result.total, result.total, result.removed)
            else a.getString(R.string.lists_imported, result.added, parsed.skipped),
        )
    }

    private fun toastTooMany() = a.toast(a.getString(R.string.lists_import_too_many, ListsFile.MAX_ENTRIES))

    companion object {
        /** Кодовете на заявките в MainActivity: 1 е за ролята. */
        private const val REQ_EXPORT = 5
        private const val REQ_IMPORT = 6
        /** [ListsFile.MAX_ENTRIES] записа с бележки са под 100 KB; остава място за коментари. */
        private const val MAX_IMPORT_BYTES = 256 * 1024
    }
}
