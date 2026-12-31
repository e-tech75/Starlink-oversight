package no.oversight.starlink.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** Datoregningen er vår egen, siden iOS ikke har java.time. Her sammenlignes den med fasiten. */
class DayTest {
    @Test fun `samme svar som java`() {
        for (zone in listOf("Europe/Oslo", "UTC", "America/New_York", "Asia/Kolkata").map(ZoneId::of)) {
            var d = LocalDate.of(1999, 12, 25)
            while (d.year < 2033) {
                val day = Day.parse(d.toString())
                assertEquals(d.toString(), day.toString())
                assertEquals(d.toEpochDay(), day.nr)
                assertEquals(d.dayOfMonth to d.monthValue, day.dayOfMonth to day.month)
                assertEquals(d.atStartOfDay(zone).toInstant().toEpochMilli(), day.startMs(zone), "$d $zone")
                val t = day.startMs(zone) + 5 * 3_600_000L
                val z = Instant.ofEpochMilli(t).atZone(zone)
                assertEquals(z.toLocalDate().toString() to z.hour, Day.of(t, zone).toString() to Day.hour(t, zone))
                d = d.plusDays(1)
            }
        }
    }
}
