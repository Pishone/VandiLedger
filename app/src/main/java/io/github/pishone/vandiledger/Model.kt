package io.github.pishone.vandiledger

import java.time.LocalDate

enum class VehicleType(val label: String) {
    BIKE("Bike"), CAR("Car")
}

enum class Category(val label: String) {
    FUEL("Fuel"),
    SERVICE("Service"),
    REPAIR("Repair"),
    PUNCTURE("Puncture & tyres"),
    PUC("PUC"),
    INSURANCE("Insurance"),
    FASTAG("FASTag"),
    PARKING("Parking & toll"),
    FINE("Fine / challan"),
    ACCESSORIES("Accessories"),
    WASH("Wash"),
    TAX("Tax & registration"),
    OTHER("Other")
}

data class Vehicle(
    val id: Long,
    val type: VehicleType,
    val name: String,
    val regNo: String,
    val regDate: LocalDate?,
    /** Odometer when the vehicle was added here. */
    val startOdo: Int,
    /** Last reading typed in by hand. Entries can hold newer ones, see [currentOdo]. */
    val odo: Int,
    val odoDate: LocalDate
)

data class Entry(
    val id: Long,
    val vehicleId: Long,
    val date: LocalDate,
    val category: Category,
    val paise: Long,
    val odo: Int?,
    val ml: Long?,
    val fullTank: Boolean,
    /** An earlier fill-up was not logged, so mileage cannot be worked out across this one. */
    val missedFill: Boolean,
    val note: String
)

data class Reminder(
    val id: Long,
    val vehicleId: Long,
    val title: String,
    val category: Category,
    val everyMonths: Int?,
    val everyKm: Int?,
    val lastDate: LocalDate,
    val lastOdo: Int,
    val notifiedStage: Stage = Stage.OK,
    val notifiedOn: LocalDate? = null
)

/** Order matters: later is more urgent. */
enum class Stage { OK, SOON, DUE }

data class Snapshot(
    val vehicles: List<Vehicle>,
    val entries: List<Entry>,
    val reminders: List<Reminder>
)
