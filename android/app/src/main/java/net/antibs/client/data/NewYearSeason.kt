package net.antibs.client.data

import java.time.LocalDate

/** Local calendar dates; both ends are included, even across a year boundary. */
object NewYearSeason {
    fun contains(date: LocalDate): Boolean =
        (date.monthValue == 12 && date.dayOfMonth >= 15) ||
            (date.monthValue == 1 && date.dayOfMonth <= 15)

    fun active(date: LocalDate, mode: String): Boolean =
        mode == "ny" || (mode == "auto" && contains(date))
}
