package io.github.kdroidfilter.seforimapp.core.limud

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.kdroidfilter.seforimapp.db.UserSettingsDb
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class LimudStoreTest {
    private val monday = LocalDate.parse("2026-12-28")

    @Test
    fun `days are learned, unticked and skipped each limud apart`() =
        runBlocking {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also(UserSettingsDb.Schema::create)
            val store = LimudStore(UserSettingsDb(driver))
            store.setLearned("bavli", monday, true)
            store.setLearned("mishnah", monday, true)
            store.setLearned("mishnah", monday, false)
            store.skip(listOf("bavli" to monday.plusDays(1)))
            assertEquals(mapOf("bavli" to mapOf(monday to true, monday.plusDays(1) to false)), store.days())
        }
}
