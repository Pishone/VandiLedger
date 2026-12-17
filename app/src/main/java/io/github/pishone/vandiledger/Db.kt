package io.github.pishone.vandiledger

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

class Db private constructor(context: Context) : SQLiteOpenHelper(context, "vandiledger.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE vehicle(id INTEGER PRIMARY KEY, type TEXT NOT NULL, name TEXT NOT NULL,
               reg_no TEXT NOT NULL, reg_date TEXT, start_odo INTEGER NOT NULL, odo INTEGER NOT NULL,
               odo_date TEXT NOT NULL)"""
        )
        db.execSQL(
            """CREATE TABLE entry(id INTEGER PRIMARY KEY,
               vehicle_id INTEGER NOT NULL REFERENCES vehicle(id) ON DELETE CASCADE,
               date TEXT NOT NULL, category TEXT NOT NULL, paise INTEGER NOT NULL, odo INTEGER, ml INTEGER,
               full_tank INTEGER NOT NULL, missed_fill INTEGER NOT NULL, note TEXT NOT NULL)"""
        )
        db.execSQL("CREATE INDEX entry_vehicle ON entry(vehicle_id, date)")
        db.execSQL(
            """CREATE TABLE reminder(id INTEGER PRIMARY KEY,
               vehicle_id INTEGER NOT NULL REFERENCES vehicle(id) ON DELETE CASCADE,
               title TEXT NOT NULL, category TEXT NOT NULL, every_months INTEGER, every_km INTEGER,
               last_date TEXT NOT NULL, last_odo INTEGER NOT NULL,
               notified_stage TEXT NOT NULL, notified_on TEXT)"""
        )
        db.execSQL("CREATE INDEX reminder_vehicle ON reminder(vehicle_id)")
    }

    /** Add a step here (and raise the version above) whenever a table changes, so existing data is kept. */
    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit

    fun vehicles(): List<Vehicle> = rows("SELECT * FROM vehicle ORDER BY id") { c ->
        Vehicle(
            c.long("id"), VehicleType.valueOf(c.text("type")), c.text("name"), c.text("reg_no"),
            c.textOrNull("reg_date")?.let(LocalDate::parse), c.long("start_odo").toInt(),
            c.long("odo").toInt(), LocalDate.parse(c.text("odo_date"))
        )
    }

    /** Newest first. */
    fun entries(): List<Entry> = rows("SELECT * FROM entry ORDER BY date DESC, id DESC") { c ->
        Entry(
            c.long("id"), c.long("vehicle_id"), LocalDate.parse(c.text("date")),
            Category.valueOf(c.text("category")), c.long("paise"), c.longOrNull("odo")?.toInt(),
            c.longOrNull("ml"), c.long("full_tank") == 1L, c.long("missed_fill") == 1L, c.text("note")
        )
    }

    fun reminders(): List<Reminder> = rows("SELECT * FROM reminder ORDER BY id") { c ->
        Reminder(
            c.long("id"), c.long("vehicle_id"), c.text("title"), Category.valueOf(c.text("category")),
            c.longOrNull("every_months")?.toInt(), c.longOrNull("every_km")?.toInt(),
            LocalDate.parse(c.text("last_date")), c.long("last_odo").toInt(),
            Stage.valueOf(c.text("notified_stage")), c.textOrNull("notified_on")?.let(LocalDate::parse)
        )
    }

    fun snapshot(): Snapshot = transaction { Snapshot(vehicles(), entries(), reminders()) }

    // An id of 0 means "new"; anything else replaces that row.
    fun save(v: Vehicle) = write("vehicle", v.id, ContentValues().apply {
        put("type", v.type.name); put("name", v.name); put("reg_no", v.regNo)
        put("reg_date", v.regDate?.toString()); put("start_odo", v.startOdo)
        put("odo", v.odo); put("odo_date", v.odoDate.toString())
    })

    fun save(e: Entry) = write("entry", e.id, ContentValues().apply {
        put("vehicle_id", e.vehicleId); put("date", e.date.toString()); put("category", e.category.name)
        put("paise", e.paise); put("odo", e.odo); put("ml", e.ml)
        put("full_tank", if (e.fullTank) 1 else 0); put("missed_fill", if (e.missedFill) 1 else 0)
        put("note", e.note)
    })

    fun save(r: Reminder) = write("reminder", r.id, ContentValues().apply {
        put("vehicle_id", r.vehicleId); put("title", r.title); put("category", r.category.name)
        put("every_months", r.everyMonths); put("every_km", r.everyKm)
        put("last_date", r.lastDate.toString()); put("last_odo", r.lastOdo)
        put("notified_stage", r.notifiedStage.name); put("notified_on", r.notifiedOn?.toString())
    })

    /** Touches only the notification columns, so the background job cannot undo an edit made meanwhile. */
    fun markNotified(id: Long, stage: Stage, on: LocalDate) {
        writableDatabase.update("reminder", ContentValues().apply {
            put("notified_stage", stage.name); put("notified_on", on.toString())
        }, "id=?", arrayOf(id.toString()))
    }

    fun deleteVehicle(id: Long) = delete("vehicle", id)
    fun deleteEntry(id: Long) = delete("entry", id)
    fun deleteReminder(id: Long) = delete("reminder", id)

    /** Replaces everything, or nothing if any row fails. */
    fun restore(s: Snapshot) = transaction {
        writableDatabase.delete("vehicle", null, null)
        s.vehicles.forEach { save(it) }
        s.entries.forEach { save(it) }
        s.reminders.forEach { save(it) }
    }

    fun <T> transaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    private fun delete(table: String, id: Long) {
        writableDatabase.delete(table, "id=?", arrayOf(id.toString()))
    }

    private fun write(table: String, id: Long, values: ContentValues) {
        if (id != 0L) values.put("id", id)
        val exists = id != 0L && writableDatabase.update(table, values, "id=?", arrayOf(id.toString())) > 0
        if (!exists) writableDatabase.insertOrThrow(table, null, values)
    }

    private fun <T> rows(sql: String, f: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(f(c)) } }

    private fun Cursor.long(n: String) = getLong(getColumnIndexOrThrow(n))
    private fun Cursor.text(n: String) = getString(getColumnIndexOrThrow(n))
    private fun Cursor.longOrNull(n: String) = getColumnIndexOrThrow(n).let { if (isNull(it)) null else getLong(it) }
    private fun Cursor.textOrNull(n: String) = getColumnIndexOrThrow(n).let { if (isNull(it)) null else getString(it) }

    companion object {
        @Volatile private var instance: Db? = null
        fun get(context: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(context.applicationContext).also { instance = it }
        }
    }
}
