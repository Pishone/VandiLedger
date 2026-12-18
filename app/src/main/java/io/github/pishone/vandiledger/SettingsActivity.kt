package io.github.pishone.vandiledger

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** Backup, restore, automatic backup and CSV export. All files go where the user picks, nothing is uploaded. */
class SettingsActivity : BaseActivity() {
    private lateinit var status: TextView
    private lateinit var folderButton: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val f = column()
        f.addView(label("Save a file with all vehicles, entries and reminders. Keep a copy off this phone."))
        f.addView(button("Back up now", primary = true) { create("application/json", "vandiledger-${LocalDate.now()}.json", BACKUP) }.margins(top = 8))
        f.addView(button("Restore from a backup") {
            // Phones label .json files differently, so show everything and check the content instead.
            pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RESTORE)
        }.margins(top = 8))

        f.addView(text("Automatic backup", 17f, bold = true).margins(top = 32))
        f.addView(label("Saves to a folder on this phone and keeps the newest 5 files. Android does not allow the Download folder itself, so pick or create another one, such as a new folder inside Documents."))
        folderButton = button("") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER) }.margins(top = 8)
        f.addView(folderButton)
        val choices = AutoBackup.choices
        f.addView(spinner(choices.map { it.second }, choices.indexOfFirst { it.first == AutoBackup.everyDays(this) }.coerceAtLeast(0)) {
            if (choices[it].first != AutoBackup.everyDays(this)) {
                AutoBackup.configure(this, AutoBackup.folder(this), choices[it].first)
                if (choices[it].first != 0 && AutoBackup.folder(this) == null) pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER)
                else runAuto()
            }
        }.margins(top = 8, bottom = 6))
        status = text("", 14f, R.color.muted)
        f.addView(status)

        f.addView(text("Spreadsheet", 17f, bold = true).margins(top = 32))
        f.addView(label("A CSV file opens in Excel or Google Sheets. It cannot be restored."))
        f.addView(button("Export entries to CSV") { create("text/csv", "vandiledger-${LocalDate.now()}.csv", CSV) }.margins(top = 8))

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        f.addView(text("VandiLedger $version", 13f, R.color.muted).margins(top = 32))
        form("Backup", f, null)
        showStatus()
    }

    private fun showStatus() {
        val folder = AutoBackup.folder(this)
        val last = AutoBackup.lastDate(this)
        folderButton.text = folder?.let { "Folder: " + (it.lastPathSegment?.substringAfter(':')?.ifEmpty { null } ?: "chosen") } ?: "Choose a folder"
        status.setTextColor(getColor(if (AutoBackup.failed(this)) R.color.due else R.color.muted))
        status.text = when {
            AutoBackup.everyDays(this) == 0 -> "Automatic backup is off."
            folder == null -> "Choose a folder to start."
            AutoBackup.failed(this) -> "The last backup failed. Choose the folder again."
            last == null -> "The first backup is made once you have added a vehicle."
            else -> "Last backup: ${formatDate(last)}. Skipped while nothing changes."
        }
    }

    private fun runAuto() {
        showStatus()
        thread {
            AutoBackup.runIfDue(applicationContext)
            runOnUiThread { if (!isDestroyed) showStatus() }
        }
    }

    private fun create(type: String, name: String, code: Int) =
        pick(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name), code)

    @Suppress("DEPRECATION") // The replacement needs AndroidX, which would multiply the app's size.
    private fun pick(intent: Intent, code: Int) = try {
        startActivityForResult(intent, code)
    } catch (_: ActivityNotFoundException) {
        toast("This phone has no file picker. Turn on the Files app and try again.")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, intent: Intent?) {
        val uri = intent?.data
        if (result != Activity.RESULT_OK || uri == null) return showStatus()
        when (code) {
            BACKUP -> write(uri, "Backup saved") { Backup.encode(db.snapshot(), LocalDateTime.now().withNano(0).toString()) }
            CSV -> write(uri, "CSV saved") { Backup.csv(db.snapshot()) }
            RESTORE -> read(uri)
            FOLDER -> {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                AutoBackup.configure(this, uri, AutoBackup.everyDays(this))
                runAuto()
            }
        }
    }

    private fun write(uri: Uri, done: String, content: () -> String) = thread {
        val message = try {
            (contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { it.write(content().toByteArray()) }
            done
        } catch (_: IOException) {
            "Could not write the file. Try another folder."
        } catch (_: SecurityException) {
            "Could not write the file. Try another folder."
        }
        runOnUiThread { toast(message) }
    }

    private fun read(uri: Uri) = thread {
        try {
            val text = (contentResolver.openInputStream(uri) ?: throw IOException()).use { String(it.readBytes()) }
            val found = Backup.decode(text)
            runOnUiThread { if (!isFinishing) confirmRestore(found) }
        } catch (e: BadBackup) {
            runOnUiThread { toast(e.message.orEmpty()) }
        } catch (_: IOException) {
            runOnUiThread { toast("Could not read the file.") }
        } catch (_: SecurityException) {
            runOnUiThread { toast("Could not read the file.") }
        }
    }

    private fun confirmRestore(s: Snapshot) {
        val now = db.snapshot()
        fun count(x: Snapshot) = "${x.vehicles.size} vehicles, ${x.entries.size} entries and ${x.reminders.size} reminders"
        confirm(
            "Replace everything?",
            "The backup has ${count(s)}.\n\nThey will replace what is in the app now: ${count(now)}.", "Replace"
        ) {
            now.reminders.forEach { Notifier.cancel(this, it.id) }
            db.restore(s)
            toast("Backup restored")
            finish()
        }
    }

    private companion object {
        const val BACKUP = 1
        const val CSV = 2
        const val RESTORE = 3
        const val FOLDER = 4
    }
}
