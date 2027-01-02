package net.antibs.client.data

/**
 * Source rectangles in the three approved artwork sheets. Keep the source
 * PNGs intact: all eleven built-ins have their own design, and user-added
 * dates reuse the violet/gold decoration with their actual title rendered
 * by Compose rather than displaying a fixed placeholder.
 */
data class HolidayArt(
    val sheet: Int, val sheetWidth: Int, val sheetHeight: Int,
    val top: Int, val bottom: Int, val headline: String,
) {
    val height: Int get() = bottom - top
    val aspectRatio: Float get() = sheetWidth.toFloat() / height
}

object HolidayArtwork {
    private val first = mapOf(
        "ny" to HolidayArt(1,1086,1448,177,414,"С Новым годом!"),
        "xmas" to HolidayArt(1,1086,1448,445,706,"С Рождеством!"),
        "defender" to HolidayArt(1,1086,1448,737,984,"С Днём защитника Отечества!"),
        "womens" to HolidayArt(1,1086,1448,1051,1290,"С 8 Марта!"),
    )
    private val second = mapOf(
        "victory" to HolidayArt(2,1086,1448,139,407,"С Днём Победы!"),
        "russia" to HolidayArt(2,1086,1448,450,717,"С Днём России!"),
        "unity" to HolidayArt(2,1086,1448,758,1031,"С Днём народного единства!"),
        "eid_fitr" to HolidayArt(2,1086,1448,1069,1342,"Ураза-байрам!"),
    )
    private val third = mapOf(
        "eid_adha" to HolidayArt(3,1199,1312,137,355,"Курбан-байрам!"),
        "mawlid" to HolidayArt(3,1199,1312,396,640,"Маулид ан-Наби"),
        "ashura" to HolidayArt(3,1199,1312,693,939,"День Ашура"),
    )
    val custom = HolidayArt(3,1199,1312,993,1206,"Ваш праздник")
    val builtin = first + second + third

    fun artFor(holiday: Holiday): HolidayArt =
        if (holiday.custom) custom else builtin[holiday.id] ?: custom

    fun headline(holiday: Holiday): String =
        if (holiday.custom || holiday.id !in builtin) holiday.name else artFor(holiday).headline

    /** Label color and arbitrary custom titles need native text instead of baked lettering. */
    fun useNativeTitle(holiday: Holiday, labelColor: Long): Boolean =
        holiday.custom || holiday.id !in builtin || labelColor != 0L

    /**
     * Artwork fills the phone width by default, but stays compact and scales
     * down naturally on narrow screens. Larger font preference grows the
     * whole artwork only while preserving its original aspect ratio.
     */
    fun widthFraction(labelSize: Int): Float =
        (0.96f * labelSize.coerceIn(60,200) / 100f).coerceIn(0.58f,1f)
}
