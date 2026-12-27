package net.antibs.client.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class NewYearSeasonTest {
    @Test fun everyDayAcrossBoundary() {
        val start = LocalDate.of(2026, 12, 15)
        val end = LocalDate.of(2027, 1, 15)
        var date = LocalDate.of(2026, 12, 1)
        val fx = SeasonalFx()
        while (date <= LocalDate.of(2027, 2, 28)) {
            val expected = date >= start && date <= end
            assertEquals(date.toString(), expected, NewYearSeason.active(date, "auto"))
            assertEquals(date.toString(), expected, fx.snowOn(date, "auto"))
            assertFalse(fx.garlandOn(date, "auto"))
            assertTrue(NewYearSeason.active(date, "ny"))
            assertTrue(fx.snowOn(date, "ny"))
            assertFalse(NewYearSeason.active(date, "off"))
            assertFalse(fx.snowOn(date, "off"))
            date = date.plusDays(1)
        }
    }

    @Test fun controlsAndChristmas() {
        val christmas = LocalDate.of(2027, 1, 7)
        val summer = LocalDate.of(2027, 7, 1)
        assertTrue(NewYearSeason.active(christmas, "auto"))
        assertFalse(NewYearSeason.active(christmas, "xmas"))
        assertFalse(SeasonalFx(snowMode = SnowMode.OFF).snowOn(christmas, "ny"))
        assertTrue(SeasonalFx(snowMode = SnowMode.ON).snowOn(summer, "auto"))
        assertFalse(SeasonalFx(snowMode = SnowMode.ON).snowOn(summer, "off"))
        val lights = SeasonalFx(newYearGarland = true)
        assertTrue(lights.garlandOn(christmas, "auto"))
        assertFalse(lights.garlandOn(summer, "auto"))
        assertTrue(lights.garlandOn(summer, "ny"))
        assertFalse(lights.garlandOn(christmas, "off"))
        assertFalse(lights.copy(effects = SeasonalEffectsMode.OFF).garlandOn(christmas, "ny"))
    }
}
