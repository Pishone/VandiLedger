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
        assertEquals(250L, paisePerKm(50000, 1000, 1200))
        assertNull(paisePerKm(50000, 1000, 1050))
    }

    @Test fun anyTwoFuelValuesGiveTheThird() {
        assertEquals(10417L, FuelValues(50000, 4800, null).without(FuelField.PRICE))
        assertEquals(4785L, FuelValues(50000, null, 10450).without(FuelField.LITRES))
        assertEquals(50160L, FuelValues(null, 4800, 10450).without(FuelField.AMOUNT))
        assertNull(FuelValues(50000, 0, null).without(FuelField.PRICE))
        assertNull(FuelValues(50000, null, null).without(FuelField.PRICE))
    }

    @Test fun fuelFieldToFill() {
        val none = emptySet<FuelField>()
        // Nothing to fill until two are typed, then the one left empty.
        assertNull(fieldToFill(FuelField.AMOUNT, null, setOf(FuelField.LITRES, FuelField.PRICE)))
        assertEquals(FuelField.LITRES, fieldToFill(FuelField.PRICE, null, setOf(FuelField.LITRES)))
        // Typing on keeps the same one filled.
        assertEquals(FuelField.LITRES, fieldToFill(FuelField.AMOUNT, FuelField.LITRES, none))
        // Typing over the filled one moves on to another.
        assertEquals(FuelField.PRICE, fieldToFill(FuelField.LITRES, FuelField.LITRES, none))
        assertEquals(FuelField.LITRES, fieldToFill(FuelField.PRICE, FuelField.PRICE, none))
        assertEquals(FuelField.PRICE, fieldToFill(FuelField.AMOUNT, FuelField.AMOUNT, none))
    }

    @Test fun spendingTotals() {
        val jan = YearMonth.of(2026, 1)
        val s = summarize(listOf(
            Spend(1, Category.FUEL, jan, 50000), Spend(2, Category.PUC, jan, 10000),
            Spend(1, Category.SERVICE, jan.plusMonths(1), 90000), Spend(1, Category.FASTAG, jan, 0)))
        assertEquals(150000, s.total)
        assertEquals(mapOf(1L to 140000L, 2L to 10000L), s.byVehicle)
        assertEquals(listOf(Category.SERVICE to 90000L, Category.FUEL to 50000L, Category.PUC to 10000L), s.byCategory)
        assertEquals(mapOf(jan to 60000L, jan.plusMonths(1) to 90000L), s.byMonth)
        assertEquals("33%", percent(50000, 150000)); assertEquals("<1%", percent(1, 150000)); assertEquals("0%", percent(0, 0))
        assertEquals(listOf(100L, 20000L, 500000L, 500000L), listOf(0L, 10001L, 200001L, 500000L).map(::roundUp))
    }

    @Test fun intervalUsed() {
        val r = reminder(6, 5000) // 181 days from 1 January
        val byKm = due(r, d("2026-01-01"), Reading(d("2026-01-01"), 3500), null)
        assertEquals(0.5f, used(r, byKm), 0.001f)
        assertEquals(1f, used(r, due(r, d("2026-12-01"), Reading(d("2026-12-01"), 1000), null)), 0.001f)
        assertEquals(0f, used(r, due(r, d("2025-12-01"), Reading(d("2026-01-01"), 900), null)), 0.001f)
    }

    @Test fun dueItemsAreSortedAndWorded() {
        val today = d("2026-06-20")
        val v = bike.copy(odo = 5900, odoDate = today)
        val list = listOf(reminder(12, null), reminder(6, 5000).copy(id = 2), reminder(null, 4500).copy(id = 3))
        val items = dueItems(listOf(v), list, today) { pace(listOf(Reading(it.odoDate, it.odo))) }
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
        assertEquals(listOf("₹950", "₹12.5k", "₹20k", "₹1L", "₹1.2L"),
            listOf(95000L, 1250000L, 2000000L, 9999900L, 12000000L).map(::shortRupees))
        assertEquals(123450L, parseScaled("1,234.5", 2))
        assertEquals(4567L, parseScaled("4.567", 3))
        assertEquals(500L, parseScaled("5.", 2))
        assertNull(parseScaled("", 2)); assertNull(parseScaled("-5", 2)); assertNull(parseScaled("1.2.3", 2))
        assertEquals("104.5", plain(10450, 2)); assertEquals("100", plain(10000, 2))
        assertNull(parseInt("-1")); assertEquals(24310, parseInt("24,310"))
    }
}
