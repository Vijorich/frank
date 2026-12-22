package app.frank.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import kotlin.reflect.KClass

internal fun clientOf(context: Context): HealthConnectClient? =
    if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
        runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull()
    } else {
        null
    }

/** One Health Connect read with the shared failure policy: an ordinary
 *  transient failure is logged and reads as null, while cancellation and
 *  quota/service [IllegalStateException]s are rethrown so callers can back
 *  off. */
internal suspend fun <T> hcRead(failureMessage: String, block: suspend () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, failureMessage)
        null
    }

/**
 * readRecords truncates silently at pageSize (1000) — page through every
 * window so histories aren't quietly dropped once they grow past one page.
 * Null on ordinary failure, rethrown on quota/service trouble. The
 * terminal page token is null OR "" (some Health Connect builds use the
 * empty string): treating "" as a live token would re-request the first
 * page forever.
 *
 * [origin] scopes the read to one data origin (the export ledger's own
 * records); null reads every origin.
 */
internal suspend fun <T : Record> readAllRecords(
    client: HealthConnectClient,
    recordType: KClass<T>,
    timeRangeFilter: TimeRangeFilter,
    failureMessage: String,
    origin: DataOrigin? = null,
): List<T>? {
    val records = mutableListOf<T>()
    var pageToken: String? = null
    do {
        val response: ReadRecordsResponse<T> = hcRead(failureMessage) {
            client.readRecords(
                ReadRecordsRequest(
                    recordType,
                    timeRangeFilter = timeRangeFilter,
                    dataOriginFilter = origin?.let { setOf(it) } ?: emptySet(),
                    pageToken = pageToken,
                ),
            )
        } ?: return null
        records += response.records
        pageToken = response.pageToken
    } while (!pageToken.isNullOrEmpty())
    return records
}
