package io.github.kdroidfilter.seforimapp.features.home.widgets.luach

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class MissedLimudimTest {
    private val today = LocalDate.parse("2026-12-30")

    private fun missed(
        today: LocalDate,
        limud: Limud,
        vararg marked: Pair<LocalDate, Boolean>,
    ) = missedLimudim(today, inIsrael = true, setOf(limud), mapOf(limud.id to marked.toMap())).map { it.day }

    @Test
    fun `the days since the first tick are owed, neither learned nor skipped, today aside`() {
        assertEquals(
            listOf(today.minusDays(4), today.minusDays(1)),
            missed(today, Limud.BAVLI, today.minusDays(5) to true, today.minusDays(3) to true, today.minusDays(2) to false),
        )
    }

    @Test
    fun `a limud never ticked is owed nothing`() = assertEquals(emptyList(), missed(today, Limud.BAVLI))

    @Test
    fun `no more than a month is owed`() = assertEquals(30, missed(today, Limud.MISHNAH, today.minusYears(1) to true).size)

    @Test
    fun `Avos is owed by its Shabbos only`() {
        // Wednesday; the first Shabbos ticked, the two after it left
        val summer = LocalDate.parse("2027-06-30")
        assertEquals(
            listOf(LocalDate.parse("2027-06-19"), LocalDate.parse("2027-06-26")),
            missed(summer, Limud.PIRKEI_AVOS, LocalDate.parse("2027-06-12") to true),
        )
        assertEquals(LocalDate.parse("2027-07-03"), Limud.PIRKEI_AVOS.dayOf(summer))
    }

    @Test
    fun `the parsha is not ticked here`() = assertEquals(emptyList(), missed(today, Limud.PARSHA, today.minusDays(9) to true))
}
