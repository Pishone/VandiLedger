package io.github.pishone.vandiledger

import android.os.Bundle
import java.time.LocalDate

class ReminderActivity : BaseActivity() {
    private class Preset(val title: String, val category: Category, val months: Int?, val km: Int?)

    /** Starting points only. Every value can be changed, and the vehicle's manual has the final say. */
    private fun presets(type: VehicleType): List<Preset> {
        val bike = type == VehicleType.BIKE
        return listOfNotNull(
            Preset("General service", Category.SERVICE, if (bike) 6 else 12, if (bike) 5000 else 10000),
            Preset("Engine oil", Category.SERVICE, if (bike) 6 else 12, if (bike) 3000 else 10000),
            if (bike) Preset("Chain clean and lube", Category.SERVICE, null, 500) else null,
            Preset("PUC renewal", Category.PUC, 12, null),
            Preset("Insurance renewal", Category.INSURANCE, 12, null),
            Preset("Tyre check", Category.PUNCTURE, 12, 10000),
            Preset("Registration renewal", Category.TAX, 180, null),
            Preset("", Category.OTHER, null, null)
        )
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getLongExtra(ID, 0)
        val vehicles = db.vehicles()
        val old = db.reminders().find { it.id == id }
        if ((id != 0L && old == null) || vehicles.isEmpty()) return finish()

        val wanted = old?.vehicleId ?: intent.getLongExtra(VEHICLE, 0)
        var vehicle = vehicles.find { it.id == wanted } ?: vehicles.first()
        var category = old?.category ?: Category.SERVICE
        var lastDate = old?.lastDate ?: LocalDate.now()
        val oldYears = old?.everyMonths?.let { it % 12 == 0 } ?: false
        var years = oldYears

        val title = words("What needs doing").apply { setText(old?.title.orEmpty()) }
        val every = number(false, "Not used").apply {
            old?.everyMonths?.let { setText((if (oldYears) it / 12 else it).toString()) }
        }
        val km = number(false, "Not used").apply { old?.everyKm?.let { setText(it.toString()) } }
        val lastOdo = number(false).apply { old?.let { setText(it.lastOdo.toString()) } }
        val preview = text("", 15f, R.color.accent, bold = true).margins(top = 8)

        var nowOdo = db.pace(vehicle).now
        fun months(): Int? = parseInt(every.text.toString())?.takeIf { it in 1..600 }?.let { if (years) it * 12 else it }
        fun distance(): Int? = parseInt(km.text.toString())?.takeIf { it > 0 }
        fun build() = Reminder(
            id, vehicle.id, title.text.toString().trim(), category, months(), distance(), lastDate,
            parseInt(lastOdo.text.toString()) ?: nowOdo.odo
        )

        fun refresh() {
            lastOdo.hint = "Now: " + formatKm(nowOdo.odo)
            val d = due(build(), LocalDate.now(), nowOdo, null)
            val parts = listOfNotNull(d.date?.let(::formatDate), d.odo?.let(::formatKm))
            preview.text = when (parts.size) {
                0 -> "Set months or years, km, or both"
                1 -> "Next due: ${parts[0]}"
                else -> "Next due: ${parts[0]} or ${parts[1]}, whichever comes first"
            }
        }

        val unit = spinner(listOf("months", "years"), if (years) 1 else 0) { years = it == 1; refresh() }
        val dateView = dateButton({ lastDate }) { lastDate = it; refresh() }
        val categories = spinner(Category.entries.map { it.label }, category.ordinal) { category = Category.entries[it] }

        fun fill(p: Preset) {
            title.setText(p.title)
            category = p.category
            categories.setSelection(p.category.ordinal)
            years = p.months != null && p.months % 12 == 0
            unit.setSelection(if (years) 1 else 0)
            every.setText(p.months?.let { if (years) it / 12 else it }?.toString().orEmpty())
            km.setText(p.km?.toString().orEmpty())
            // Registration runs from the registration date, which the app already knows.
            val regDate = vehicle.regDate
            lastDate = if (p.category == Category.TAX && regDate != null) regDate else LocalDate.now()
            dateView.text = formatDate(lastDate)
            refresh()
        }

        val f = column()
        f.addView(label("Vehicle"))
        f.addView(spinner(vehicles.map { it.name }, vehicles.indexOf(vehicle)) {
            val changed = vehicle != vehicles[it]
            vehicle = vehicles[it]
            nowOdo = db.pace(vehicle).now
            // Bikes and cars have different usual intervals, so refill an unrenamed preset.
            if (old == null && changed) {
                presets(vehicle.type).find { p -> p.title.isNotEmpty() && p.title == title.text.toString() }?.let(::fill)
            }
            refresh()
        })
        if (old == null) {
            // Names are the same for both types apart from the chain, so look the choice up by name.
            val all = presets(VehicleType.BIKE)
            f.addView(label("Start from"))
            f.addView(spinner(all.map { it.title.ifEmpty { "Something else" } }, 0) { i ->
                fill(presets(vehicle.type).find { it.title == all[i].title } ?: all[i])
            })
        }
        f.addView(label("Reminder"))
        f.addView(title)
        f.addView(label("Category"))
        f.addView(categories)
        f.addView(label("Repeat every"))
        f.addView(row(every.weight(), unit.weight().margins(left = 8)))
        f.addView(label("Or every (km)"))
        f.addView(km)
        f.addView(preview)
        f.addView(label("Last done, or current validity started"))
        f.addView(dateView)
        f.addView(label("Odometer at that time (km)"))
        f.addView(lastOdo)
        if (old != null) {
            f.addView(button("Delete reminder", color = R.color.due) {
                confirm("Delete this reminder?", old.title, "Delete") {
                    db.deleteReminder(id)
                    Notifier.cancel(this, id)
                    finish()
                }
            }.margins(top = 32))
        }
        listOf(every, km, lastOdo).forEach { it.onChange(::refresh) }
        refresh()

        form(if (old == null) "Add reminder" else "Edit reminder", f) {
            val r = build()
            when {
                r.title.isEmpty() -> title.fail("Enter a name")
                every.text.isNotBlank() && r.everyMonths == null -> every.fail("Enter 1 to 600, or leave it empty")
                km.text.isNotBlank() && r.everyKm == null -> km.fail("Enter a distance, or leave it empty")
                r.everyMonths == null && r.everyKm == null -> every.fail("Set months or years, km, or both")
                r.everyKm != null && lastOdo.text.isNotBlank() && parseInt(lastOdo.text.toString()) == null ->
                    lastOdo.fail("Enter a whole number of km")
                else -> {
                    db.save(r)
                    Notifier.cancel(this, id)
                    finish()
                }
            }
        }
    }

    companion object {
        const val ID = "id"
        const val VEHICLE = "vehicle"
    }
}
