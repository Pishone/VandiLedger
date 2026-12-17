package io.github.pishone.vandiledger

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDate

class BadBackup(message: String) : Exception(message)

/** Turns all data into one readable JSON file and back. */
object Backup {
    private const val APP = "VandiLedger"
    private const val FORMAT = 1

    fun encode(s: Snapshot, createdAt: String): String = JSONObject()
        .put("app", APP)
        .put("format", FORMAT)
        .put("createdAt", createdAt)
        .put("vehicles", array(s.vehicles) { v ->
            JSONObject().put("id", v.id).put("type", v.type.name).put("name", v.name)
                .put("regNo", v.regNo).putOpt("regDate", v.regDate?.toString())
                .put("startOdo", v.startOdo).put("odo", v.odo).put("odoDate", v.odoDate.toString())
        })
        .put("entries", array(s.entries) { e ->
            JSONObject().put("id", e.id).put("vehicleId", e.vehicleId).put("date", e.date.toString())
                .put("category", e.category.name).put("paise", e.paise)
                .putOpt("odo", e.odo).putOpt("ml", e.ml)
                .put("fullTank", e.fullTank).put("missedFill", e.missedFill).put("note", e.note)
        })
        .put("reminders", array(s.reminders) { r ->
            JSONObject().put("id", r.id).put("vehicleId", r.vehicleId).put("title", r.title)
                .put("category", r.category.name)
                .putOpt("everyMonths", r.everyMonths).putOpt("everyKm", r.everyKm)
                .put("lastDate", r.lastDate.toString()).put("lastOdo", r.lastOdo)
        })
        .toString(1)

    /** Reads and fully checks a backup, so a damaged file is refused before any data is replaced. */
    fun decode(text: String): Snapshot {
        try {
            val root = JSONObject(text)
            if (root.optString("app") != APP) throw BadBackup("This is not a VandiLedger backup.")
            if (root.getInt("format") > FORMAT) throw BadBackup("This backup was made by a newer version of the app.")
            val vehicles = list(root.getJSONArray("vehicles")) { o ->
                Vehicle(
                    o.getLong("id"), VehicleType.valueOf(o.getString("type")), o.getString("name"),
                    o.getString("regNo"), o.text("regDate")?.let(LocalDate::parse),
                    o.getInt("startOdo"), o.getInt("odo"), LocalDate.parse(o.getString("odoDate"))
                )
            }
            val entries = list(root.getJSONArray("entries")) { o ->
                Entry(
                    o.getLong("id"), o.getLong("vehicleId"), LocalDate.parse(o.getString("date")),
                    Category.valueOf(o.getString("category")), o.getLong("paise"),
                    if (o.has("odo")) o.getInt("odo") else null,
                    if (o.has("ml")) o.getLong("ml") else null,
                    o.getBoolean("fullTank"), o.getBoolean("missedFill"), o.getString("note")
                )
            }
            val reminders = list(root.getJSONArray("reminders")) { o ->
                Reminder(
                    o.getLong("id"), o.getLong("vehicleId"), o.getString("title"),
                    Category.valueOf(o.getString("category")),
                    if (o.has("everyMonths")) o.getInt("everyMonths") else null,
                    if (o.has("everyKm")) o.getInt("everyKm") else null,
                    LocalDate.parse(o.getString("lastDate")), o.getInt("lastOdo")
                )
            }
            val ids = vehicles.map { it.id }.toSet()
            if (ids.size != vehicles.size ||
                entries.map { it.id }.toSet().size != entries.size ||
                reminders.map { it.id }.toSet().size != reminders.size ||
                entries.any { it.vehicleId !in ids } || reminders.any { it.vehicleId !in ids }
            ) throw BadBackup("This backup is damaged: its records do not match up.")
            return Snapshot(vehicles, entries, reminders)
        } catch (e: JSONException) {
            throw BadBackup("This file is damaged or is not a VandiLedger backup.")
        } catch (e: DateTimeException) {
            throw BadBackup("This backup is damaged: it has an invalid date.")
        } catch (e: IllegalArgumentException) {
            throw BadBackup("This backup is damaged: it has an unknown value.")
        }
    }

    fun csv(s: Snapshot): String {
        val names = s.vehicles.associateBy { it.id }
        val rows = s.entries.sortedWith(compareBy({ it.date }, { it.id })).map { e ->
            val v = names.getValue(e.vehicleId)
            listOf(
                e.date.toString(), v.name, v.type.label, e.category.label, plain(e.paise, 2),
                e.odo?.toString().orEmpty(), e.ml?.let { plain(it, 3) }.orEmpty(),
                if (e.category == Category.FUEL) (if (e.fullTank) "Yes" else "No") else "", e.note
            )
        }
        val header = listOf("Date", "Vehicle", "Type", "Category", "Amount (INR)", "Odometer (km)", "Litres", "Full tank", "Note")
        // The leading BOM makes Excel read the file as UTF-8.
        return "\uFEFF" + (listOf(header) + rows).joinToString("") { r -> r.joinToString(",", postfix = "\r\n", transform = ::cell) }
    }

    private fun cell(s: String): String {
        // A leading =, +, - or @ would be run as a formula by spreadsheet apps.
        val safe = if (s.isNotEmpty() && s[0] in "=+-@") "'$s" else s
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    private fun JSONObject.text(key: String): String? = if (has(key)) getString(key) else null

    private fun <T> array(items: List<T>, f: (T) -> JSONObject) = JSONArray().apply { items.forEach { put(f(it)) } }

    private fun <T> list(a: JSONArray, f: (JSONObject) -> T) = (0 until a.length()).map { f(a.getJSONObject(it)) }
}
