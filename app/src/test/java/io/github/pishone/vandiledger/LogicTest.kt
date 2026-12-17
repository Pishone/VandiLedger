package io.github.pishone.vandiledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

private fun d(s: String) = LocalDate.parse(s)
private var nextId = 1L
private fun fuel(date: String, odo: Int?, litres: Double?, full: Boolean = true, missed: Boolean = false) =
    Entry(nextId++, 1, d(date), Category.FUEL, 50000, odo, litres?.let { (it * 1000).toLong() }, full, missed, "")

private val bike = Vehicle(1, VehicleType.BIKE, "Bike", "", null, 1000, 1000, d("2026-01-01"))
private fun reminder(months: Int?, km: Int?, cat: Category = Category.SERVICE) =
    Reminder(1, 1, "R", cat, months, km, d("2026-01-01"), 1000)

class LogicTest {
    @Test fun mileageNeedsTwoFullTanks() {
        assertTrue(mileage(listOf(fuel("2026-01-01", 1000, 10.0))).isEmpty())
        val m = mileage(listOf(fuel("2026-01-10", 1450, 10.0), fuel("2026-01-01", 1000, 8.0)))
        assertEquals(45.0, m.single().kmpl, 0.001)
    }

    @Test fun partialFillsCountTowardsNextFullTank() {
        val m = mileage(listOf(
            fuel("2026-01-01", 1000, 8.0),
            fuel("2026-01-05", 1200, 4.0, full = false),
            fuel("2026-01-10", 1500, 6.0)))
        assertEquals(500, m.single().km)
        assertEquals(50.0, m.single().kmpl, 0.001)
    }

    @Test fun fullTankWithoutOdometerStillCountsItsFuel() {
        val m = mileage(listOf(
            fuel("2026-01-01", 1000, 8.0), fuel("2026-01-05", null, 5.0), fuel("2026-01-10", 1500, 5.0)))
        assertEquals(50.0, m.single().kmpl, 0.001)
    }

    @Test fun missedFillRestartsFromThatTank() {
        val m = mileage(listOf(
            fuel("2026-01-01", 1000, 8.0),
            fuel("2026-01-10", 2000, 8.0, missed = true),
            fuel("2026-01-20", 2400, 10.0)))
        assertEquals(400, m.single().km)
        assertEquals(40.0, m.single().kmpl, 0.001)
    }

    @Test fun fillWithoutLitresBreaksTheChain() {
        val m = mileage(listOf(
            fuel("2026-01-01", 1000, 8.0),
            fuel("2026-01-05", 1300, null, full = false),
            fuel("2026-01-10", 1500, 6.0),
            fuel("2026-01-15", 1800, 6.0)))
        assertEquals(300, m.single().km)
        assertEquals(6000, m.single().ml)
    }

    @Test fun averageIsWeightedByDistance() {
        assertEquals(42.5, averageKmpl(listOf(Mileage(1, 400, 10000), Mileage(2, 450, 10000)))!!, 0.001)
        assertNull(averageKmpl(emptyList()))
    }

    @Test fun reminderUsesWhicheverComesFirst() {
        val r = reminder(6, 5000)
        val byDate = due(r, d("2026-07-01"), Reading(d("2026-07-01"), 2000), null)
        assertEquals(Stage.DUE, byDate.stage)
        val byKm = due(r, d("2026-03-01"), Reading(d("2026-03-01"), 6000), null)
        assertEquals(Stage.DUE, byKm.stage)
        assertEquals(Stage.OK, due(r, d("2026-03-01"), Reading(d("2026-03-01"), 2000), null).stage)
    }

    @Test fun reminderWarnsBeforehand() {
        val r = reminder(6, 5000)
        assertEquals(Stage.SOON, due(r, d("2026-06-16"), Reading(d("2026-06-16"), 2000), null).stage)
        assertEquals(Stage.OK, due(r, d("2026-06-15"), Reading(d("2026-06-15"), 2000), null).stage)
        assertEquals(Stage.SOON, due(r, d("2026-03-01"), Reading(d("2026-03-01"), 5700), null).stage)
    }

    @Test fun reminderWarnsOnEstimatedDistance() {
        // 1000 km left at 50 km/day from 1 March: reached on 21 March.
        val r = reminder(null, 5000)
        val now = Reading(d("2026-03-01"), 5000)
        assertEquals(d("2026-03-21"), due(r, d("2026-03-01"), now, 50.0).expected)
        assertEquals(Stage.OK, due(r, d("2026-03-05"), now, 50.0).stage)
        assertEquals(Stage.SOON, due(r, d("2026-03-06"), now, 50.0).stage)
        // An estimate alone never claims it is due.
        assertEquals(Stage.SOON, due(r, d("2026-05-01"), now, 50.0).stage)
    }

    @Test fun monthEndIntervalsStayValid() {
        val r = reminder(1, null).copy(lastDate = d("2026-01-31"))
        assertEquals(d("2026-02-28"), due(r, d("2026-02-01"), Reading(d("2026-02-01"), 1000), null).date)
    }

    @Test fun notifiesOncePerStageThenWeekly() {
        val r = reminder(6, null)
        val t = d("2026-06-20")
        assertFalse(shouldNotify(r, Stage.OK, t))
        assertTrue(shouldNotify(r, Stage.SOON, t))
        val soon = r.copy(notifiedStage = Stage.SOON, notifiedOn = t)
        assertFalse(shouldNotify(soon, Stage.SOON, t.plusDays(9)))
        assertTrue(shouldNotify(soon, Stage.DUE, t.plusDays(11)))
        val due = r.copy(notifiedStage = Stage.DUE, notifiedOn = t)
        assertFalse(shouldNotify(due, Stage.DUE, t.plusDays(6)))
        assertTrue(shouldNotify(due, Stage.DUE, t.plusDays(7)))
    }

    @Test fun earlyInsuranceRenewalKeepsExpiryDate() {
        val ins = reminder(12, null, Category.INSURANCE)
        assertEquals(d("2027-01-01"), complete(ins, d("2026-12-20"), 5000).lastDate)
        assertEquals(d("2027-01-09"), complete(ins, d("2027-01-09"), 5000).lastDate)
        assertEquals(d("2026-12-20"), complete(reminder(12, null), d("2026-12-20"), 5000).lastDate)
    }

    @Test fun dailyDistance() {
        assertEquals(20.0, kmPerDay(listOf(Reading(d("2026-01-01"), 1000), Reading(d("2026-01-31"), 1600)))!!, 0.001)
        assertNull(kmPerDay(listOf(Reading(d("2026-01-01"), 1000), Reading(d("2026-01-05"), 1600))))
    }

    @Test fun odometerConflicts() {
        val known = listOf(Reading(d("2026-01-01"), 1000), Reading(d("2026-02-01"), 2000))
        assertNull(odoConflict(d("2026-01-15"), 1500, known))
        assertNotNull(odoConflict(d("2026-01-15"), 900, known))
        assertNotNull(odoConflict(d("2026-01-15"), 2500, known))
        assertNull(odoConflict(d("2026-03-01"), 2500, known))
    }

    @Test fun costPerKm() {
        val e = fuel("2026-02-01", 1200, 5.0) // Rs 500 over 200 km
        assertEquals(250L, paisePerKm(bike, listOf(e)))
        assertNull(paisePerKm(bike, listOf(e.copy(odo = 1050))))
    }

    @Test fun monthTotals() {
        val a = fuel("2026-01-31", 1, 1.0)
        val b = a.copy(id = 90, vehicleId = 2, category = Category.PUC, paise = 10000)
        val c = a.copy(id = 91, date = d("2026-02-01"))
        val s = monthSummary(listOf(a, b, c), YearMonth.of(2026, 1))
        assertEquals(60000, s.total)
        assertEquals(listOf(1L to 50000L, 2L to 10000L), s.byVehicle)
        assertEquals(listOf(Category.FUEL to 50000L, Category.PUC to 10000L), s.byCategory)
    }

    @Test fun dueItemsAreSortedAndWorded() {
        val today = d("2026-06-20")
        val v = bike.copy(odo = 5900, odoDate = today)
        val list = listOf(reminder(12, null), reminder(6, 5000).copy(id = 2), reminder(null, 4500).copy(id = 3))
        val items = dueItems(Snapshot(listOf(v), emptyList(), list), today)
        assertEquals(listOf(3L, 2L, 1L), items.map { it.reminder.id })
        assertEquals(listOf("Overdue by 400 km", "In 11 days or 100 km", "In 6 months"), items.map { dueText(it.due) })
        assertEquals("Due now", dueText(due(reminder(6, null), d("2026-07-01"), Reading(today, 1), null)))
    }

    @Test fun numbers() {
        assertEquals("12,34,567", group(1234567))
        assertEquals("1,00,000", group(100000))
        assertEquals("999", group(999))
        assertEquals("₹1,250.05", formatMoney(125005))
        assertEquals("₹1,250", formatMoney(125000))
        assertEquals(123450L, parseScaled("1,234.5", 2))
        assertEquals(4567L, parseScaled("4.567", 3))
        assertEquals(500L, parseScaled("5.", 2))
        assertNull(parseScaled("", 2)); assertNull(parseScaled("-5", 2)); assertNull(parseScaled("1.2.3", 2))
        assertEquals("104.5", plain(10450, 2)); assertEquals("100", plain(10000, 2))
        assertNull(parseInt("-1")); assertEquals(24310, parseInt("24,310"))
    }
}
