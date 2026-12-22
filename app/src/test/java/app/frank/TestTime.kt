package app.frank

import java.time.LocalDate
import java.time.ZoneId

/** Local-noon ISO for "today" in [zone]: stable when a test crosses midnight. */
fun todayNoonIso(zone: ZoneId = ZoneId.systemDefault()): String =
    LocalDate.now(zone).atTime(12, 0).atZone(zone).toInstant().toString()
