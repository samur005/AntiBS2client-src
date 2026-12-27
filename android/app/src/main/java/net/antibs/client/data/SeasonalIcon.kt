package net.antibs.client.data

import java.time.LocalDate

/** Stable keys shared by the manifest aliases and the calendar. No Android dependency. */
object SeasonalIcon {
    const val DEFAULT = "Default"
    val holidayKeys = mapOf(
        "ny" to "NewYear", "xmas" to "Christmas", "defender" to "Defender",
        "womens" to "Womens", "victory" to "Victory", "russia" to "Russia",
        "unity" to "Unity", "eid_fitr" to "EidFitr", "eid_adha" to "EidAdha",
        "mawlid" to "Mawlid", "ashura" to "Ashura",
    )
    val keys = listOf(DEFAULT) + holidayKeys.values + "Custom"

    fun select(date: LocalDate, mode: String, custom: List<CustomHoliday> = emptyList()): String {
        if (mode == "off") return DEFAULT
        // New Year stays on the launcher for the whole season, including 7–8 January.
        if (NewYearSeason.active(date, mode)) return holidayKeys.getValue("ny")
        val holiday = if (mode == "auto") HolidayCalendar.current(date, custom) else HolidayCalendar.byId(mode, custom)
        return holiday?.let { holidayKeys[it.id] ?: if (it.custom) "Custom" else DEFAULT } ?: DEFAULT
    }

    /** Desired state is exactly one visible launcher entry. Default-state resolution is performed by Android. */
    fun changes(selected: String, enabled: Set<String>): List<Pair<String, Boolean>> {
        val wanted = selected.takeIf { it in keys } ?: DEFAULT
        return buildList {
            if (wanted !in enabled) add(wanted to true) // enable the replacement before disabling the old one
            keys.filter { it != wanted && it in enabled }.forEach { add(it to false) }
        }
    }
}
