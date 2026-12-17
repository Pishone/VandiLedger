package io.github.pishone.vandiledger

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.concurrent.thread

class MainActivity : BaseActivity() {
    private val tabNames = listOf("Home", "Entries", "Reminders", "Monthly")
    private var tab = HOME
    private var vehicleFilter: Long? = null
    private var month: YearMonth = YearMonth.now()
    private var data = Snapshot(emptyList(), emptyList(), emptyList())

    private lateinit var heading: TextView
    private lateinit var body: FrameLayout
    private lateinit var tabs: List<TextView>
    private lateinit var add: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = state?.getInt(TAB) ?: intent.getIntExtra(TAB, HOME)
        heading = text("", 22f, bold = true)
        body = FrameLayout(this)
        add = button("", primary = true) { if (tab == REMINDERS) open(ReminderActivity::class.java) else open(EntryActivity::class.java) }
        tabs = tabNames.mapIndexed { i, name ->
            link(name) { tab = i; render() }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) }
        }
        val root = column()
        root.addView(row(heading.weight(), link("Backup") { open(SettingsActivity::class.java) })
            .apply { setPadding(dp(16), dp(4), dp(8), dp(4)) })
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(column().apply { setPadding(dp(16), dp(8), dp(16), dp(4)); addView(add) })
        root.addView(row(*tabs.toTypedArray()))
        show(root)
        DailyJob.schedule(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tab = intent.getIntExtra(TAB, tab)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt(TAB, tab)
    }

    override fun onResume() {
        super.onResume()
        render()
        askForNotifications()
        // Some phones delay or stop background jobs, so opening the app catches up as well.
        val app = applicationContext
        thread { Notifier.check(app); AutoBackup.runIfDue(app) }
    }

    private fun open(c: Class<*>, vararg extras: Pair<String, Any>) = startActivity(Intent(this, c).apply {
        extras.forEach { (k, v) -> if (v is Long) putExtra(k, v) else putExtra(k, v.toString()) }
    })

    private fun render() {
        data = db.snapshot()
        if (data.vehicles.none { it.id == vehicleFilter }) vehicleFilter = null
        heading.text = if (tab == HOME) getString(R.string.app_name) else tabNames[tab]
        tabs.forEachIndexed { i, t ->
            t.setTextColor(getColor(if (i == tab) R.color.accent else R.color.muted))
            t.isSelected = i == tab
        }
        add.text = if (tab == REMINDERS) "Add reminder" else "Add entry"
        add.visibility = if (data.vehicles.isEmpty()) View.GONE else View.VISIBLE
        body.removeAllViews()
        body.addView(
            when {
                data.vehicles.isEmpty() -> scroll(::welcome)
                tab == ENTRIES -> entries()
                tab == REMINDERS -> scroll(::reminders)
                tab == MONTHLY -> scroll(::monthly)
                else -> scroll(::home)
            }
        )
    }

    private fun scroll(fill: (LinearLayout) -> Unit): View = ScrollView(this).apply {
        addView(column().apply { setPadding(dp(16), dp(4), dp(16), dp(16)); fill(this) })
    }

    // ---- Home ----

    private fun welcome(c: LinearLayout) {
        c.addView(text("Add your first vehicle to start logging. You can add more bikes and cars at any time.", 16f, R.color.muted).margins(top = 24, bottom = 16))
        addVehicleButtons(c)
        c.addView(text("Moving from another phone? Open Backup and restore your file.", 14f, R.color.muted).margins(top = 24))
    }

    private fun addVehicleButtons(c: LinearLayout) {
        val bike = button("Add bike") { open(VehicleActivity::class.java, VehicleActivity.TYPE to VehicleType.BIKE) }
        val car = button("Add car") { open(VehicleActivity::class.java, VehicleActivity.TYPE to VehicleType.CAR) }
        c.addView(row(bike.weight(), car.weight().margins(left = 12)))
    }

    private fun home(c: LinearLayout) {
        val urgent = dueItems(data, LocalDate.now()).filter { it.due.stage != Stage.OK }
        for (item in urgent.take(3)) c.addView(reminderCard(item))
        if (urgent.size > 3) c.addView(link("${urgent.size - 3} more due soon") { tab = REMINDERS; render() })
        for (v in data.vehicles) c.addView(vehicleCard(v))
        addVehicleButtons(c)
    }

    private fun vehicleCard(v: Vehicle): View {
        val own = data.entries.filter { it.vehicleId == v.id }
        val now = currentOdo(v, own)
        val fills = mileage(own)
        val perKm = paisePerKm(v, own)
        val spent = monthSummary(own, YearMonth.now()).total
        return card { open(VehicleActivity::class.java, VehicleActivity.ID to v.id) }.apply {
            addView(row(text(v.name, 17f, bold = true).weight(), text("Edit", 14f, R.color.accent, bold = true)))
            if (v.regNo.isNotEmpty()) addView(plate(v.regNo))
            v.regDate?.let { addView(text("Registered ${formatDate(it)}", 13f, R.color.muted).margins(top = 4)) }
            addView(text(formatKm(now.odo), 30f, bold = true).margins(top = 10))
            val days = ChronoUnit.DAYS.between(now.date, LocalDate.now())
            val seen = if (days <= 0) "Updated today" else if (days == 1L) "Updated yesterday" else "Updated $days days ago"
            addView(row(text(seen, 13f, R.color.muted).weight(), link("Update odometer") { updateOdo(v, now) }.flushRight()))
            addView(row(
                stat("Mileage", averageKmpl(fills)?.let { formatOne(it) + " km/l" } ?: "–"),
                stat("Last tank", fills.lastOrNull()?.let { formatOne(it.kmpl) + " km/l" } ?: "–"),
                stat("Cost per km", perKm?.let(::formatMoney) ?: "–"),
                stat("This month", formatRupees(spent))
            ).margins(top = 8))
        }
    }

    /** Lines the label up with the card's right edge. */
    private fun TextView.flushRight() = apply { setPadding(dp(8), 0, 0, 0) }

    private fun stat(name: String, value: String): View = column().apply {
        addView(text(name, 12f, R.color.muted))
        addView(text(value, 14f, bold = true))
    }.weight()

    private fun updateOdo(v: Vehicle, now: Reading) {
        val input = number(false, "Last: " + formatKm(now.odo))
        val box = column().apply { setPadding(dp(24), dp(8), dp(24), 0); addView(input) }
        val dialog = AlertDialog.Builder(this).setTitle("${v.name}: odometer now (km)").setView(box)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).show()
        input.requestFocus()
        // Set here so a wrong value keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val km = parseInt(input.text.toString())
            when {
                km == null -> input.fail("Enter a whole number of km")
                km < now.odo -> input.fail("Lower than the last reading. To correct a mistake, edit that entry or the vehicle.")
                else -> {
                    db.save(v.copy(odo = km, odoDate = LocalDate.now()))
                    dialog.dismiss()
                    render()
                }
            }
        }
    }

    // ---- Entries ----

    private fun filterButton(): View {
        val names = listOf("All vehicles") + data.vehicles.map { it.name }
        val at = data.vehicles.indexOfFirst { it.id == vehicleFilter } + 1
        return spinner(names, at) { i ->
            val picked = if (i == 0) null else data.vehicles[i - 1].id
            if (picked != vehicleFilter) { vehicleFilter = picked; render() }
        }
    }

    private fun entries(): View {
        val shown = data.entries.filter { vehicleFilter == null || it.vehicleId == vehicleFilter }
        val names = data.vehicles.associate { it.id to it.name }
        val kmpl = data.vehicles.flatMap { v -> mileage(data.entries.filter { it.vehicleId == v.id }) }.associateBy { it.entryId }
        val c = column().apply { setPadding(dp(16), 0, dp(16), 0) }
        c.addView(filterButton())
        if (shown.isEmpty()) {
            c.addView(text("No entries yet. Add fuel, service, FASTag and other costs as you pay them.", 15f, R.color.muted).margins(top = 24))
            return c
        }
        val list = ListView(this).apply {
            divider = getDrawable(R.color.line)
            dividerHeight = dp(1)
            isVerticalScrollBarEnabled = false
            adapter = EntryAdapter(shown, names, kmpl)
            setOnItemClickListener { _, _, i, _ -> open(EntryActivity::class.java, EntryActivity.ID to shown[i].id) }
        }
        c.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return c
    }

    private inner class EntryAdapter(
        private val items: List<Entry>,
        private val names: Map<Long, String>,
        private val kmpl: Map<Long, Mileage>
    ) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = items[i].id

        override fun getView(i: Int, reuse: View?, parent: ViewGroup): View {
            val row = reuse as? LinearLayout ?: row(
                column().apply { addView(text("", 15f, bold = true)); addView(text("", 13f, R.color.muted)) }.weight(),
                text("", 16f, bold = true).apply { gravity = Gravity.END }
            ).apply { setPadding(0, dp(10), 0, dp(10)) }
            val left = row.getChildAt(0) as LinearLayout
            val e = items[i]
            (left.getChildAt(0) as TextView).text = e.category.label
            (left.getChildAt(1) as TextView).text = listOfNotNull(
                formatDate(e.date), names[e.vehicleId], e.odo?.let(::formatKm),
                e.ml?.let { plain(it, 3) + " l" }, kmpl[e.id]?.let { formatOne(it.kmpl) + " km/l" },
                e.note.ifEmpty { null }
            ).joinToString("  ·  ")
            (row.getChildAt(1) as TextView).text = formatMoney(e.paise)
            return row
        }
    }

    // ---- Reminders ----

    private fun reminders(c: LinearLayout) {
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            c.addView(card(::openNotificationSettings).apply {
                addView(text("Notifications are off", 15f, R.color.due, bold = true))
                addView(text("Tap to turn them on, or reminders will only show inside the app.", 14f, R.color.muted))
            })
        }
        val items = dueItems(data, LocalDate.now())
        if (items.isEmpty()) {
            c.addView(text("No reminders yet. Add one for service, PUC or insurance and choose how often it repeats.", 15f, R.color.muted).margins(top = 24))
        }
        items.forEach { c.addView(reminderCard(it)) }
    }

    private fun reminderCard(item: DueItem): View {
        val r = item.reminder
        val color = when (item.due.stage) {
            Stage.DUE -> R.color.due
            Stage.SOON -> R.color.soon
            Stage.OK -> R.color.muted
        }
        val limits = listOfNotNull(
            item.due.date?.let { "on " + formatDate(it) }, item.due.odo?.let { "at " + formatKm(it) }
        ).joinToString(" or ")
        val estimate = item.due.kmDate
            ?.takeIf { item.due.stage != Stage.DUE && (item.due.date == null || it < item.due.date) }
            ?.let { "At your usual pace, around ${formatDate(maxOf(it, LocalDate.now()))}" }
        return card { open(ReminderActivity::class.java, ReminderActivity.ID to r.id) }.apply {
            val left = column().apply {
                addView(text("${item.vehicle.name}: ${r.title}", 16f, bold = true))
                addView(text(dueText(item.due), 15f, color, bold = true))
                addView(text("Due $limits", 13f, R.color.muted))
                estimate?.let { addView(text(it, 13f, R.color.muted)) }
            }
            addView(row(left.weight(), link("Done") { open(EntryActivity::class.java, EntryActivity.REMINDER to r.id) }.flushRight()))
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33 || data.reminders.isEmpty()) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        prefs.edit().putBoolean("asked", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun openNotificationSettings() = startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    // ---- Monthly ----

    private fun monthly(c: LinearLayout) {
        val all = monthSummary(data.entries, month)
        val shown = if (vehicleFilter == null) all
        else monthSummary(data.entries.filter { it.vehicleId == vehicleFilter }, month)

        c.addView(row(
            link("‹") { month = month.minusMonths(1); render() }.apply { textSize = 26f; contentDescription = "Previous month" },
            text(formatMonth(month), 17f, bold = true).apply { gravity = Gravity.CENTER }.weight(),
            link("›") { month = month.plusMonths(1); render() }.apply {
                textSize = 26f
                contentDescription = "Next month"
                visibility = if (month < YearMonth.now()) View.VISIBLE else View.INVISIBLE
            }
        ))
        c.addView(card().apply {
            addView(text("Total spent", 13f, R.color.muted))
            addView(text(formatRupees(all.total), 32f, bold = true))
            for (v in data.vehicles) {
                val spent = all.byVehicle.find { it.first == v.id }?.second ?: 0
                addView(bar(v.name, spent, all.total))
            }
        })
        c.addView(card().apply {
            addView(row(text("By category", 15f, bold = true).weight(), filterButton().weight()))
            if (shown.byCategory.isEmpty()) addView(text("Nothing spent this month.", 14f, R.color.muted))
            for ((category, spent) in shown.byCategory) addView(bar(category.label, spent, shown.total))
        })
    }

    private fun bar(name: String, value: Long, total: Long): View = column().apply {
        val share = if (total == 0L) 0f else value.toFloat() / total
        addView(row(text(name, 15f).weight(), text(formatRupees(value), 15f, bold = true)))
        addView(LinearLayout(context).apply {
            setBackgroundColor(getColor(R.color.line))
            addView(View(context).apply { setBackgroundColor(getColor(R.color.accent)) }, LinearLayout.LayoutParams(0, dp(4), share))
            addView(View(context), LinearLayout.LayoutParams(0, dp(4), 1f - share))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(4) })
    }.margins(top = 12)

    companion object {
        const val TAB = "tab"
        const val HOME = 0
        const val ENTRIES = 1
        const val REMINDERS = 2
        const val MONTHLY = 3
    }
}
