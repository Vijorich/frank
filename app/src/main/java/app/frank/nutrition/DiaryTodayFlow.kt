package app.frank.nutrition

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/** Calendar-day [StateFlow] in the repo zone's current diary timezone: rolls over at
 *  local midnight AND re-emits when the configured timezone changes (set_timezone is a
 *  first-class coach tool). Without the settings merge, a timezone change would leave
 *  "today" — and everything derived from it — computed in the OLD zone for up to 24
 *  hours. */
fun NutritionRepository.todayFlow(scope: CoroutineScope): StateFlow<String> =
    merge(
        flow {
            while (true) {
                val zone = zone()
                val now = ZonedDateTime.now(zone)
                val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
                delay(Duration.between(Instant.now(), nextMidnight).toMillis().coerceAtLeast(1_000))
                emit(Unit)
            }
        },
        settings.map { },
    ).map { todayInTz(zone()) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), todayInTz(zone()))
