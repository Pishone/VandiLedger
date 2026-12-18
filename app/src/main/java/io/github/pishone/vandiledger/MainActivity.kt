package io.github.pishone.vandiledger

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.concurrent.thread

class MainActivity : BaseActivity() {
    private class Tab(val name: String, val icon: Int, val iconOn: Int)

    private val tabs = listOf(
        Tab("Home", R.drawable.ic_home, R.drawable.ic_home_on),
        Tab("Entries", R.drawable.ic_entries, R.drawable.ic_entries_on),
        Tab("Reminders", R.drawable.ic_bell, R.drawable.ic_bell_on),
        Tab("Spends", R.drawable.ic_spends, R.drawable.ic_spends_on)
    )
    private var tab = HOME
    private var drawn = -1

    private var vehicles = emptyList<Vehicle>()
    private var hasReminders = false
    /** The vehicle whose dashboard is open. */
    private var current = 0L
    /** Vehicle picked on Entries and Spends, or null for all. */
    private var vehicleFilter: Long? = null
    private var search = ""
    private var yearly = false
    private var month: YearMonth = YearMonth.now()
    /** Last odometer drawn for each vehicle, so the drums roll only when it has changed. */
    private val shownOdo = mutableMapOf<Long, Int>()
    private var list: ListView? = null

    private lateinit var heading: TextView
    private lateinit var action: TextView
    private lateinit var body: FrameLayout
    private lateinit var tabViews: List<LinearLayout>
    private lateinit var plus: View

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = state?.getInt(TAB) ?: intent.getIntExtra(TAB, HOME)
        current = prefs().getLong("home", 0)
        heading = text("", 24f, bold = true)
        action = link("") { if (tab == REMINDERS) addReminder() else open(SettingsActivity::class.java) }
        body = FrameLayout(this)
        plus = iconButton(R.drawable.ic_add, "Add entry", R.color.on_sun) { addEntry() }.apply {
            background = ripple(shape(R.color.sun, 18))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(48))
        }
        tabViews = tabs.mapIndexed { i, t ->
            column().apply {
                gravity = Gravity.CENTER
                addView(icon(t.icon))
                addView(text(t.name, 12f, bold = true).apply { gravity = Gravity.CENTER; setSingleLine() })
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22808080), null, null
                )
                contentDescription = t.name
                accessibilityDelegate = asButton
                setOnClickListener { tab = i; render() }
                layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f)
            }
        }
        val bar = column().apply {
            setBackgroundColor(getColor(R.color.card))
            addView(row(tabViews[HOME], tabViews[ENTRIES], plus, tabViews[REMINDERS], tabViews[SPENDS]))
        }
        val root = column()
        root.addView(row(heading.weight(), action).apply { setPadding(dp(16), dp(4), dp(8), dp(4)) })
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(bar)
        show(root, bar)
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

    private fun prefs() = getSharedPreferences("ui", MODE_PRIVATE)

    private fun open(c: Class<*>, vararg extras: Pair<String, Any>) = startActivity(Intent(this, c).apply {
        extras.forEach { (k, v) -> if (v is Long) putExtra(k, v) else putExtra(k, v.toString()) }
    })

    /** Starts with the vehicle being looked at. */
    private fun addEntry() {
        val looking = if (tab == HOME) current else vehicleFilter ?: 0L
        open(EntryActivity::class.java, EntryActivity.VEHICLE to looking)
    }

    private fun addReminder() = open(ReminderActivity::class.java, ReminderActivity.VEHICLE to current)

    private fun render() {
        vehicles = db.vehicles()
        if (vehicles.none { it.id == vehicleFilter }) vehicleFilter = null
        if (vehicles.none { it.id == current }) current = vehicles.firstOrNull()?.id ?: 0
        heading.text = if (tab == HOME) getString(R.string.app_name) else tabs[tab].name
        action.text = if (tab == REMINDERS) "Add reminder" else "Backup"
        action.visibility = if (tab == REMINDERS && vehicles.isEmpty()) View.INVISIBLE else View.VISIBLE
        tabViews.forEachIndexed { i, v ->
            val on = i == tab
            val color = getColor(if (on) R.color.accent else R.color.muted)
            (v.getChildAt(0) as ImageView).apply { setImageResource(if (on) tabs[i].iconOn else tabs[i].icon); setColorFilter(color) }
            (v.getChildAt(1) as TextView).setTextColor(color)
            v.isSelected = on
        }
        plus.visibility = if (vehicles.isEmpty()) View.INVISIBLE else View.VISIBLE

        // Coming back to the same tab keeps its place.
        val same = drawn == tab
        val scrolled = (body.getChildAt(0) as? ScrollView)?.scrollY ?: 0
        val listAt = list?.takeIf { same }?.let { Triple(it.firstVisiblePosition, it.getChildAt(0)?.top ?: 0, it.count) }
        list = null
        drawn = tab
        body.removeAllViews()
        val page = when {
            vehicles.isEmpty() -> scroll(::welcome)
            tab == ENTRIES -> entries(listAt)
            tab == REMINDERS -> scroll(::reminders)
            tab == SPENDS -> scroll { spends(it, !same) }
            else -> scroll(::home)
        }
        body.addView(page)
        if (same && scrolled > 0 && page is ScrollView) page.post { page.scrollTo(0, scrolled) }
    }

    private fun scroll(fill: (LinearLayout) -> Unit): View = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(column().apply { setPadding(dp(16), dp(4), dp(16), dp(20)); fill(this) })
    }

    private fun section(title: String) = text(title, 17f, bold = true).margins(top = 12, bottom = 8)

    private fun emptyNote(picture: Int, words: String): View = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(48), dp(24), dp(24))
        addView(badge(picture, R.color.accent, 64))
        addView(text(words, 15f, R.color.muted).apply { gravity = Gravity.CENTER }.margins(top = 16))
    }

    // ---- Home ----

    private fun welcome(c: LinearLayout) {
        c.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) },
            LinearLayout.LayoutParams(dp(96), dp(96)).also { it.gravity = Gravity.CENTER_HORIZONTAL; it.topMargin = dp(40) })
        c.addView(text("Add your first vehicle", 22f, bold = true).apply { gravity = Gravity.CENTER }.margins(top = 20))
        c.addView(text("You can add more bikes and cars at any time.", 15f, R.color.muted)
            .apply { gravity = Gravity.CENTER }.margins(top = 4, bottom = 24))
        val bike = button("Add bike", primary = true) { addVehicle(VehicleType.BIKE) }
        val car = button("Add car", primary = true) { addVehicle(VehicleType.CAR) }
        c.addView(row(bike.weight(), car.weight().margins(left = 12)))
        c.addView(text("Moving from another phone? Open Backup and restore your file.", 14f, R.color.muted)
            .apply { gravity = Gravity.CENTER }.margins(top = 24))
    }

    private fun addVehicle(type: VehicleType) = open(VehicleActivity::class.java, VehicleActivity.TYPE to type)

    private fun home(c: LinearLayout) {
        val urgent = db.dueItems(vehicles, LocalDate.now()).filter { it.due.stage != Stage.OK }
        c.addView(strip(vehicles.map { v ->
            chip(v.name, v.icon, v.id == current, urgent.any { it.vehicle.id == v.id }) {
                current = v.id
                prefs().edit().putLong("home", current).apply()
                render()
            }
        } + chip("Add", R.drawable.ic_add, false) { addVehicle(VehicleType.BIKE) }).margins(bottom = 12))

        val v = vehicles.first { it.id == current }
        val now = db.pace(v).now
        c.addView(cluster(v, now))

        val own = urgent.filter { it.vehicle.id == v.id }
        if (own.isNotEmpty()) c.addView(section("Needs attention"))
        for (item in own.take(3)) c.addView(reminderCard(item, named = false))
        if (own.size > 3) c.addView(link("${own.size - 3} more") { tab = REMINDERS; render() })

        val fills = db.mileage(v.id)
        val thisMonth = YearMonth.now()
        val spent = db.spends(thisMonth, thisMonth).filter { it.vehicleId == v.id }.sumOf { it.paise }
        if (own.isNotEmpty()) c.addView(section("At a glance"))
        c.addView(row(
            stat(R.drawable.ic_speed, R.color.chart1, "Average mileage", averageKmpl(fills)?.let(::formatOne), "km/l").weight(),
            stat(R.drawable.ic_fuel, R.color.chart3, "Last tank", fills.lastOrNull()?.let { formatOne(it.kmpl) }, "km/l").weight().margins(left = 12)
        ))
        c.addView(row(
            stat(R.drawable.ic_route, R.color.chart7, "Cost per km", db.paisePerKm(v, now.odo)?.let(::formatMoney)).weight(),
            stat(R.drawable.ic_rupee, R.color.chart2, "Spent this month", formatRupees(spent)).weight().margins(left = 12)
        ).margins(top = 12))
        if (fills.isEmpty()) {
            c.addView(text("Mileage appears after two full-tank fuel entries.", 13f, R.color.muted).margins(top = 12))
        }
    }

    /** The instrument panel: name, number plate and odometer. */
    private fun cluster(v: Vehicle, now: Reading): View = column().apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(getColor(R.color.cluster_top), getColor(R.color.cluster_bottom))
        ).apply { cornerRadius = dp(22).toFloat() }
        setPadding(dp(18), dp(10), dp(10), dp(8))

        val title = row(text(v.name, 20f, R.color.on_cluster, bold = true).apply {
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        })
        if (v.regNo.isNotEmpty()) {
            val plate = plate(v.regNo)
            (plate.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(10)
            title.addView(plate)
            // The plate always stays whole, so a long name gets what is left and wraps.
            plate.measure(0, 0)
            (title.getChildAt(0) as TextView).maxWidth =
                resources.displayMetrics.widthPixels - dp(32 + 28 + 48 + 10) - plate.measuredWidth
        }
        addView(row(title.weight(), iconButton(R.drawable.ic_edit, "Edit ${v.name}", R.color.on_cluster_muted) {
            open(VehicleActivity::class.java, VehicleActivity.ID to v.id)
        }))
        v.regDate?.let { addView(text("Registered ${formatDate(it)}", 13f, R.color.on_cluster_muted)) }

        addView(Odometer(this@MainActivity, shownOdo[v.id] ?: now.odo, now.odo).margins(top = 12))
        shownOdo[v.id] = now.odo

        val days = ChronoUnit.DAYS.between(now.date, LocalDate.now())
        val seen = if (days <= 0) "Updated today" else if (days == 1L) "Updated yesterday" else "Updated $days days ago"
        addView(row(
            text(seen, 13f, R.color.on_cluster_muted).weight(),
            link("Update odometer", R.color.sun) { updateOdo(v, now) }
        ).margins(top = 4))
    }.margins(bottom = 12)

    private fun stat(picture: Int, tint: Int, name: String, value: String?, unit: String = ""): View = card().apply {
        setPadding(dp(14), dp(14), dp(10), dp(12))
        addView(badge(picture, tint, 36))
        val number = text(value ?: "–", 21f, bold = true).apply { setSingleLine() }
        addView(row(number, text(if (value == null) "" else unit, 13f, R.color.muted).apply { setPadding(dp(5), dp(4), 0, 0) })
            .margins(top = 8))
        addView(text(name, 13f, R.color.muted))
    }

    private fun updateOdo(v: Vehicle, now: Reading) {
        val input = number(false, "Last: " + formatKm(now.odo))
        val box = column().apply { setPadding(dp(24), dp(12), dp(24), 0); addView(input) }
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

    /** "All" and one chip per vehicle, or null when there is only one vehicle. */
    private fun vehicleChips(onPick: () -> Unit): View? = if (vehicles.size < 2) null else strip(
        listOf(chip("All", null, vehicleFilter == null) { vehicleFilter = null; onPick() }) +
            vehicles.map { v -> chip(v.name, v.icon, v.id == vehicleFilter) { vehicleFilter = v.id; onPick() } }
    )

    private fun entries(at: Triple<Int, Int, Int>?): View {
        val c = column()
        vehicleChips { drawn = -1; render() }?.let { c.addView(it.apply { setPadding(dp(16), dp(4), dp(8), dp(4)) }) }

        val input = words("Search notes and categories", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply {
            setSingleLine()
            setText(search)
            background = null
            onFocusChangeListener = null
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10), 0, 0, 0)
        }
        val clear = iconButton(R.drawable.ic_close, "Clear search") { input.setText("") }
        c.addView(row(icon(R.drawable.ic_search, size = 22), input.weight(), clear).apply {
            background = shape(R.color.card, 14, R.color.line)
            setPadding(dp(14), 0, 0, 0)
            minimumHeight = dp(48)
        }.margins(top = 4, left = 16).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(16) })

        val info = text("", 13f, R.color.muted).apply { setPadding(dp(16), dp(8), dp(16), dp(4)) }
        c.addView(info)
        val nothing = FrameLayout(this)
        c.addView(nothing)
        val entries = ListView(this).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(12))
        }
        val names = vehicles.associate { it.id to it.name }
        val kmpl = vehicles.flatMap { db.mileage(it.id) }.associateBy { it.entryId }

        fun load(first: Int) {
            clear.visibility = if (search.isEmpty()) View.INVISIBLE else View.VISIBLE
            val filter = EntryFilter(vehicleFilter, search, vehicles)
            val (count, sum) = db.count(filter)
            info.text = "$count ${if (count == 1) "entry" else "entries"}  ·  ${formatRupees(sum)}"
            info.visibility = if (count == 0) View.GONE else View.VISIBLE
            nothing.removeAllViews()
            if (count == 0) nothing.addView(
                if (search.isBlank()) emptyNote(R.drawable.ic_entries_on, "No entries yet. Add fuel, service, FASTag and other costs as you pay them.")
                else emptyNote(R.drawable.ic_search, "Nothing matches “${search.trim()}”.")
            )
            val adapter = EntryAdapter(filter, count, first, names, kmpl)
            entries.adapter = adapter
            entries.setOnScrollListener(adapter)
            entries.setOnItemClickListener { _, _, i, _ -> open(EntryActivity::class.java, EntryActivity.ID to adapter.getItemId(i)) }
        }
        load(maxOf(PAGE, at?.third ?: 0))
        at?.let { entries.setSelectionFromTop(it.first, it.second) }
        input.onChange {
            if (search != input.text.toString()) { search = input.text.toString(); load(PAGE) }
        }
        c.addView(entries, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        list = entries
        return c
    }

    /** Reads entries a page at a time as the list is scrolled. */
    private inner class EntryAdapter(
        private val filter: EntryFilter, private val count: Int, first: Int,
        private val names: Map<Long, String>, private val kmpl: Map<Long, Mileage>
    ) : BaseAdapter(), AbsListView.OnScrollListener {
        private val items = db.page(filter, 0, first).toMutableList()

        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = items[i].id

        override fun onScrollStateChanged(v: AbsListView, state: Int) = Unit
        override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) {
            if (items.size >= count || first + visible < items.size - PAGE / 2) return
            items += db.page(filter, items.size, PAGE)
            notifyDataSetChanged()
        }

        private inner class Holder(val month: TextView, val badge: ImageView, val title: TextView, val detail: TextView, val note: TextView,
            val amount: TextView, val kmpl: TextView)

        override fun getView(i: Int, reuse: View?, parent: ViewGroup): View {
            val view = reuse ?: newRow()
            val h = view.tag as Holder
            val e = items[i]
            val m = YearMonth.from(e.date)
            val starts = i == 0 || YearMonth.from(items[i - 1].date) != m
            h.month.visibility = if (starts) View.VISIBLE else View.GONE
            h.month.text = formatMonth(m)
            h.badge.setImageResource(e.category.icon)
            tintBadge(h.badge, e.category.color)
            h.title.text = e.category.label
            h.detail.text = listOfNotNull(
                formatDay(e.date), names[e.vehicleId]?.takeIf { names.size > 1 && vehicleFilter == null }, e.odo?.let { formatKm(it).replace(' ', '\u00A0') },
                e.ml?.let { plain(it, 3) + "\u00A0l" }
            ).joinToString("  ·  ")
            h.note.text = e.note
            h.note.visibility = if (e.note.isEmpty()) View.GONE else View.VISIBLE
            h.amount.text = formatMoney(e.paise)
            val mileage = kmpl[e.id]
            h.kmpl.text = mileage?.let { formatOne(it.kmpl) + " km/l" }
            h.kmpl.visibility = if (mileage == null) View.GONE else View.VISIBLE
            return view
        }

        private fun newRow(): View {
            val month = text("", 14f, R.color.muted, bold = true).apply { setPadding(dp(16), dp(14), dp(16), dp(4)) }
            val badge = badge(R.drawable.ic_other, R.color.chart_rest)
            val title = text("", 16f, bold = true)
            val detail = text("", 13f, R.color.muted)
            val note = text("", 13f, R.color.muted).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
            val amount = text("", 16f, bold = true).apply { gravity = Gravity.END }
            val kmpl = text("", 13f, R.color.muted).apply { gravity = Gravity.END }
            val right = column().apply { addView(amount); addView(kmpl); setPadding(dp(8), 0, 0, 0) }
            val middle = column().apply { addView(title); addView(detail); addView(note); setPadding(dp(12), 0, 0, 0) }
            val line = row(badge, middle.weight(), right).apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
            return column().apply { addView(month); addView(line); tag = Holder(month, badge, title, detail, note, amount, kmpl) }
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
        val items = db.dueItems(vehicles, LocalDate.now())
        if (items.isEmpty()) {
            c.addView(emptyNote(R.drawable.ic_bell_on, "No reminders yet. Add one for service, PUC or insurance and choose how often it repeats."))
        }
        items.forEach { c.addView(reminderCard(it, named = vehicles.size > 1)) }
    }

    private fun reminderCard(item: DueItem, named: Boolean): View {
        val r = item.reminder
        val color = when (item.due.stage) {
            Stage.DUE -> R.color.due
            Stage.SOON -> R.color.soon
            Stage.OK -> R.color.accent
        }
        val limits = listOfNotNull(
            item.due.date?.let { "on " + formatDate(it) }, item.due.odo?.let { "at " + formatKm(it) }
        ).joinToString(" or ")
        val estimate = item.due.kmDate
            ?.takeIf { item.due.stage != Stage.DUE && (item.due.date == null || it < item.due.date) }
            ?.let { "At your usual pace, around ${formatDate(maxOf(it, LocalDate.now()))}" }
        return card { open(ReminderActivity::class.java, ReminderActivity.ID to r.id) }.apply {
            setPadding(dp(14), dp(10), dp(6), dp(14))
            val words = column().apply {
                setPadding(dp(12), 0, 0, 0)
                addView(text(if (named) "${item.vehicle.name}: ${r.title}" else r.title, 16f, bold = true))
                addView(text(dueText(item.due), 15f, if (item.due.stage == Stage.OK) R.color.muted else color, bold = true))
            }
            addView(row(badge(r.category.icon, color), words.weight(),
                link("Done") { open(EntryActivity::class.java, EntryActivity.REMINDER to r.id) }))
            val part = used(r, item.due)
            addView(meter(part, color).margins(top = 8).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8) })
            addView(text("Due $limits", 13f, R.color.muted).margins(top = 8))
            estimate?.let { addView(text(it, 13f, R.color.muted)) }
        }
    }

    /** A thin bar filled from 0 to 1. */
    private fun meter(part: Float, color: Int): View = LinearLayout(this).apply {
        background = shape(R.color.line, 3)
        clipToOutline = true
        addView(View(context).apply { background = shape(color, 3) }, LinearLayout.LayoutParams(0, dp(6), part))
        addView(View(context), LinearLayout.LayoutParams(0, dp(6), 1f - part))
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33 || db.reminders().isEmpty()) return
        val prefs = prefs()
        if (prefs.getBoolean("asked", false)) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        prefs.edit().putBoolean("asked", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun openNotificationSettings() = startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    // ---- Spends ----

    private fun spends(c: LinearLayout, play: Boolean) {
        val today = YearMonth.now()
        val from = if (yearly) YearMonth.of(month.year, 1) else month
        val to = if (yearly) YearMonth.of(month.year, 12) else month
        val all = db.spends(from, to)
        val shown = summarize(all.filter { vehicleFilter == null || it.vehicleId == vehicleFilter })
        val period = if (yearly) month.year.toString() else formatMonth(month)

        c.addView(segments(listOf("Month", "Year"), selected = if (yearly) 1 else 0) { yearly = it == 1; redraw() }.margins(bottom = 8))
        fun step(n: Long) { month = minOf(if (yearly) month.plusYears(n) else month.plusMonths(n), today); redraw() }
        c.addView(row(
            iconButton(R.drawable.ic_left, if (yearly) "Previous year" else "Previous month", R.color.accent) { step(-1) },
            text(period, 19f, bold = true).apply { gravity = Gravity.CENTER }.weight(),
            iconButton(R.drawable.ic_right, if (yearly) "Next year" else "Next month", R.color.accent) { step(1) }.apply {
                visibility = if (if (yearly) month.year < today.year else month < today) View.VISIBLE else View.INVISIBLE
            }
        ))
        vehicleChips { redraw() }?.let { c.addView(it.margins(top = 4, bottom = 12)) }

        c.addView(card().apply {
            val coloured = shown.byCategory.filter { it.first in COLOURS }.toMap()
            val rest = shown.byCategory.filter { it.first !in COLOURS }
            val slices = COLOURS.mapNotNull { (k, color) -> coloured[k]?.let { Slice(k.label, it, color, k.icon) } } +
                listOfNotNull(rest.takeIf { it.isNotEmpty() }?.let { r ->
                    Slice(r.singleOrNull()?.first?.label ?: "Others", r.sumOf { it.second }, R.color.chart_rest, r.singleOrNull()?.first?.icon ?: R.drawable.ic_other)
                })
            addView(Pie(this@MainActivity, slices, "Total spent").apply { if (play) play() })
            if (shown.total == 0L) addView(text("Nothing spent in $period.", 14f, R.color.muted).apply { gravity = Gravity.CENTER }.margins(top = 8))
            val rows = shown.byCategory.map { (k, spent) ->
                row(
                    badge(k.icon, k.color, 36),
                    text(k.label, 15f).apply { setPadding(dp(12), 0, dp(8), 0) }.weight(),
                    text(percent(spent, shown.total), 14f, R.color.muted).apply { setPadding(0, 0, dp(12), 0) },
                    text(formatRupees(spent), 16f, bold = true)
                ).margins(top = 10)
            }
            // A long tail is folded away so the rest of the page stays within reach.
            val first = if (rows.size > 7) 5 else rows.size
            rows.take(first).forEach(::addView)
            if (first < rows.size) {
                lateinit var more: View
                more = link("Show ${rows.size - first} more") { removeView(more); rows.drop(first).forEach(::addView) }
                addView(more.margins(top = 8))
            }
        })

        if (yearly && shown.total > 0) c.addView(card().apply {
            val last = if (month.year == today.year) today.monthValue else 12
            addView(text("Month by month", 17f, bold = true))
            addView(text("Average ${formatRupees(shown.total / last)} a month. Tap a month to open it.", 13f, R.color.muted))
            addView(YearBars(this@MainActivity, (1..12).map { shown.byMonth[YearMonth.of(month.year, it)] ?: 0 }, last) {
                month = YearMonth.of(month.year, it)
                yearly = false
                redraw()
            }.margins(top = 8))
        })

        if (vehicleFilter == null && vehicles.size > 1 && shown.total > 0) c.addView(card().apply {
            addView(text("By vehicle", 17f, bold = true))
            for (v in vehicles) {
                val spent = shown.byVehicle[v.id] ?: 0
                addView(row(
                    icon(v.icon, R.color.accent, 22),
                    text(v.name, 15f).apply { setPadding(dp(10), 0, dp(8), 0) }.weight(),
                    text(formatRupees(spent), 16f, bold = true)
                ).margins(top = 14))
                addView(meter(spent.toFloat() / shown.total, R.color.accent).margins(top = 6))
            }
        })
    }

    /** Shows Spends again from the top, with the chart growing in. */
    private fun redraw() { drawn = -1; render() }

    companion object {
        const val TAB = "tab"
        const val HOME = 0
        const val ENTRIES = 1
        const val REMINDERS = 2
        const val SPENDS = 3
        private const val PAGE = 50
    }
}
