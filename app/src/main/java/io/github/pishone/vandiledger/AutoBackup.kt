package io.github.pishone.vandiledger

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Writes backups into the folder the user picked, keeping the newest few. */
object AutoBackup {
    private const val PREFIX = "vandiledger-auto-"
    private const val KEEP = 5

    /** Days between backups, with labels. 0 turns it off. */
    val choices = listOf(0 to "Off", 1 to "Every day", 7 to "Every week", 30 to "Every month")

    private fun prefs(c: Context) = c.getSharedPreferences("backup", Context.MODE_PRIVATE)

    fun folder(c: Context): Uri? = prefs(c).getString("folder", null)?.let(Uri::parse)
    fun everyDays(c: Context): Int = prefs(c).getInt("days", 0)
    fun lastDate(c: Context): LocalDate? = prefs(c).getString("last", null)?.let(LocalDate::parse)
    fun failed(c: Context): Boolean = prefs(c).getBoolean("failed", false)

    fun configure(c: Context, folder: Uri?, days: Int) {
        prefs(c).edit().putString("folder", folder?.toString()).putInt("days", days).putBoolean("failed", false)
            .remove("last").remove("content").apply()
    }

    /** Safe to call often: does nothing unless a backup is due and something changed. Not for the main thread. */
    @Synchronized
    fun runIfDue(c: Context) {
        val folder = folder(c) ?: return
        val days = everyDays(c)
        val last = lastDate(c)
        val today = LocalDate.now()
        if (days == 0 || (last != null && last.plusDays(days.toLong()) > today && !failed(c))) return
        val data = Db.get(c).snapshot()
        if (data.vehicles.isEmpty()) return
        val content = Backup.encode(data, "").hashCode()
        val p = prefs(c)
        if (!failed(c) && last != null && p.getInt("content", 0) == content) return
        val ok = try {
            write(c, folder, Backup.encode(data, LocalDateTime.now().withNano(0).toString()))
            true
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            // Storage providers report a deleted folder or lost access with assorted runtime exceptions.
            false
        }
        val edit = p.edit().putBoolean("failed", !ok)
        if (ok) edit.putString("last", today.toString()).putInt("content", content)
        edit.apply()
    }

    private fun write(c: Context, tree: Uri, text: String) {
        val resolver = c.contentResolver
        val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val name = PREFIX + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json"
        val file = DocumentsContract.createDocument(resolver, dir, "application/json", name)
            ?: throw IOException("Could not create the backup file")
        try {
            (resolver.openOutputStream(file) ?: throw IOException("Could not open the backup file"))
                .use { it.write(text.toByteArray()) }
        } catch (e: IOException) {
            DocumentsContract.deleteDocument(resolver, file)
            throw e
        }
        prune(c, tree)
    }

    /** Deletes only files carrying this app's own automatic-backup name. */
    private fun prune(c: Context, tree: Uri) {
        val resolver = c.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>()
        resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { while (it.moveToNext()) found += it.getString(0) to it.getString(1) }
        found.filter { it.first.matches(Regex(Regex.escape(PREFIX) + "\\d{8}-\\d{6}\\.json")) }
            .sortedByDescending { it.first }.drop(KEEP)
            .forEach { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.second)) }
    }
}
