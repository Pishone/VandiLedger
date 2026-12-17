package io.github.pishone.vandiledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BackupTest {
    private val day = LocalDate.parse("2026-03-04")
    private val data = Snapshot(
        listOf(
            Vehicle(1, VehicleType.BIKE, "வண்டி \"A\"", "TN 01 AB 1234", day, 10, 20, day),
            Vehicle(2, VehicleType.CAR, "Car", "", null, 0, 0, day)),
        listOf(
            Entry(1, 1, day, Category.FUEL, 50050, 120, 4567, true, false, "a, b\nc"),
            Entry(2, 2, day, Category.FASTAG, 50000, null, null, false, false, "=1+1")),
        listOf(
            Reminder(1, 1, "Service", Category.SERVICE, 6, 5000, day, 100),
            Reminder(2, 2, "PUC", Category.PUC, 12, null, day, 0)))

    @Test fun roundTrip() = assertEquals(data, Backup.decode(Backup.encode(data, "now")))

    @Test fun emptyRoundTrip() {
        val none = Snapshot(emptyList(), emptyList(), emptyList())
        assertEquals(none, Backup.decode(Backup.encode(none, "now")))
    }

    @Test fun refusesBadFiles() {
        val good = Backup.encode(data, "now")
        val bad = listOf(
            "", "hello", "{}", "[]", good.dropLast(40),
            good.replace("\"app\": \"VandiLedger\"", "\"app\": \"Other\""),
            good.replace("\"format\": 1", "\"format\": 2"),
            good.replace("FASTAG", "NOPE"),
            good.replace("2026-03-04", "2026-13-04"),
            good.replace("\"vehicleId\": 2", "\"vehicleId\": 9"))
        for (b in bad) {
            assertNotEquals(good, b)
            assertThrows(BadBackup::class.java) { Backup.decode(b) }
        }
    }

    @Test fun csvIsEscaped() {
        val lines = Backup.csv(data)
        assertTrue(lines.startsWith("\uFEFFDate,Vehicle"))
        assertTrue(lines.contains("2026-03-04,\"வண்டி \"\"A\"\"\",Bike,Fuel,500.5,120,4.567,Yes,\"a, b\nc\"\r\n"))
        assertTrue(lines.contains(",FASTag,500,,,,'=1+1\r\n"))
    }
}
