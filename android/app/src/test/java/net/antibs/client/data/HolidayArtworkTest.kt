package net.antibs.client.data

import org.junit.Assert.*
import org.junit.Test

class HolidayArtworkTest {
    @Test fun allBuiltInHolidaysHaveExactlyOneUniqueArtwork() {
        val ids = HolidayCalendar.builtins().map { it.id }.toSet()
        assertEquals(11,ids.size)
        assertEquals(ids,HolidayArtwork.builtin.keys)
        assertEquals(11,HolidayArtwork.builtin.values.map { Triple(it.sheet,it.top,it.bottom) }.toSet().size)
        for (h in HolidayCalendar.builtins()) {
            val a=HolidayArtwork.artFor(h)
            assertFalse(h.id, HolidayArtwork.useNativeTitle(h,0L))
            assertTrue(a.headline.isNotBlank())
            assertTrue(a.top>=0 && a.bottom<=a.sheetHeight && a.height>0)
            assertTrue("horizontal banner ${h.id}",a.aspectRatio in 3.8f..6.5f)
        }
    }
    @Test fun slicesAreDisjointWithinEachSheet() {
        val all = HolidayArtwork.builtin.values + HolidayArtwork.custom
        for (group in all.groupBy { it.sheet }.values) {
            val sorted=group.sortedBy { it.top }
            assertTrue(sorted.zipWithNext().all { (a,b)->a.bottom<b.top })
        }
    }
    @Test fun customUsesOwnTitleAndColourOverrideIsNative() {
        val h=Holiday("custom-abc","Мой день","🎉",custom=true)
        assertEquals(HolidayArtwork.custom,HolidayArtwork.artFor(h))
        assertEquals("Мой день",HolidayArtwork.headline(h))
        assertTrue(HolidayArtwork.useNativeTitle(h,0L))
        val ny=HolidayCalendar.byId("ny")!!
        assertEquals("С Новым годом!",HolidayArtwork.headline(ny))
        assertTrue(HolidayArtwork.useNativeTitle(ny,0xFF00AACC))
    }
    @Test fun sizeRemainsSafeAndRespectsPreference() {
        assertTrue(HolidayArtwork.widthFraction(60)<HolidayArtwork.widthFraction(100))
        assertEquals(1f,HolidayArtwork.widthFraction(200))
        assertEquals(.96f,HolidayArtwork.widthFraction(100))
        assertTrue(HolidayArtwork.widthFraction(0)>=.58f)
    }
}
