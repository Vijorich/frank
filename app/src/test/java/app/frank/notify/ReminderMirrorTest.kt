package app.frank.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.resolveZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId

/**
 * The one binder that keeps the cold-receiver snapshots current. The collector runs on an
 * unconfined scope: an emission is processed inline, so the assertions read the store's
 * state after the mirror has seen the change, with no scheduler between them.
 */
@RunWith(AndroidJUnit4::class)
class ReminderMirrorTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** A store wired to [settings] exactly the way the graph wires it: the `remember*`
     *  calls re-read the providers, so they must observe the same flow the mirror does.
     *  [onSettingsChanged] is the store's re-arm callback and doubles as the write
     *  counter - every snapshot write goes through it. */
    private fun storeFor(
        settings: MutableStateFlow<NutritionSettings>,
        onSettingsChanged: (ReminderSettings, ZoneId) -> Unit = { _, _ -> },
    ): ReminderSettingsStore = ReminderSettingsStore(
        context,
        zoneProvider = { resolveZone(settings.value.timezone) },
        diaryTimeZoneProvider = { settings.value.timezone },
        waterTrackingProvider = { settings.value.waterTrackingEnabled },
        onSettingsChanged = onSettingsChanged,
    )

    /** [storeFor] with the persisted snapshot reset to the values [settings] starts from,
     *  so a leftover blob from another test cannot mask a missed write. */
    private fun seededStore(
        settings: MutableStateFlow<NutritionSettings>,
        onSettingsChanged: (ReminderSettings, ZoneId) -> Unit = { _, _ -> },
    ): ReminderSettingsStore =
        storeFor(settings, onSettingsChanged).also { it.restore(ReminderSettings()) }

    private fun <T> mirroring(block: (CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return try {
            block(scope)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a settings change mirrors both snapshot fields`() {
        val settings = MutableStateFlow(NutritionSettings())
        val store = seededStore(settings)

        mirroring { scope ->
            ReminderMirror(store, settings).start(scope)

            // Nothing to mirror yet: the flow's initial value matches the snapshot.
            assertEquals(false, store.settings.value.waterTrackingOn)
            assertEquals(null, store.settings.value.diaryTimeZone)

            settings.value = NutritionSettings(
                timezone = "Asia/Tokyo",
                waterTrackingEnabled = true,
            )

            assertTrue(store.settings.value.waterTrackingOn)
            assertEquals("Asia/Tokyo", store.settings.value.diaryTimeZone)
            assertEquals(ZoneId.of("Asia/Tokyo"), store.settings.value.zone())
        }
    }

    @Test
    fun `an unchanged pair is not written again`() {
        val settings = MutableStateFlow(
            NutritionSettings(timezone = "Asia/Tokyo", waterTrackingEnabled = true),
        )
        var writes = 0
        val store = seededStore(settings) { _, _ -> writes++ }
        // The seed itself re-arms once; count only what the mirror does.
        writes = 0

        mirroring { scope ->
            ReminderMirror(store, settings).start(scope)

            // The first emission matches the snapshot: no write, no re-arm.
            assertEquals(0, writes)

            // Settings churn that touches neither snapshotted field stays silent: every
            // write re-arms the scheduler, and goals/units change constantly.
            settings.value = settings.value.copy(dateFormat = "iso")
            settings.value = settings.value.copy(weekStart = 1)
            assertEquals(0, writes)

            // A changed pair still writes, so the assertion above is not vacuous.
            settings.value = settings.value.copy(timezone = "Europe/Kyiv")
            assertEquals(1, writes)
            assertEquals("Europe/Kyiv", store.settings.value.diaryTimeZone)
        }
    }

    @Test
    fun `a blank diary zone is delivered and sanitized by the store`() {
        val settings = MutableStateFlow(NutritionSettings())
        val store = seededStore(settings)

        mirroring { scope ->
            ReminderMirror(store, settings).start(scope)

            settings.value = NutritionSettings(timezone = "")

            // The mirror owns delivery, not validation: it hands the blank value to the
            // store, whose persisted form drops it (a cold receiver then follows the
            // device zone instead of an unusable zone id).
            assertEquals("", store.settings.value.diaryTimeZone)
            assertEquals(
                null,
                ReminderSettingsStore
                    .decodeSettings(ReminderSettingsStore.encodeSettings(store.settings.value))
                    .diaryTimeZone,
            )
        }
    }

    @Test
    fun `a failed re-arm does not stop later emissions`() {
        val settings = MutableStateFlow(NutritionSettings())
        var failuresArmed = 0
        val store = storeFor(settings) { _, _ ->
            if (failuresArmed > 0) {
                failuresArmed--
                throw IllegalStateException("alarm manager unavailable")
            }
        }
        store.restore(ReminderSettings())

        var errors = 0
        mirroring { scope ->
            ReminderMirror(store, settings, onError = { _, _ -> errors++ }).start(scope)

            // The water snapshot's re-arm throws; the zone snapshot must still be written
            // and, more importantly, the collector must survive it.
            failuresArmed = 1
            settings.value = NutritionSettings(
                timezone = "Asia/Tokyo",
                waterTrackingEnabled = true,
            )

            assertEquals(1, errors)
            assertTrue(store.settings.value.waterTrackingOn)
            assertEquals("Asia/Tokyo", store.settings.value.diaryTimeZone)

            // A later emission is still collected.
            settings.value = settings.value.copy(timezone = "Europe/Kyiv")
            assertEquals(1, errors)
            assertEquals("Europe/Kyiv", store.settings.value.diaryTimeZone)
        }
    }
}
