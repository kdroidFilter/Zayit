package io.github.kdroidfilter.seforimapp.core.limud

import io.github.kdroidfilter.seforimapp.db.UserSettingsDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The days done of each daily limud, by its id, in the local user DB; [revision] bumps on every write. */
class LimudStore(
    database: UserSettingsDb,
) {
    private val queries = database.limudDaysQueries

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /** The days marked of each limud: true for one learned, false for one skipped. */
    suspend fun days(): Map<String, Map<LocalDate, Boolean>> =
        withContext(Dispatchers.IO) {
            queries
                .selectAll()
                .executeAsList()
                .groupBy { it.limud }
                .mapValues { (_, rows) -> rows.associate { LocalDate.parse(it.day) to it.learned } }
        }

    suspend fun setLearned(
        limud: String,
        day: LocalDate,
        learned: Boolean,
    ): Unit =
        withContext(Dispatchers.IO) {
            if (learned) {
                queries.mark(limud, day.toString(), true, System.currentTimeMillis())
            } else {
                queries.unmark(limud, day.toString())
            }
            _revision.update { it + 1 }
        }

    /** Leaves [days] (limud id to day) behind: not learned, and no longer to be caught up on. */
    suspend fun skip(days: List<Pair<String, LocalDate>>): Unit =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            queries.transaction { days.forEach { (limud, day) -> queries.mark(limud, day.toString(), false, now) } }
            _revision.update { it + 1 }
        }
}
