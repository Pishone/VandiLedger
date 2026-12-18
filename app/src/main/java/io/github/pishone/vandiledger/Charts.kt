package io.github.pishone.vandiledger

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private fun View.animate(ms: Long, step: (Float) -> Unit) = ValueAnimator.ofFloat(0f, 1f).apply {
    duration = ms
    interpolator = DecelerateInterpolator()
    addUpdateListener { step(it.animatedValue as Float); invalidate() }
    start()
}

class Slice(val label: String, val value: Long, val color: Int, val icon: Int)

/** A pie chart with the total in the middle. Tapping a slice shows that slice's amount instead. */
@SuppressLint("ViewConstructor")
class Pie(private val a: BaseActivity, private val slices: List<Slice>, private val caption: String) : View(a) {
    private val total = slices.sumOf { it.value }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val icons: List<Drawable> = slices.map { a.getDrawable(it.icon)!!.mutate() }
    private val box = RectF()
    private val thick = a.dp(34).toFloat()
    private var picked = -1
    private var shown = 1f

    init {
        minimumHeight = a.dp(228)
        contentDescription = "$caption: ${formatRupees(total)}. " +
            slices.joinToString { "${it.label} ${percent(it.value, total)}" }
        isClickable = true
    }

    fun play() = apply { shown = 0f; animate(450) { shown = it } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(getDefaultSize(0, w), minimumHeight)

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - thick / 2 - a.dp(4)
        val cx = width / 2f
        val cy = height / 2f
        box.set(cx - r, cy - r, cx + r, cy + r)
        ring.strokeWidth = thick
        if (total == 0L) {
            ring.color = a.getColor(R.color.line)
            c.drawOval(box, ring)
        }
        val gap = if (slices.size > 1) Math.toDegrees(a.dp(2) / r.toDouble()).toFloat() else 0f
        var start = -90f
        slices.forEachIndexed { i, s ->
            val sweep = 360f * s.value / total * shown
            ring.color = a.getColor(s.color)
            ring.alpha = if (picked < 0 || picked == i) 255 else 70
            if (sweep > gap) c.drawArc(box, start + gap / 2, sweep - gap, false, ring)
            if (sweep > 24) {
                val mid = Math.toRadians((start + sweep / 2).toDouble())
                val x = cx + r * cos(mid).toFloat()
                val y = cy + r * sin(mid).toFloat()
                val half = a.dp(10)
                icons[i].setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
                icons[i].setTint(a.getColor(if (s.color == R.color.chart4) R.color.on_chart4 else R.color.on_chart))
                icons[i].draw(c)
            }
            start += sweep
        }
        val s = slices.getOrNull(picked)
        val room = (r - thick / 2) * 1.7f
        line(c, s?.label ?: caption, 14f, R.color.muted, cy - a.dp(22), room, false)
        line(c, formatRupees(s?.value ?: total), 30f, R.color.ink, cy + a.dp(11), room, true)
        if (s != null) line(c, percent(s.value, total), 15f, R.color.muted, cy + a.dp(33), room, false)
    }

    private fun line(c: Canvas, s: String, sp: Float, color: Int, y: Float, room: Float, bold: Boolean) {
        words.typeface = a.resources.getFont(if (bold) R.font.anek_bold else R.font.anek)
        words.textSize = a.sp(sp)
        words.color = a.getColor(color)
        val w = words.measureText(s)
        if (w > room) words.textSize *= room / w
        c.drawText(s, width / 2f, y, words)
    }

    @SuppressLint("ClickableViewAccessibility") // super reports the click.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val x = e.x - width / 2f
            val y = e.y - height / 2f
            val outer = min(width, height) / 2f
            val hit = if (hypot(x, y) in outer - thick * 1.5f..outer) at(x, y) else -1
            picked = if (hit == picked) -1 else hit
            invalidate()
        }
        return super.onTouchEvent(e)
    }

    private fun at(x: Float, y: Float): Int {
        val turn = (Math.toDegrees(atan2(y, x).toDouble()) + 450) % 360 / 360 * total
        var sum = 0L
        return slices.indexOfFirst { sum += it.value; turn < sum }
    }
}

/** Twelve columns, January to December. Tapping one opens that month. */
@SuppressLint("ViewConstructor")
class YearBars(
    private val a: BaseActivity, private val values: List<Long>, private val last: Int, private val onMonth: (Int) -> Unit
) : View(a) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = a.resources.getFont(R.font.anek); textSize = a.sp(12f) }
    private val top = roundUp(values.max())
    private val peak = values.indices.maxBy { values[it] }
    private val path = Path()
    private val bar = RectF()

    init {
        minimumHeight = a.dp(168)
        contentDescription = values.take(last).mapIndexed { i, v -> "${monthName(i + 1)} ${formatRupees(v)}" }.joinToString()
        isClickable = true
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(getDefaultSize(0, w), minimumHeight)

    override fun onDraw(c: Canvas) {
        val base = height - a.dp(24).toFloat()
        val head = a.dp(22).toFloat()
        val slot = width / 12f
        val w = min(a.dp(18).toFloat(), slot * 0.62f)
        fill.color = a.getColor(R.color.line)
        for (part in listOf(0f, 0.5f, 1f)) {
            val y = base - (base - head) * part
            c.drawRect(0f, y, width.toFloat(), y + a.dp(1), fill)
        }
        words.color = a.getColor(R.color.muted)
        words.textAlign = Paint.Align.LEFT
        c.drawText(shortRupees(top), 0f, head - a.dp(5), words)
        words.textAlign = Paint.Align.CENTER
        values.forEachIndexed { i, v ->
            val x = slot * i + slot / 2
            words.color = a.getColor(if (i < last) R.color.muted else R.color.line)
            c.drawText(monthName(i + 1).take(1), x, height - a.dp(6).toFloat(), words)
            if (v <= 0) return@forEachIndexed
            val h = maxOf((base - head) * v / top, a.dp(2).toFloat())
            val r = min(a.dp(4).toFloat(), h)
            bar.set(x - w / 2, base - h, x + w / 2, base)
            path.rewind()
            path.addRoundRect(bar, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
            fill.color = a.getColor(R.color.accent)
            c.drawPath(path, fill)
            // Only the highest month is labelled, unless it would sit on the scale's own label.
            if (i == peak && (i > 1 || h < (base - head) * 0.85f)) {
                val label = shortRupees(v)
                val half = words.measureText(label) / 2
                val at = x.coerceIn(half, width - half)
                val y = base - h - a.dp(5)
                // Covers the grid line behind the label.
                fill.color = a.getColor(R.color.card)
                c.drawRect(at - half - a.dp(2), y - a.dp(10), at + half + a.dp(2), y + a.dp(3), fill)
                words.color = a.getColor(R.color.ink)
                c.drawText(label, at, y, words)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility") // super reports the click.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val i = (e.x / width * 12).toInt().coerceIn(0, 11)
            if (i < last) onMonth(i + 1)
        }
        return super.onTouchEvent(e)
    }
}

/** The reading on number drums, like the counter on a dashboard. */
@SuppressLint("ViewConstructor")
class Odometer(private val a: BaseActivity, from: Int, private val to: Int) : View(a) {
    private val cell = Paint(Paint.ANTI_ALIAS_FLAG)
    private val digit = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = a.narrowFont; textAlign = Paint.Align.CENTER }
    private val old = from.toString().padStart(DRUMS, '0')
    private val new = to.toString().padStart(DRUMS, '0')
    private val box = RectF()
    private var done = 1f

    init {
        minimumHeight = a.dp(54)
        contentDescription = "Odometer ${formatKm(to)}"
        if (from != to) { done = 0f; animate(700) { done = it } }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(getDefaultSize(0, w), minimumHeight)

    override fun onDraw(c: Canvas) {
        val gap = a.dp(4).toFloat()
        val unit = a.dp(34).toFloat()
        val w = min(a.dp(38).toFloat(), (width - unit - gap * new.length) / new.length)
        val h = height.toFloat()
        digit.textSize = h * 0.72f
        val middle = h / 2 - (digit.ascent() + digit.descent()) / 2 - h * 0.03f
        val lead = new.length - to.toString().length
        new.forEachIndexed { i, ch ->
            val x = i * (w + gap)
            box.set(x, 0f, x + w, h)
            cell.color = a.getColor(R.color.drum)
            c.drawRoundRect(box, a.dp(6).toFloat(), a.dp(6).toFloat(), cell)
            val start = old[i].digitToInt()
            val at = start + (ch.digitToInt() - start + 10) % 10 * done
            val below = at.toInt()
            val part = at - below
            digit.color = a.getColor(if (i < lead && part == 0f) R.color.drum_idle else R.color.on_cluster)
            c.save()
            c.clipRect(box)
            c.drawText((below % 10).toString(), x + w / 2, middle - part * h, digit)
            if (part > 0f) c.drawText(((below + 1) % 10).toString(), x + w / 2, middle + (1 - part) * h, digit)
            c.restore()
        }
        digit.textSize = a.sp(17f)
        digit.color = a.getColor(R.color.on_cluster_muted)
        c.drawText("km", new.length * (w + gap) + a.dp(13), h - a.dp(10), digit)
    }

    private companion object {
        const val DRUMS = 6
    }
}
