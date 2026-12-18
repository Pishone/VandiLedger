package io.github.pishone.vandiledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

const val WARN_DAYS = 15L
const val WARN_KM = 300
const val PACE_DAYS = 180L
private const val MIN_KM_FOR_COST = 100

// ---- Odometer ----

data class Reading(val date: LocalDate, val odo: Int)

private val byOdo = compareBy<Reading>({ it.odo }, { it.date })

/** The highest reading; on a tie, the most recent one. */
fun latest(readings: List<Reading>): Reading = readings.maxWith(byOdo)

/** Where the odometer is now and how fast it moves: all that reminders need to know about a vehicle. */
data class Pace(val now: Reading, val perDay: Double?)

fun pace(readings: List<Reading>) = Pace(latest(readings), kmPerDay(readings))

/** Average daily distance over the last six months of readings, or null if there is too little to go on. */
fun kmPerDay(readings: List<Reading>): Double? {
    val last = readings.maxWithOrNull(byOdo) ?: return null
    val first = readings
        .filter { it.date >= last.date.minusDays(PACE_DAYS) && it.date <= last.date }
        .minWithOrNull(compareBy({ it.date }, { it.odo })) ?: return null
    val days = ChronoUnit.DAYS.between(first.date, last.date)
    val km = last.odo - first.odo
    return if (days < 14 || km <= 0) null else km.toDouble() / days
}

/** Returns why a reading looks wrong next to the dated readings around it, or null if it fits. */
fun odoConflict(date: LocalDate, odo: Int, others: List<Reading>): String? {
    others.filter { it.date < date }.maxByOrNull { it.odo }?.let {
        if (it.odo > odo) return "It is lower than ${formatKm(it.odo)} on ${formatDate(it.date)}."
    }
    others.filter { it.date > date }.minByOrNull { it.odo }?.let {
        if (it.odo < odo) return "It is higher than ${formatKm(it.odo)} on ${formatDate(it.date)}."
    }
    return null
}

// ---- Mileage ----

data class Mileage(val entryId: Long, val km: Int, val ml: Long) {
    val kmpl: Double get() = km * 1000.0 / ml
}

/**
 * Tank-to-tank mileage: distance between two full tanks divided by all fuel added since the first.
 * Partial fills count towards the next full tank.
 */
fun mileage(entries: List<Entry>): List<Mileage> {
    val out = mutableListOf<Mileage>()
    var fullAt: Int? = null
    var used = 0L
    val fills = entries.filter { it.category == Category.FUEL }
        .sortedWith(compareBy({ it.date }, { it.odo ?: Int.MAX_VALUE }, { it.id }))
    for (e in fills) {
        if (e.missedFill || e.ml == null || e.ml <= 0) {
            fullAt = null
        } else {
            used += e.ml
        }
        if (e.fullTank && e.odo != null) {
            val from = fullAt
            if (from != null && e.odo > from) out += Mileage(e.id, e.odo - from, used)
            fullAt = e.odo
            used = 0
        }
    }
    return out
}

fun averageKmpl(points: List<Mileage>): Double? =
    if (points.isEmpty()) null else points.sumOf { it.km } * 1000.0 / points.sumOf { it.ml }

/** Everything spent divided by distance covered, in paise. Null until the distance is meaningful. */
fun paisePerKm(spent: Long, fromOdo: Int, toOdo: Int): Long? {
    val km = toOdo - fromOdo
    return if (km < MIN_KM_FOR_COST) null else spent / km
}

// ---- Fuel: any two of amount, litres and price give the third ----

enum class FuelField { AMOUNT, LITRES, PRICE }

/** Amount and price in paise, quantity in ml. */
data class FuelValues(val paise: Long?, val ml: Long?, val price: Long?) {
    fun without(f: FuelField): Long? = when (f) {
        FuelField.AMOUNT -> if (ml != null && price != null) divide(ml * price, 1000) else null
        FuelField.LITRES -> if (paise != null && price != null) divide(paise * 1000, price) else null
        FuelField.PRICE -> if (paise != null && ml != null) divide(paise * 1000, ml) else null
    }

    private fun divide(a: Long, b: Long): Long? = if (a <= 0 || b <= 0) null else (a + b / 2) / b
}

/**
 * Which field the app should fill in after the user typed in [typed]. [filled] is the one it filled before.
 * Amount and litres are what the bill shows, so the price gives way first.
 */
fun fieldToFill(typed: FuelField, filled: FuelField?, empty: Set<FuelField>): FuelField? = when {
    filled != null && filled != typed -> filled
    filled == typed -> if (typed == FuelField.PRICE) FuelField.LITRES else FuelField.PRICE
    else -> (empty - typed).singleOrNull()
}

// ---- Reminders ----

data class Due(
    val stage: Stage,
    val date: LocalDate?,
    val odo: Int?,
    val daysLeft: Long?,
    val kmLeft: Int?,
    /** When the km limit is likely to be reached at the usual pace. */
    val kmDate: LocalDate?
) {
    /** Whichever limit is expected first. */
    val expected: LocalDate? get() = listOfNotNull(date, kmDate).minOrNull()
}

fun due(r: Reminder, today: LocalDate, now: Reading, perDay: Double?): Due {
    val date = r.everyMonths?.let { r.lastDate.plusMonths(it.toLong()) }
    val odo = r.everyKm?.let { r.lastOdo + it }
    val daysLeft = date?.let { ChronoUnit.DAYS.between(today, it) }
    val kmLeft = odo?.let { it - now.odo }
    val kmDate = if (kmLeft != null && perDay != null) {
        now.date.plusDays(ceil(maxOf(kmLeft, 0) / perDay).toLong())
    } else null
    val stage = when {
        (daysLeft != null && daysLeft <= 0) || (kmLeft != null && kmLeft <= 0) -> Stage.DUE
        (daysLeft != null && daysLeft <= WARN_DAYS) ||
            (kmLeft != null && kmLeft <= WARN_KM) ||
            // The odometer is only known when something is logged, so also warn on the estimate.
            (kmDate != null && kmDate <= today.plusDays(WARN_DAYS)) -> Stage.SOON
        else -> Stage.OK
    }
    return Due(stage, date, odo, daysLeft, kmLeft, kmDate)
}

data class DueItem(val vehicle: Vehicle, val reminder: Reminder, val due: Due)

/** All reminders, most urgent first. */
fun dueItems(vehicles: List<Vehicle>, reminders: List<Reminder>, today: LocalDate, paceOf: (Vehicle) -> Pace): List<DueItem> =
    vehicles.flatMap { v ->
        val own = reminders.filter { it.vehicleId == v.id }
        if (own.isEmpty()) return@flatMap emptyList()
        val p = paceOf(v)
        own.map { DueItem(v, it, due(it, today, p.now, p.perDay)) }
    }.sortedWith(compareByDescending<DueItem> { it.due.stage }.thenBy { it.due.expected ?: LocalDate.MAX })

/** How much of the interval has passed, from 0 to 1, for whichever limit is further along. */
fun used(r: Reminder, d: Due): Float {
    val time = if (d.date != null && d.daysLeft != null)
        1f - d.daysLeft.toFloat() / maxOf(1L, ChronoUnit.DAYS.between(r.lastDate, d.date)) else 0f
    val distance = if (r.everyKm != null && d.kmLeft != null) 1f - d.kmLeft.toFloat() / r.everyKm else 0f
    return maxOf(time, distance).coerceIn(0f, 1f)
}

/** "In 12 days or 450 km" / "Overdue by 3 days". Shows both limits when both are set. */
fun dueText(d: Due): String {
    val late = listOfNotNull(
        d.daysLeft?.takeIf { it < 0 }?.let { days(-it) },
        d.kmLeft?.takeIf { it < 0 }?.let { formatKm(-it) }
    )
    if (late.isNotEmpty()) return "Overdue by " + late.joinToString(" and ")
    if (d.stage == Stage.DUE) return "Due now"
    val left = listOfNotNull(d.daysLeft?.let(::days), d.kmLeft?.let(::formatKm))
    return "In " + left.joinToString(" or ")
}

private fun days(n: Long): String = when {
    n == 1L -> "1 day"
    n < 60 -> "$n days"
    else -> "${n / 30} months"
}

/** Notify once when a reminder comes near, once when due, then weekly until it is done. */
fun shouldNotify(r: Reminder, stage: Stage, today: LocalDate): Boolean = when {
    stage == Stage.OK -> false
    stage > r.notifiedStage -> true
    stage == Stage.DUE -> r.notifiedOn == null || r.notifiedOn.plusDays(7) <= today
    else -> false
}

/** Restarts the reminder after the work was done. */
fun complete(r: Reminder, date: LocalDate, odo: Int): Reminder {
    val expiry = r.everyMonths?.let { r.lastDate.plusMonths(it.toLong()) }
    // Insurance renewed early still runs from the old expiry date, not from the payment date.
    val from = if (r.category == Category.INSURANCE && expiry != null &&
        date < expiry && date >= expiry.minusDays(60)
    ) expiry else date
    return r.copy(lastDate = from, lastOdo = odo, notifiedStage = Stage.OK, notifiedOn = null)
}

// ---- Spending ----

/** Money spent on one vehicle and category within one month. */
data class Spend(val vehicleId: Long, val category: Category, val month: YearMonth, val paise: Long)

data class Summary(
    val total: Long,
    val byVehicle: Map<Long, Long>,
    /** Largest first. */
    val byCategory: List<Pair<Category, Long>>,
    val byMonth: Map<YearMonth, Long>
)

fun summarize(spends: List<Spend>) = Summary(
    spends.sumOf { it.paise },
    spends.groupBy { it.vehicleId }.mapValues { (_, l) -> l.sumOf { it.paise } },
    spends.groupBy { it.category }.map { (k, l) -> k to l.sumOf { it.paise } }
        .filter { it.second > 0 }.sortedByDescending { it.second },
    spends.groupBy { it.month }.mapValues { (_, l) -> l.sumOf { it.paise } }
)

/** "12%", or "<1%" for something small but not nothing. */
fun percent(part: Long, whole: Long): String {
    if (part <= 0 || whole <= 0) return "0%"
    val p = (part * 100 + whole / 2) / whole
    return if (p == 0L) "<1%" else "$p%"
}

/** The next round number at or above a value, for the top of a chart: 1, 2 or 5 times a power of ten. */
fun roundUp(paise: Long): Long {
    var step = 100L
    while (true) {
        for (m in listOf(1, 2, 5)) if (step * m >= paise) return step * m
        step *= 10
    }
}

// ---- Numbers and text ----

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

fun formatDate(d: LocalDate): String = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
fun formatDay(d: LocalDate): String = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}"
fun monthName(month: Int): String = MONTHS[month - 1]
fun formatMonth(m: YearMonth): String = "${MONTHS[m.monthValue - 1]} ${m.year}"

/** Indian digit grouping: 12,34,567. */
fun group(n: Long): String {
    val s = n.toString()
    if (s.length <= 3) return s
    val head = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
    return head + "," + s.takeLast(3)
}

fun formatKm(km: Int): String = group(km.toLong()) + " km"

fun formatMoney(paise: Long): String {
    val rest = paise % 100
    return "₹" + group(paise / 100) + if (rest == 0L) "" else "." + rest.toString().padStart(2, '0')
}

/** For totals, where paise are noise. */
fun formatRupees(paise: Long): String = "₹" + group((paise + 50) / 100)

/** For charts, where space is short: ₹950, ₹12.5k, ₹1.2L. */
fun shortRupees(paise: Long): String {
    val rupees = (paise + 50) / 100
    fun cut(unit: Double) = formatOne(rupees / unit).removeSuffix(".0")
    return "₹" + when {
        rupees < 1000 -> rupees.toString()
        rupees < 99_950 -> cut(1000.0) + "k"
        else -> cut(100_000.0) + "L"
    }
}

fun formatOne(d: Double): String = BigDecimal(d).setScale(1, RoundingMode.HALF_UP).toPlainString()

/** Plain editable text: 10450 paise -> "104.5". */
fun plain(value: Long, scale: Int): String =
    BigDecimal.valueOf(value, scale).stripTrailingZeros().toPlainString()

/** Parses "1,234.5" into the smallest unit (scale 2 for paise, 3 for ml). Null if not a sensible number. */
fun parseScaled(text: String, scale: Int): Long? {
    val clean = text.replace(",", "").trim()
    if (!clean.matches(Regex("\\d{1,9}(\\.\\d*)?|\\.\\d+"))) return null
    return BigDecimal(clean.trimEnd('.')).setScale(scale, RoundingMode.HALF_UP).unscaledValue().toLong()
}

fun parseInt(text: String): Int? = text.replace(",", "").trim().toIntOrNull()?.takeIf { it in 0..9_999_999 }
