package io.github.pishone.vandiledger

import android.os.Bundle
import android.text.InputType
import java.time.LocalDate

class VehicleActivity : BaseActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getLongExtra(ID, 0)
        val old = db.vehicles().find { it.id == id }
        if (id != 0L && old == null) return finish()
        var type = old?.type ?: VehicleType.valueOf(intent.getStringExtra(TYPE) ?: VehicleType.BIKE.name)
        var regDate = old?.regDate

        val name = words("Pulsar, Swift, Dad's car…", InputType.TYPE_TEXT_FLAG_CAP_WORDS).apply { setText(old?.name.orEmpty()) }
        val regNo = words("TN 01 AB 1234", InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply { setText(old?.regNo.orEmpty()) }
        val odo = number(false, "Reading on the dashboard now").apply { old?.let { setText(it.odo.toString()) } }
        val start = number(false).apply { old?.let { setText(it.startOdo.toString()) } }

        val f = column()
        val types = VehicleType.entries
        f.addView(segments(types.map { it.label }, types.map(::iconOf), type.ordinal) { type = types[it] }.margins(top = 8))
        f.addView(label("Name, shown everywhere in the app"))
        f.addView(name)
        f.addView(label("Registration number (optional)"))
        f.addView(regNo)
        f.addView(label("Date of registration (optional)"))
        f.addView(dateButton({ regDate }) { regDate = it })
        f.addView(label(if (old == null) "Odometer now (km)" else "Last odometer reading typed by hand (km)"))
        f.addView(odo)
        if (old != null) {
            f.addView(label("Odometer when you started logging (km)"))
            f.addView(start)
            f.addView(button("Delete ${old.name}", color = R.color.due) { delete(old) }.margins(top = 32))
        }

        form(if (old == null) "Add vehicle" else "Edit vehicle", f) {
            val title = name.text.toString().trim().ifEmpty { defaultName(type) }
            val km = parseInt(odo.text.toString())
            val from = if (old == null) km else parseInt(start.text.toString())
            when {
                km == null -> odo.fail("Enter the odometer reading")
                from == null -> start.fail("Enter the starting reading")
                from > km -> start.fail("This is higher than the current reading")
                else -> {
                    val date = if (old != null && old.odo == km) old.odoDate else LocalDate.now()
                    db.save(Vehicle(id, type, title, regNo.text.toString().trim().uppercase(), regDate, from, km, date))
                    finish()
                }
            }
        }
        if (old == null) name.requestFocus()
    }

    /** Used when the name is left empty: "Bike", then "Bike 2" and so on. */
    private fun defaultName(type: VehicleType): String {
        val taken = db.vehicles().map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) type.label else "${type.label} $it" }.first { it !in taken }
    }

    private fun delete(v: Vehicle) {
        val entries = db.count(EntryFilter(v.id, "", emptyList())).first
        val reminders = db.reminders().filter { it.vehicleId == v.id }
        confirm(
            "Delete ${v.name}?",
            "This also deletes its $entries entries and ${reminders.size} reminders. It cannot be undone.", "Delete"
        ) {
            db.deleteVehicle(v.id)
            reminders.forEach { Notifier.cancel(this, it.id) }
            finish()
        }
    }

    companion object {
        const val ID = "id"
        const val TYPE = "type"
    }
}
