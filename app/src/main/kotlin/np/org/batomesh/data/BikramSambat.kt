package np.org.batomesh.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Offline Bikram Sambat (BS) <-> Gregorian (AD) converter for Nepal (BS 2075–2090 / AD 2018–2034).
 * Uses Nepal Standard Time (UTC+05:45).
 */
object BikramSambat {

    private val NST_OFFSET = ZoneOffset.ofHoursMinutes(5, 45)

    private val bsMonthsEn = arrayOf(
        "Baisakh", "Jestha", "Ashadh", "Shrawan", "Bhadra", "Ashwin",
        "Kartik", "Mangsir", "Poush", "Magh", "Falgun", "Chaitra"
    )

    private val bsMonthsNe = arrayOf(
        "वैशाख", "जेठ", "असार", "साउन", "भदौ", "असोज",
        "कात्तिक", "मंसिर", "पुस", "माघ", "फागुन", "चैत"
    )

    // Days per BS month from BS 2075 to BS 2090
    private val bsMonthDays: Map<Int, IntArray> = mapOf(
        2075 to intArrayOf(31, 31, 32, 31, 31, 31, 30, 29, 30, 29, 30, 30),
        2076 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 29, 30, 30),
        2077 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 30, 29, 31),
        2078 to intArrayOf(31, 31, 31, 32, 31, 31, 30, 29, 30, 29, 30, 30),
        2079 to intArrayOf(31, 31, 32, 31, 31, 31, 30, 29, 30, 29, 30, 30),
        2080 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 29, 30, 30),
        2081 to intArrayOf(31, 31, 32, 32, 31, 30, 30, 30, 29, 30, 30, 30),
        2082 to intArrayOf(31, 31, 32, 31, 31, 31, 30, 29, 30, 29, 30, 30),
        2083 to intArrayOf(31, 31, 32, 31, 31, 31, 30, 29, 30, 29, 30, 30),
        2084 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 29, 30, 30),
        2085 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 30, 29, 31),
        2086 to intArrayOf(31, 31, 31, 32, 31, 31, 30, 29, 30, 29, 30, 30),
        2087 to intArrayOf(31, 31, 32, 31, 31, 31, 30, 29, 30, 29, 30, 30),
        2088 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 29, 30, 30),
        2089 to intArrayOf(31, 32, 31, 32, 31, 30, 30, 30, 29, 30, 29, 31),
        2090 to intArrayOf(31, 31, 31, 32, 31, 31, 30, 29, 30, 29, 30, 30)
    )

    // Reference anchor: 2075-01-01 BS == 2018-04-14 AD
    private val ANCHOR_AD = LocalDate.of(2018, 4, 14)

    data class BsDate(val year: Int, val month: Int, val day: Int)

    fun adToBs(adDate: LocalDate): BsDate {
        var remainingDays = java.time.temporal.ChronoUnit.DAYS.between(ANCHOR_AD, adDate).toInt()
        if (remainingDays < 0) return BsDate(2075, 1, 1)
        var bsYear = 2075
        while (bsYear <= 2090) {
            val months = bsMonthDays[bsYear] ?: break
            for (m in 0 until 12) {
                val dim = months[m]
                if (remainingDays < dim) {
                    return BsDate(bsYear, m + 1, remainingDays + 1)
                }
                remainingDays -= dim
            }
            bsYear++
        }
        return BsDate(2090, 12, 30)
    }

    fun formatDualTimestamp(epochSec: Long, isNepali: Boolean): String {
        val odt = Instant.ofEpochSecond(epochSec).atOffset(NST_OFFSET)
        val bs = adToBs(odt.toLocalDate())
        val timeStr = odt.format(DateTimeFormatter.ofPattern("HH:mm"))
        val adStr = odt.format(DateTimeFormatter.ofPattern("MMM d"))
        val monthName = if (isNepali) bsMonthsNe[bs.month - 1] else bsMonthsEn[bs.month - 1]
        return if (isNepali) {
            "${bs.year} $monthName ${bs.day} ($adStr) • $timeStr NST"
        } else {
            "${bs.year} $monthName ${bs.day} BS ($adStr) • $timeStr NST"
        }
    }
}
