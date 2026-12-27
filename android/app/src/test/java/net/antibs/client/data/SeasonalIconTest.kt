package net.antibs.client.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SeasonalIconTest {
    @Test fun seasonCalendarAndManualSelection() {
        val d = LocalDate.of(2026, 12, 14)
        assertEquals("Default", SeasonalIcon.select(d, "auto"))
        for (day in 15..31) assertEquals("NewYear", SeasonalIcon.select(LocalDate.of(2026, 12, day), "auto"))
        for (day in 1..15) assertEquals("NewYear", SeasonalIcon.select(LocalDate.of(2027, 1, day), "auto"))
        assertEquals("Default", SeasonalIcon.select(LocalDate.of(2027, 1, 16), "auto"))
        assertEquals("Christmas", SeasonalIcon.select(d, "xmas"))
        assertEquals("NewYear", SeasonalIcon.select(d, "ny"))
        assertEquals("Default", SeasonalIcon.select(d.plusDays(2), "off"))
        assertEquals("Default", SeasonalIcon.select(d, "invalid"))
        assertEquals("Womens", SeasonalIcon.select(LocalDate.of(2027, 3, 8), "auto"))
        assertEquals("Victory", SeasonalIcon.select(LocalDate.of(2027, 5, 9), "auto"))
        for ((id, key) in SeasonalIcon.holidayKeys) assertEquals(key, SeasonalIcon.select(d, id))
        assertEquals("Custom", SeasonalIcon.select(d, "myday", listOf(CustomHoliday("myday", "Test", "⭐", 12, 14))))
    }

    @Test fun exactOneLauncherAndSafeOrder() {
        for (wanted in SeasonalIcon.keys) {
            for (old in listOf(emptySet(), setOf("Default"), setOf("NewYear"), SeasonalIcon.keys.toSet())) {
                val changes = SeasonalIcon.changes(wanted, old)
                val active = old.toMutableSet()
                for ((key, enable) in changes) {
                    if (enable) active.add(key) else active.remove(key)
                    assertTrue(active.isNotEmpty())
                }
                assertEquals(setOf(wanted), active)
                assertTrue(SeasonalIcon.changes(wanted, active).isEmpty())
            }
        }
        assertEquals(listOf("Default" to true, "NewYear" to false), SeasonalIcon.changes("unknown", setOf("NewYear")))
    }
}
