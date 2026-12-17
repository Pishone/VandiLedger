package io.github.pishone.vandiledger

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import java.time.LocalDate

class EntryActivity : BaseActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getLongExtra(ID, 0)
        val data = db.snapshot()
        val old = data.entries.find { it.id == id }
        if ((id != 0L && old == null) || data.vehicles.isEmpty()) return finish()
        // Set when opened with "Done" on a reminder.
        val finished = data.reminders.find { it.id == intent.getLongExtra(REMINDER, 0) }

        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        val wanted = old?.vehicleId ?: finished?.vehicleId ?: intent.getLongExtra(VEHICLE, 0).takeIf { it != 0L }
            ?: prefs.getLong("vehicle", 0)
        var vehicle = data.vehicles.find { it.id == wanted } ?: data.vehicles.first()
        var category = old?.category ?: finished?.category ?: Category.FUEL
        var date = old?.date ?: LocalDate.now()

        val amount = number(true, "0").apply { textSize = 28f; old?.let { setText(plain(it.paise, 2)) } }
        val odo = number(false).apply { old?.odo?.let { setText(it.toString()) } }
        val litres = number(true).apply { old?.ml?.let { setText(plain(it, 3)) } }
        val rate = text("", 13f, R.color.muted)
        val full = check("Filled to full tank", old?.fullTank ?: true)
        val missed = check("I forgot to log a fill-up before this one", old?.missedFill ?: false)
        val note = words("Shop, parts, anything to remember").apply { setText(old?.note.orEmpty()) }
        val fuelBox = column()
        val doneBox = column()
        val done = mutableMapOf<Reminder, CheckBox>()

        fun showRate() {
            val paise = parseScaled(amount.text.toString(), 2)
            val ml = parseScaled(litres.text.toString(), 3)
            rate.text = if (paise != null && ml != null && ml > 0) "${formatMoney(paise * 1000 / ml)} per litre" else ""
        }

        /** Shows the readings around the chosen date, which helps when logging something late. */
        fun showOdoHint() {
            val known = readings(vehicle, data.entries.filter { it.vehicleId == vehicle.id && it.id != id })
            val before = known.filter { it.date <= date }.maxOfOrNull { it.odo }
            val after = known.filter { it.date > date }.minOfOrNull { it.odo }
            odo.hint = when {
                before != null && after != null -> "Between ${formatKm(before)} and ${formatKm(after)}"
                before != null -> "Last: ${formatKm(before)}"
                after != null -> "Up to ${formatKm(after)}"
                else -> ""
            }
        }

        fun refresh() {
            fuelBox.visibility = if (category == Category.FUEL) View.VISIBLE else View.GONE
            showOdoHint()
            doneBox.removeAllViews()
            done.clear()
            if (old != null) return
            val matching = data.reminders.filter { it.vehicleId == vehicle.id && (it.category == category || it.id == finished?.id) }
            if (matching.isNotEmpty()) doneBox.addView(label("Restart these reminders"))
            for (r in matching) {
                done[r] = check(r.title, if (finished != null) r.id == finished.id else matching.size == 1)
                    .also { doneBox.addView(it) }
            }
        }

        val f = column()
        f.addView(label("Vehicle"))
        f.addView(spinner(data.vehicles.map { it.name }, data.vehicles.indexOf(vehicle)) { vehicle = data.vehicles[it]; refresh() })
        f.addView(label("Category"))
        f.addView(spinner(Category.entries.map { it.label }, category.ordinal) { category = Category.entries[it]; refresh() })
        f.addView(label("Amount (₹)"))
        f.addView(amount)
        fuelBox.addView(label("Litres"))
        fuelBox.addView(litres)
        fuelBox.addView(rate)
        fuelBox.addView(full)
        fuelBox.addView(missed)
        f.addView(fuelBox)
        f.addView(label("Odometer (km)"))
        f.addView(odo)
        f.addView(label("Date"))
        f.addView(dateButton({ date }) { date = it; showOdoHint() })
        f.addView(doneBox)
        f.addView(label("Note (optional)"))
        f.addView(note)
        if (old != null) {
            f.addView(button("Delete entry", color = R.color.due) {
                confirm("Delete this entry?", "${old.category.label}, ${formatMoney(old.paise)}, ${formatDate(old.date)}", "Delete") {
                    db.deleteEntry(id)
                    finish()
                }
            }.margins(top = 32))
        }
        amount.onChange(::showRate)
        litres.onChange(::showRate)
        showRate()
        refresh()

        fun save(entry: Entry) {
            db.transaction {
                db.save(entry)
                val own = data.entries.filter { it.vehicleId == entry.vehicleId }
                done.filterValues { it.isChecked }.keys.forEach {
                    db.save(complete(it, entry.date, entry.odo ?: currentOdo(vehicle, own).odo))
                }
            }
            done.filterValues { it.isChecked }.keys.forEach { Notifier.cancel(this, it.id) }
            prefs.edit().putLong("vehicle", entry.vehicleId).apply()
            finish()
        }

        form(if (old == null) "Add entry" else "Edit entry", f) {
            val isFuel = category == Category.FUEL
            val paise = parseScaled(amount.text.toString(), 2)
            val odoText = odo.text.toString().trim()
            val km = parseInt(odoText)
            val ml = if (isFuel) parseScaled(litres.text.toString(), 3) else null
            val needsKm = done.any { (r, box) -> box.isChecked && r.everyKm != null }
            when {
                paise == null -> amount.fail("Enter the amount")
                isFuel && (ml == null || ml == 0L) -> litres.fail("Enter the litres, needed for mileage")
                km == null && odoText.isNotEmpty() -> odo.fail("Enter a whole number of km")
                km == null && isFuel -> odo.fail("Enter the odometer, needed for mileage")
                km == null && needsKm -> odo.fail("Enter the odometer, needed to restart the reminder")
                else -> {
                    val entry = Entry(
                        id, vehicle.id, date, category, paise, km, ml,
                        isFuel && full.isChecked, isFuel && missed.isChecked, note.text.toString().trim()
                    )
                    val known = readings(vehicle, data.entries.filter { it.vehicleId == vehicle.id && it.id != id })
                    val conflict = km?.let { odoConflict(date, it, known) }
                    if (conflict == null) save(entry)
                    else confirm("Check the odometer", "The reading does not fit. $conflict", "Save anyway") { save(entry) }
                }
            }
        }
        if (old == null) {
            amount.requestFocus()
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }
    }

    companion object {
        const val ID = "id"
        const val VEHICLE = "vehicle"
        const val REMINDER = "reminder"
    }
}
