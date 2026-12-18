package io.github.pishone.vandiledger

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.LinearLayout
import java.time.LocalDate

class EntryActivity : BaseActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getLongExtra(ID, 0)
        val vehicles = db.vehicles()
        val reminders = db.reminders()
        val old = if (id == 0L) null else db.entry(id)
        if ((id != 0L && old == null) || vehicles.isEmpty()) return finish()
        // Set when opened with "Done" on a reminder.
        val finished = reminders.find { it.id == intent.getLongExtra(REMINDER, 0) }

        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        val wanted = old?.vehicleId ?: finished?.vehicleId ?: intent.getLongExtra(VEHICLE, 0).takeIf { it != 0L }
            ?: prefs.getLong("vehicle", 0)
        var vehicle = vehicles.find { it.id == wanted } ?: vehicles.first()
        var category = old?.category ?: finished?.category ?: Category.FUEL
        var date = old?.date ?: LocalDate.now()
        var known = emptyList<Reading>()

        val amount = number(true, "0").apply { old?.let { setText(plain(it.paise, 2)) } }
        val litres = number(true, "0").apply { old?.ml?.let { setText(plain(it, 3)) } }
        val price = number(true, "0")
        listOf(amount, litres, price).forEach { it.textSize = 19f; it.typeface = boldFont }
        val odo = number(false).apply { old?.odo?.let { setText(it.toString()) } }
        val odoHint = text("", 13f, R.color.muted).margins(top = 4)
        val full = check("Full tank", old?.fullTank ?: true)
        val missed = check("Missed a fill-up before this", old?.missedFill ?: false)
        val note = words("Shop, parts, anything to remember").apply { setText(old?.note.orEmpty()) }
        val fuelTicks = row(full, missed.weight().margins(left = 12))
        val litresBox = field("Litres", litres).weight(0.9f).margins(left = 8)
        val priceBox = field("₹ per litre", price).weight(0.9f).margins(left = 8)
        val doneBox = column()
        val done = mutableMapOf<Reminder, CheckBox>()

        // ---- Any two of amount, litres and price fill in the third ----
        val fuelInputs = mapOf(FuelField.AMOUNT to amount, FuelField.LITRES to litres, FuelField.PRICE to price)
        fun scale(k: FuelField) = if (k == FuelField.LITRES) 3 else 2
        fun value(k: FuelField) = fuelInputs.getValue(k).let { parseScaled(it.text.toString(), scale(k)) }
        var filled: FuelField? = null
        var filling = false
        fun fill(k: FuelField?) {
            filled = k
            fuelInputs.forEach { (f, input) -> input.setTextColor(getColor(if (f == k) R.color.accent else R.color.ink)) }
            if (k == null) return
            val v = FuelValues(value(FuelField.AMOUNT), value(FuelField.LITRES), value(FuelField.PRICE)).without(k)
            filling = true
            fuelInputs.getValue(k).setText(v?.let { plain(it, scale(k)) }.orEmpty())
            filling = false
        }
        fuelInputs.forEach { (k, input) ->
            input.onChange {
                if (filling || category != Category.FUEL) return@onChange
                input.error = null
                val empty = fuelInputs.filterValues { it.text.isBlank() }.keys
                fill(fieldToFill(k, filled, empty))
            }
        }
        if (old?.ml != null) fill(FuelField.PRICE)

        // The keyboard's next key skips whatever is already filled in.
        listOf(amount, litres, price).forEach { input ->
            input.imeOptions = EditorInfo.IME_ACTION_NEXT
            input.setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_NEXT) return@setOnEditorActionListener false
                val blank = if (category == Category.FUEL) listOf(litres, price).find { it.text.isBlank() } else null
                (blank ?: odo).requestFocus()
            }
        }
        odo.imeOptions = EditorInfo.IME_ACTION_DONE

        /** Shows the readings around the chosen date, which helps when logging something late. */
        fun showOdoHint() {
            val before = known.filter { it.date <= date }.maxOfOrNull { it.odo }
            val after = known.filter { it.date > date }.minOfOrNull { it.odo }
            odoHint.text = when {
                before != null && after != null -> "Odometer on this date: between ${formatKm(before)} and ${formatKm(after)}"
                before != null -> "Last odometer: ${formatKm(before)}"
                after != null -> "Odometer on this date: up to ${formatKm(after)}"
                else -> ""
            }
        }

        fun refresh() {
            val fuel = if (category == Category.FUEL) View.VISIBLE else View.GONE
            listOf(litresBox, priceBox, fuelTicks).forEach { it.visibility = fuel }
            known = db.readings(vehicle, id)
            showOdoHint()
            doneBox.removeAllViews()
            done.clear()
            if (old != null) return
            val matching = reminders.filter { it.vehicleId == vehicle.id && (it.category == category || it.id == finished?.id) }
            if (matching.isNotEmpty()) doneBox.addView(label("Restart these reminders"))
            for (r in matching) {
                done[r] = check(r.title, if (finished != null) r.id == finished.id else matching.size == 1)
                    .also { doneBox.addView(it) }
            }
        }

        // ---- Layout: everything for a fuel entry fits on one screen ----
        val f = column()
        val vehicleRow = column()
        fun drawVehicles() {
            vehicleRow.removeAllViews()
            vehicleRow.addView(strip(vehicles.map { v ->
                chip(v.name, v.icon, v == vehicle) { vehicle = v; drawVehicles(); refresh() }
            }))
        }
        if (vehicles.size > 1) { drawVehicles(); f.addView(vehicleRow.margins(top = 4, bottom = 8)) }

        val tiles = mutableMapOf<Category, View>()
        fun mark() = tiles.forEach { (k, v) ->
            v.isSelected = k == category
            v.background = ripple(if (k == category) shape(R.color.card, 14, R.color.accent) else shape(R.color.bg, 14))
        }
        for (k in Category.entries) tiles[k] = column(4).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(badge(k.icon, k.color, 38).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4) })
            addView(text(k.label, 12f).apply { gravity = Gravity.CENTER; setLines(2) }.margins(top = 2))
            contentDescription = k.label
            accessibilityDelegate = asButton
            setOnClickListener {
                category = k
                // The amount may have changed while another category was open.
                if (k == Category.FUEL) fill(filled)
                mark()
                refresh()
            }
            layoutParams = LinearLayout.LayoutParams(dp(82), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        mark()
        f.addView(strip(tiles.values.toList()))

        f.addView(row(field("Amount (₹)", amount).weight(1.1f), litresBox, priceBox))
        f.addView(row(
            field("Odometer (km)", odo).weight(),
            field("Date", dateButton({ date }) { date = it; showOdoHint() }).weight().margins(left = 8)
        ))
        f.addView(odoHint)
        f.addView(fuelTicks)
        f.addView(doneBox)
        f.addView(field("Note (optional)", note))
        if (old != null) {
            f.addView(button("Delete entry", color = R.color.due) {
                confirm("Delete this entry?", "${old.category.label}, ${formatMoney(old.paise)}, ${formatDate(old.date)}", "Delete") {
                    db.deleteEntry(id)
                    finish()
                }
            }.margins(top = 24))
        }
        refresh()

        fun save(entry: Entry) {
            db.transaction {
                val now = db.pace(vehicle).now.odo
                db.save(entry)
                done.filterValues { it.isChecked }.keys.forEach { db.save(complete(it, entry.date, entry.odo ?: now)) }
            }
            done.filterValues { it.isChecked }.keys.forEach { Notifier.cancel(this, it.id) }
            prefs.edit().putLong("vehicle", entry.vehicleId).apply()
            finish()
        }

        form(if (old == null) "Add entry" else "Edit entry", f) {
            val isFuel = category == Category.FUEL
            val paise = value(FuelField.AMOUNT)
            val odoText = odo.text.toString().trim()
            val km = parseInt(odoText)
            val ml = if (isFuel) value(FuelField.LITRES) else null
            val needsKm = done.any { (r, box) -> box.isChecked && r.everyKm != null }
            when {
                paise == null -> amount.fail(if (isFuel) "Enter any two of amount, litres and price" else "Enter the amount")
                isFuel && (ml == null || ml == 0L) -> litres.fail("Enter the litres or the price per litre, needed for mileage")
                km == null && odoText.isNotEmpty() -> odo.fail("Enter a whole number of km")
                km == null && isFuel -> odo.fail("Enter the odometer, needed for mileage")
                km == null && needsKm -> odo.fail("Enter the odometer, needed to restart the reminder")
                else -> {
                    val entry = Entry(
                        id, vehicle.id, date, category, paise, km, ml,
                        isFuel && full.isChecked, isFuel && missed.isChecked, note.text.toString().trim()
                    )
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
