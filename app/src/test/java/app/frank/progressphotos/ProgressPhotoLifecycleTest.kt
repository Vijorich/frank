package app.frank.progressphotos

import app.frank.nutrition.WeightEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

class ProgressPhotoLifecycleTest {

    private fun store() =
        ProgressPhotoStore(Files.createTempDirectory("photo-lifecycle").toFile())

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun `legacy photos are adopted by the closest weight entry once`() = runBlocking {
        val store = store()
        val earlyWeightAt = ms("2026-07-01T08:00:00Z")
        val lateWeightAt = ms("2026-07-10T08:00:00Z")
        val earlyPhoto = store.add(byteArrayOf(1), nowEpochMs = earlyWeightAt + 60_000)!!
        val latePhoto = store.add(byteArrayOf(2), nowEpochMs = lateWeightAt - 60_000)!!
        var weights = listOf(
            WeightEntry("early", 72_000.0, "2026-07-01T08:00:00Z"),
            WeightEntry("late", 71_000.0, "2026-07-10T08:00:00Z"),
        )
        val update: ((List<WeightEntry>) -> List<WeightEntry>) -> Unit = { transform ->
            weights = transform(weights)
        }

        val changed = reconcileProgressPhotos(store, weights, update, flush = {}, nowMs = lateWeightAt)

        assertTrue(changed)
        assertEquals(listOf(earlyPhoto.id), weights.first { it.id == "early" }.photoIds)
        assertEquals(listOf(latePhoto.id), weights.first { it.id == "late" }.photoIds)
        assertTrue(store.legacyAdoptionDone())

        val secondRun = reconcileProgressPhotos(store, weights, update, flush = {}, nowMs = lateWeightAt)
        assertFalse(secondRun)
        assertEquals(listOf(earlyPhoto.id), weights.first { it.id == "early" }.photoIds)
    }

    @Test
    fun `a failed adoption write does not mark or sweep and retries next time`() = runBlocking {
        val store = store()
        val now = ms("2026-08-01T08:00:00Z")
        val legacyAt = ms("2026-07-01T08:00:00Z")
        val photo = store.add(byteArrayOf(1), nowEpochMs = legacyAt)!!
        var weights = listOf(WeightEntry("w", 72_000.0, "2026-07-01T08:00:00Z"))

        val changed = reconcileProgressPhotos(
            store,
            weights,
            // Simulate the read-model not surviving the failed persist.
            updateWeights = {},
            flush = {},
            writeFailed = { true },
            nowMs = now,
        )

        assertFalse(changed)
        assertFalse(store.legacyAdoptionDone())
        assertTrue(photo.file.exists())

        val retried = reconcileProgressPhotos(
            store,
            weights,
            updateWeights = { transform -> weights = transform(weights) },
            flush = {},
            writeFailed = { false },
            nowMs = now,
        )
        assertTrue(retried)
        assertTrue(store.legacyAdoptionDone())
        assertEquals(listOf(photo.id), weights.single().photoIds)
    }

    @Test
    fun `legacy photos stay untouched when there is no weight entry yet`() = runBlocking {
        val store = store()
        val photo = store.add(byteArrayOf(1), nowEpochMs = ms("2026-07-01T08:00:00Z"))!!

        val changed = reconcileProgressPhotos(
            store,
            emptyList(),
            updateWeights = { error("must not write without weights") },
            flush = {},
            writeFailed = { error("must not flush without weights") },
            nowMs = ms("2026-08-01T08:00:00Z"),
        )

        assertFalse(changed)
        assertFalse(store.legacyAdoptionDone())
        assertTrue(photo.file.exists())
    }

    @Test
    fun `orphan sweep deletes old unreferenced files and keeps recent or referenced ones`() = runBlocking {
        val store = store()
        store.markLegacyAdoptionDone()
        val now = ms("2026-08-01T08:00:00Z")
        val old = now - PHOTO_ORPHAN_GRACE_MS - 1
        val referenced = store.add(byteArrayOf(1), nowEpochMs = old)!!
        val orphanOld = store.add(byteArrayOf(2), nowEpochMs = old)!!
        val orphanFresh = store.add(byteArrayOf(3), nowEpochMs = now - 1_000)!!
        val weights = listOf(
            WeightEntry("w", 72_000.0, "2026-07-01T08:00:00Z", photoIds = listOf(referenced.id)),
        )

        reconcileProgressPhotos(store, weights, updateWeights = { error("no adoption") }, flush = {}, nowMs = now)

        assertTrue(referenced.file.exists())
        assertFalse(orphanOld.file.exists())
        assertTrue(orphanFresh.file.exists())
    }
}
