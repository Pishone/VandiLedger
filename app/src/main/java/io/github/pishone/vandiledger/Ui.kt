package io.github.pishone.vandiledger

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate

/** Shared look and small view builders. Plain framework views keep the app tiny. */
abstract class BaseActivity : Activity() {
    protected val db: Db by lazy { Db.get(this) }

    fun dp(n: Int): Int = (n * resources.displayMetrics.density + 0.5f).toInt()
    fun sp(n: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, n, resources.displayMetrics)

    /** Sets the content and keeps it clear of system bars and the keyboard. */
    protected fun show(root: View, bottomBar: View? = null) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                // A bottom bar runs to the screen's edge and steps aside for the keyboard.
                val typing = insets.isVisible(WindowInsets.Type.ime())
                bottomBar?.setPadding(0, 0, 0, i.bottom)
                bottomBar?.visibility = if (typing) View.GONE else View.VISIBLE
                v.setPadding(i.left, i.top, i.right, if (bottomBar == null || typing) i.bottom else 0)
            }
            insets
        }
        setContentView(root)
    }

    fun column(pad: Int = 0): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    fun text(s: String, size: Float = 15f, color: Int = R.color.ink, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(getColor(color))
            typeface = if (bold) boldFont else plainFont
        }

    protected val plainFont: Typeface by lazy { resources.getFont(R.font.anek) }
    protected val boldFont: Typeface by lazy { resources.getFont(R.font.anek_bold) }

    /** Condensed, for number plates and the odometer. */
    val narrowFont: Typeface by lazy { resources.getFont(R.font.anek_narrow) }

    fun icon(res: Int, color: Int = R.color.muted, size: Int = 24): ImageView = ImageView(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(getColor(color))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** An icon on a soft square of its own colour. */
    fun badge(res: Int, color: Int, size: Int = 40): ImageView = icon(res, color, size).apply {
        val pad = dp(size) * 22 / 100
        setPadding(pad, pad, pad, pad)
        tintBadge(this, color)
    }

    fun tintBadge(v: ImageView, color: Int) {
        v.imageTintList = ColorStateList.valueOf(getColor(color))
        v.background = GradientDrawable().apply {
            setColor(getColor(color) and 0x00FFFFFF or 0x24000000)
            cornerRadius = dp(12).toFloat()
        }
    }

    fun iconButton(res: Int, label: String, color: Int = R.color.muted, onClick: () -> Unit): ImageView =
        icon(res, color, 48).apply {
            setPadding(dp(13), dp(13), dp(13), dp(13))
            contentDescription = label
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), null, null)
            accessibilityDelegate = asButton
            setOnClickListener { onClick() }
        }

    /** A rounded choice with an optional icon. [alert] adds a red dot. */
    fun chip(label: String, res: Int?, on: Boolean, alert: Boolean = false, onClick: () -> Unit): View {
        val ink = if (on) R.color.on_accent else R.color.ink
        return row().apply {
            res?.let { addView(icon(it, if (on) R.color.on_accent else R.color.accent, 20)) }
            addView(text(label, 15f, ink, bold = true).apply {
                setSingleLine()
                setPadding(if (res == null) 0 else dp(7), 0, 0, 0)
            }, WRAP_CONTENT, WRAP_CONTENT)
            if (alert) addView(View(context).apply { background = shape(if (on) R.color.sun else R.color.due, 4) },
                LinearLayout.LayoutParams(dp(8), dp(8)).also { it.leftMargin = dp(7) })
            minimumHeight = dp(44)
            setPadding(dp(14), 0, dp(14), 0)
            background = ripple(if (on) shape(R.color.accent, 22) else shape(R.color.card, 22, R.color.line))
            isSelected = on
            contentDescription = if (alert) "$label, something is due" else label
            accessibilityDelegate = asButton
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.rightMargin = dp(8) }
        }
    }

    /** Chips side by side that scroll when they do not fit, starting with the selected one in view. */
    fun strip(items: List<View>): HorizontalScrollView = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(row(*items.toTypedArray()))
        items.find { it.isSelected }?.let { chosen ->
            addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    removeOnLayoutChangeListener(this)
                    scrollTo(chosen.left - (width - chosen.width) / 2, 0)
                }
            })
        }
    }

    /** Two or more choices in one bar, where exactly one is on. */
    fun segments(names: List<String>, icons: List<Int>? = null, selected: Int, onPick: (Int) -> Unit): View {
        val bar = row().apply { background = shape(R.color.line, 14); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        fun fill(at: Int) {
            bar.removeAllViews()
            names.forEachIndexed { i, name ->
                val on = i == at
                bar.addView(row().apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(44)
                    icons?.let { addView(icon(it[i], if (on) R.color.accent else R.color.muted, 22)) }
                    addView(text(name, 15f, if (on) R.color.ink else R.color.muted, bold = true)
                        .apply { setPadding(if (icons == null) 0 else dp(8), 0, 0, 0) }, WRAP_CONTENT, WRAP_CONTENT)
                    if (on) background = shape(R.color.card, 11)
                    isSelected = on
                    contentDescription = name
                    accessibilityDelegate = asButton
                    setOnClickListener { if (!on) { fill(i); onPick(i) } }
                }.weight())
            }
        }
        fill(selected)
        return bar
    }

    fun <T : View> T.weight(w: Float = 1f): T = apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, w) }

    fun <T : View> T.margins(top: Int = 0, bottom: Int = 0, left: Int = 0): T = apply {
        val old = layoutParams as? LinearLayout.LayoutParams
        layoutParams = LinearLayout.LayoutParams(old?.width ?: MATCH_PARENT, old?.height ?: WRAP_CONTENT, old?.weight ?: 0f)
            .also { it.setMargins(dp(left), dp(top), 0, dp(bottom)) }
    }

    fun shape(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(getColor(fill))
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), getColor(stroke))
    }

    fun ripple(content: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(getColor(R.color.muted) and 0x00FFFFFF or 0x33000000), content, null)

    fun card(onClick: (() -> Unit)? = null): LinearLayout = column(16).apply {
        background = if (onClick == null) shape(R.color.card, 18) else ripple(shape(R.color.card, 18))
        onClick?.let { f -> setOnClickListener { f() } }
        margins(bottom = 12)
    }

    fun button(label: String, primary: Boolean = false, color: Int = R.color.accent, onClick: () -> Unit): TextView =
        text(label, 15f, if (primary) R.color.on_accent else color, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = ripple(if (primary) shape(R.color.accent, 14) else shape(R.color.card, 14, R.color.line))
            isFocusable = true
            accessibilityDelegate = asButton
            setOnClickListener { onClick() }
        }

    /** A text-only button for headers and inline actions. */
    fun link(label: String, color: Int = R.color.accent, onClick: () -> Unit): TextView =
        text(label, 15f, color, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), null, shape(R.color.card, 12))
            isFocusable = true
            accessibilityDelegate = asButton
            setOnClickListener { onClick() }
        }

    val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = android.widget.Button::class.java.name
        }
    }

    fun label(s: String): TextView = text(s, 13f, R.color.muted).margins(top = 12, bottom = 4)

    /** A name with its input underneath, for placing several in a row. */
    fun field(name: String, input: View): LinearLayout = column().apply {
        addView(label(name).apply { setSingleLine() })
        addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun EditText.boxed() = apply {
        background = shape(R.color.card, 12, R.color.line)
        setOnFocusChangeListener { v, has -> v.background = shape(R.color.card, 12, if (has) R.color.accent else R.color.line) }
        minHeight = dp(48)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        textSize = 16f
        typeface = plainFont
    }

    fun number(decimal: Boolean, hint: String = ""): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
        this.hint = hint
        setSingleLine()
    }.boxed()

    fun words(hint: String = "", caps: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_TEXT or caps
        this.hint = hint
    }.boxed()

    fun check(label: String, on: Boolean): CheckBox = CheckBox(this).apply {
        text = label
        textSize = 14f
        typeface = plainFont
        minHeight = dp(48)
        isChecked = on
    }

    fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@BaseActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        minimumHeight = dp(48)
        setPadding(dp(4), 0, dp(32), 0)
        background = LayerDrawable(arrayOf(
            shape(R.color.card, 12, R.color.line),
            getDrawable(R.drawable.ic_down)!!.mutate().apply { setTint(getColor(R.color.muted)) }
        )).apply {
            setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
            setLayerSize(1, dp(24), dp(24))
            setLayerInsetEnd(1, dp(8))
        }
        setSelection(selected)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = onPick(position)
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
    }

    /** A button showing a date. [get] may return null for "not set". */
    fun dateButton(get: () -> LocalDate?, allowFuture: Boolean = false, set: (LocalDate) -> Unit): TextView {
        lateinit var b: TextView
        b = button(get()?.let(::formatDate) ?: "Choose a date") {
            val d = get() ?: LocalDate.now()
            DatePickerDialog(this, { _, y, m, day ->
                set(LocalDate.of(y, m + 1, day))
                b.text = formatDate(LocalDate.of(y, m + 1, day))
            }, d.year, d.monthValue - 1, d.dayOfMonth).apply {
                if (!allowFuture) datePicker.maxDate = System.currentTimeMillis()
            }.show()
        }
        return b.apply {
            gravity = Gravity.CENTER_VERTICAL
            typeface = plainFont
            textSize = 16f
            setTextColor(getColor(R.color.ink))
            background = ripple(shape(R.color.card, 12, R.color.line))
            setPadding(dp(12), dp(8), dp(8), dp(8))
            val mark = getDrawable(R.drawable.ic_calendar)!!.mutate()
            mark.setBounds(0, 0, dp(20), dp(20))
            mark.setTint(getColor(R.color.muted))
            setCompoundDrawablesRelative(null, null, mark, null)
        }.margins()
    }

    fun EditText.onChange(f: () -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun afterTextChanged(s: Editable?) = f()
    })

    fun EditText.fail(message: String) {
        error = message
        requestFocus()
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    fun confirm(title: String, message: String, action: String, onYes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton("Cancel", null).show()
    }

    /** Registration number drawn like a number plate. */
    fun plate(regNo: String): View {
        val strip = View(this).apply {
            setBackgroundColor(getColor(R.color.plate_strip))
            layoutParams = LinearLayout.LayoutParams(dp(5), MATCH_PARENT)
        }
        val number = text(regNo, 14f, R.color.plate_ink).apply {
            typeface = narrowFont
            letterSpacing = 0.04f
            setSingleLine()
            setPadding(dp(6), dp(1), dp(7), dp(1))
        }
        return row(strip, number).apply {
            background = shape(R.color.plate, 4)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        }
    }

    /** Standard form page: back link, title, scrolling fields and a save button that stays visible. */
    protected fun form(title: String, fields: ViewGroup, onSave: (() -> Unit)?) {
        val root = column()
        root.addView(row(iconButton(R.drawable.ic_back, "Back", R.color.ink) { finish() }, text(title, 21f, bold = true).weight())
            .apply { setPadding(dp(4), dp(2), dp(16), 0) })
        val scroll = ScrollView(this).apply {
            fields.setPadding(dp(16), 0, dp(16), dp(24))
            addView(fields)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        if (onSave != null) {
            root.addView(column().apply {
                setPadding(dp(16), dp(8), dp(16), dp(8))
                addView(button("Save", primary = true, onClick = onSave))
            })
        }
        show(root)
    }
}

val Vehicle.icon: Int get() = iconOf(type)
fun iconOf(type: VehicleType): Int = if (type == VehicleType.BIKE) R.drawable.ic_bike else R.drawable.ic_car

val Category.icon: Int
    get() = when (this) {
        Category.FUEL -> R.drawable.ic_fuel
        Category.SERVICE -> R.drawable.ic_service
        Category.REPAIR -> R.drawable.ic_repair
        Category.PUNCTURE -> R.drawable.ic_puncture
        Category.PUC -> R.drawable.ic_puc
        Category.INSURANCE -> R.drawable.ic_insurance
        Category.FASTAG -> R.drawable.ic_fastag
        Category.PARKING -> R.drawable.ic_parking
        Category.FINE -> R.drawable.ic_fine
        Category.ACCESSORIES -> R.drawable.ic_accessories
        Category.WASH -> R.drawable.ic_wash
        Category.TAX -> R.drawable.ic_tax
        Category.OTHER -> R.drawable.ic_other
    }

/**
 * Categories with a colour of their own, in the order they go round the chart. The order keeps neighbours
 * apart for colour-blind eyes. The rest share grey, because more than eight colours stop being readable.
 */
val COLOURS: Map<Category, Int> = linkedMapOf(
    Category.FUEL to R.color.chart1,
    Category.SERVICE to R.color.chart2,
    Category.REPAIR to R.color.chart3,
    Category.INSURANCE to R.color.chart4,
    Category.PUNCTURE to R.color.chart5,
    Category.FASTAG to R.color.chart6,
    Category.PARKING to R.color.chart7,
    Category.ACCESSORIES to R.color.chart8
)

val Category.color: Int get() = COLOURS[this] ?: R.color.chart_rest
