package io.github.pishone.vandiledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

const val WARN_DAYS = 15L
const val WARN_KM = 300
private const val MIN_KM_FOR_COST = 100

// ---- Odometer ----

data class Reading(val date: LocalDate, val odo: Int)

fun readings(v: Vehicle, entries: List<Entry>): List<Reading> =
    entries.mapNotNull { e -> e.odo?.let { Reading(e.date, it) } } + Reading(v.odoDate, v.odo)

/** The highest reading; on a tie, the most recent one. */
fun currentOdo(v: Vehicle, entries: List<Entry>): Reading =
    readings(v, entries).maxWith(compareBy({ it.odo }, { it.date }))

/** Average daily distance over the last six months of readings, or null if there is too little to go on. */
fun kmPerDay(readings: List<Reading>): Double? {
    val last = readings.maxWithOrNull(compareBy({ it.odo }, { it.date })) ?: return null
    val first = readings
        .filter { it.date >= last.date.minusDays(180) && it.date <= last.date }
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
fun paisePerKm(v: Vehicle, entries: List<Entry>): Long? {
    val from = minOf(v.startOdo, entries.mapNotNull { it.odo }.minOrNull() ?: v.startOdo)
    val km = currentOdo(v, entries).odo - from
    return if (km < MIN_KM_FOR_COST) null else entries.sumOf { it.paise } / km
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
fun dueItems(s: Snapshot, today: LocalDate): List<DueItem> = s.vehicles.flatMap { v ->
    val own = s.entries.filter { it.vehicleId == v.id }
    val now = currentOdo(v, own)
    val perDay = kmPerDay(readings(v, own))
    s.reminders.filter { it.vehicleId == v.id }.map { DueItem(v, it, due(it, today, now, perDay)) }
}.sortedWith(compareByDescending<DueItem> { it.due.stage }.thenBy { it.due.expected ?: LocalDate.MAX })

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

// ---- Monthly summary ----

data class MonthSummary(
    val total: Long,
    val byVehicle: List<Pair<Long, Long>>,
    val byCategory: List<Pair<Category, Long>>
)

fun monthSummary(entries: List<Entry>, month: YearMonth): MonthSummary {
    val inMonth = entries.filter { YearMonth.from(it.date) == month }
    return MonthSummary(
        inMonth.sumOf { it.paise },
        inMonth.groupBy { it.vehicleId }.map { (k, l) -> k to l.sumOf { it.paise } }.sortedByDescending { it.second },
        inMonth.groupBy { it.category }.map { (k, l) -> k to l.sumOf { it.paise } }.sortedByDescending { it.second }
    )
}

// ---- Numbers and text ----

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

fun formatDate(d: LocalDate): String = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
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
