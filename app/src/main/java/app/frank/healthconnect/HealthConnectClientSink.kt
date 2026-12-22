package app.frank.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Volume
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

/** Batch size for binder writes; the client does not chunk insert calls. */
private const val WRITE_CHUNK = 100

/** Writes Frank's weight/water/body-fat/meals into Health Connect. Health
 *  Connect's insertRecords UPSERTS on clientRecordId whenever the incoming
 *  clientRecordVersion is higher; an equal or lower version inserts a
 *  duplicate, so every record carries a strictly increasing version from the
 *  export's ledger. Zone offsets are the diary zone's real offset at the
 *  record instant — other apps display with them, and Health Connect keeps
 *  history aggregations consistent when the user travels. */
class HealthConnectClientSink(
    private val context: Context,
    private val zoneOf: () -> ZoneId,
) : HealthConnectSink {

    private fun client(): HealthConnectClient? = clientOf(context)

    /** The diary zone's offset at the record instant — never a hard-coded
     *  UTC. */
    private fun offsetAt(timeIso: String): ZoneOffset {
        val instant = Instant.parse(timeIso)
        return zoneOf().rules.getOffset(instant)
    }

    /** Insert metadata: actively recorded by the user in Frank, carrying our
     *  deterministic client record id and its upsert version. The server
     *  assigns and keeps the real record id. */
    private fun insertMetadata(id: String, version: Long) =
        Metadata.activelyRecorded(Device(0, context.packageName, "Frank"), id, version)

    /** Shared failure policy: false on ordinary transient trouble (the next
     *  sync retries as a delta — a partial write heals without duplicates
     *  because retried versions are always higher), rethrown on quota/service
     *  [IllegalStateException] and revoked-permission [SecurityException] so
     *  the controller can back off or report. CancellationException is a
     *  sibling of IllegalStateException on the JVM and must pass through
     *  untouched. */
    private suspend fun write(failureMessage: String, block: suspend (HealthConnectClient) -> Unit): Boolean {
        val client = client() ?: return false
        return try {
            block(client)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, failureMessage)
            false
        }
    }

    override suspend fun upsertWeight(records: List<ExportWeight>): Boolean =
        write("Health Connect weight export failed") { client ->
            records.chunked(WRITE_CHUNK).forEach { chunk ->
                client.insertRecords(
                    chunk.map {
                        WeightRecord(
                            Instant.parse(it.timeIso),
                            offsetAt(it.timeIso),
                            Mass.kilograms(it.grams / 1000.0),
                            insertMetadata(it.clientRecordId, it.clientRecordVersion),
                        )
                    }
                )
            }
        }

    override suspend fun upsertWater(records: List<ExportWater>): Boolean =
        write("Health Connect water export failed") { client ->
            records.chunked(WRITE_CHUNK).forEach { chunk ->
                client.insertRecords(
                    chunk.map {
                        HydrationRecord(
                            Instant.parse(it.timeIso),
                            offsetAt(it.timeIso),
                            Instant.parse(it.timeIso),
                            offsetAt(it.timeIso),
                            Volume.milliliters(it.ml.toDouble()),
                            insertMetadata(it.clientRecordId, it.clientRecordVersion),
                        )
                    }
                )
            }
        }

    override suspend fun upsertBodyFat(records: List<ExportBodyFat>): Boolean =
        write("Health Connect body fat export failed") { client ->
            records.chunked(WRITE_CHUNK).forEach { chunk ->
                client.insertRecords(
                    chunk.map {
                        BodyFatRecord(
                            Instant.parse(it.timeIso),
                            offsetAt(it.timeIso),
                            // Canonical permille; Health Connect stores percent.
                            Percentage(it.permille / 10.0),
                            insertMetadata(it.clientRecordId, it.clientRecordVersion),
                        )
                    }
                )
            }
        }

    override suspend fun upsertMeals(records: List<ExportMeal>): Boolean =
        write("Health Connect meal export failed") { client ->
            fun build(m: ExportMeal) = NutritionRecord(
                startTime = Instant.parse(m.timeIso),
                startZoneOffset = offsetAt(m.timeIso),
                endTime = Instant.parse(m.timeIso),
                endZoneOffset = offsetAt(m.timeIso),
                metadata = insertMetadata(m.clientRecordId, m.clientRecordVersion),
                energy = m.kcal?.let { Energy.kilocalories(it) },
                protein = m.proteinG?.let { Mass.grams(it) },
                totalFat = m.fatG?.let { Mass.grams(it) },
                totalCarbohydrate = m.carbsG?.let { Mass.grams(it) },
                dietaryFiber = m.fiberG?.let { Mass.grams(it) },
                sugar = m.sugarG?.let { Mass.grams(it) },
                sodium = m.sodiumMg?.let { Mass.milligrams(it) },
                caffeine = m.caffeineMg?.let { Mass.milligrams(it) },
                name = m.name,
                mealType = mealTypeOf(m.mealType),
            )
            records.chunked(WRITE_CHUNK).forEach { chunk ->
                client.insertRecords(chunk.map { build(it) })
            }
        }

    override suspend fun delete(clientRecordIds: List<String>): Boolean {
        val client = client() ?: return false
        var ok = true
        suspend fun deleteType(type: KClass<out Record>, prefix: String) {
            val ids = clientRecordIds.filter { it.startsWith(prefix) }
            if (ids.isEmpty()) return
            try {
                client.deleteRecords(type, emptyList(), ids)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: SecurityException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Health Connect export delete failed")
                ok = false
            }
        }
        deleteType(WeightRecord::class, EXPORT_WEIGHT_PREFIX)
        deleteType(HydrationRecord::class, EXPORT_WATER_PREFIX)
        deleteType(BodyFatRecord::class, EXPORT_BODY_FAT_PREFIX)
        deleteType(NutritionRecord::class, EXPORT_MEAL_PREFIX)
        return ok
    }

    override suspend fun ownExportedIds(): OwnExportIds? {
        val client = client() ?: return null
        // Any failed type read fails the whole verification: a partial
        // own-record set would "re-publish" records that are alive. The read
        // is scoped to our own origin and paged like the import reads (a set
        // missing page two would "re-publish" everything on it).
        val origin = DataOrigin(context.packageName)
        val window = TimeRangeFilter.after(
            Instant.now() - Duration.ofDays(HEALTH_CONNECT_EXPORT_DAYS + 1)
        )
        val weights = readAllRecords(
            client,
            WeightRecord::class,
            window,
            "Health Connect own-record read failed",
            origin,
        )?.mapNotNullTo(mutableSetOf()) { it.metadata.clientRecordId } ?: return null
        val water = readAllRecords(
            client,
            HydrationRecord::class,
            window,
            "Health Connect own-record read failed",
            origin,
        )?.mapNotNullTo(mutableSetOf()) { it.metadata.clientRecordId } ?: return null
        val bodyFat = readAllRecords(
            client,
            BodyFatRecord::class,
            window,
            "Health Connect own-record read failed",
            origin,
        )?.mapNotNullTo(mutableSetOf()) { it.metadata.clientRecordId } ?: return null
        val meals = readAllRecords(
            client,
            NutritionRecord::class,
            window,
            "Health Connect own-record read failed",
            origin,
        )?.mapNotNullTo(mutableSetOf()) { it.metadata.clientRecordId } ?: return null
        return OwnExportIds(weights, water, bodyFat, meals)
    }

    private fun mealTypeOf(raw: String): Int = when (raw) {
        "breakfast" -> MealType.MEAL_TYPE_BREAKFAST
        "lunch" -> MealType.MEAL_TYPE_LUNCH
        "dinner" -> MealType.MEAL_TYPE_DINNER
        "snack" -> MealType.MEAL_TYPE_SNACK
        else -> MealType.MEAL_TYPE_UNKNOWN
    }
}
