package dev.odinseye.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SeasonTest {
    @Test
    fun eachSeasonStartsOnItsDay() {
        val starts = mapOf(
            Season.SPRING to LocalDate.of(2027, 3, 20), Season.SUMMER to LocalDate.of(2027, 6, 21),
            Season.AUTUMN to LocalDate.of(2027, 9, 22), Season.WINTER to LocalDate.of(2027, 12, 21),
        )
        for ((season, start) in starts) {
            assertEquals(season, Season.of(start))
            assertEquals(Season.entries[(season.ordinal + 3) % 4], Season.of(start.minusDays(1)))
        }
        assertEquals(Season.WINTER, Season.of(LocalDate.of(2027, 1, 1)))
    }
}
