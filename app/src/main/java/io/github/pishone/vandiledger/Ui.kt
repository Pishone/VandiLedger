package io.github.pishone.vandiledger

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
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

    /** Sets the content and keeps it clear of system bars and the keyboard. */
    protected fun show(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                v.setPadding(i.left, i.top, i.right, i.bottom)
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
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    fun <T : View> T.weight(w: Float = 1f): T = apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, w) }

    fun <T : View> T.margins(top: Int = 0, bottom: Int = 0, left: Int = 0): T = apply {
        val old = layoutParams as? LinearLayout.LayoutParams
        layoutParams = LinearLayout.LayoutParams(old?.width ?: MATCH_PARENT, old?.height ?: WRAP_CONTENT, old?.weight ?: 0f)
            .also { it.setMargins(dp(left), dp(top), 0, dp(bottom)) }
    }

    private fun shape(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(getColor(fill))
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), getColor(stroke))
    }

    private fun ripple(content: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(getColor(R.color.muted) and 0x00FFFFFF or 0x33000000), content, null)

    fun card(onClick: (() -> Unit)? = null): LinearLayout = column(16).apply {
        background = if (onClick == null) shape(R.color.card, 12) else ripple(shape(R.color.card, 12))
        onClick?.let { f -> setOnClickListener { f() } }
        margins(bottom = 12)
    }

    fun button(label: String, primary: Boolean = false, color: Int = R.color.accent, onClick: () -> Unit): TextView =
        text(label, 15f, if (primary) R.color.on_accent else color, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = ripple(if (primary) shape(R.color.accent, 12) else shape(R.color.card, 12, R.color.line))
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

    private val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = android.widget.Button::class.java.name
        }
    }

    fun label(s: String): TextView = text(s, 13f, R.color.muted).margins(top = 16)

    fun number(decimal: Boolean, hint: String = ""): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
        this.hint = hint
        setSingleLine()
    }

    fun words(hint: String = "", caps: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_TEXT or caps
        this.hint = hint
    }

    fun check(label: String, on: Boolean): CheckBox = CheckBox(this).apply {
        text = label
        textSize = 15f
        minHeight = dp(48)
        isChecked = on
    }

    fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@BaseActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        minimumHeight = dp(48)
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
        return b.margins(top = 6)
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
        val strip = text("IND", 9f, R.color.on_accent, bold = true).apply {
            setBackgroundColor(getColor(R.color.accent))
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val number = text(regNo, 13f).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        return row(strip, number).apply {
            background = shape(R.color.card, 4, R.color.muted)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.topMargin = dp(6) }
        }
    }

    /** Standard form page: back link, title, scrolling fields and a save button that stays visible. */
    protected fun form(title: String, fields: ViewGroup, onSave: (() -> Unit)?) {
        val root = column()
        root.addView(row(link("Back") { finish() }, text(title, 20f, bold = true).margins(left = 8).weight())
            .apply { setPadding(dp(8), dp(4), dp(16), dp(4)) })
        val scroll = ScrollView(this).apply {
            fields.setPadding(dp(16), 0, dp(16), dp(24))
            addView(fields)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        if (onSave != null) {
            root.addView(column().apply {
                setPadding(dp(16), dp(8), dp(16), dp(12))
                addView(button("Save", primary = true, onClick = onSave))
            })
        }
        show(root)
    }
}
