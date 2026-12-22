package app.frank.nutrition

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.random.Random

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class TrendSmoothingTest {

    private fun linear(slope: Double, intercept: Double, days: LongRange): List<DailyValue> =
        days.map { DailyValue(it, intercept + slope * it) }

    private fun variation(points: List<TrendPoint>): Double =
        points.zipWithNext().sumOf { (a, b) -> abs(b.value - a.value) }

    @Test
    fun `empty input yields nothing`() {
        assertNull(TrendSmoothing.pointAt(emptyList(), TrendSmoothStrength.MEDIUM, 0.0))
        assertEquals(
            emptyList<TrendPoint>(),
            TrendSmoothing.series(emptyList(), TrendSmoothStrength.MEDIUM, listOf(0.0))
        )
    }

    @Test
    fun `single point keeps its value with zero slope`() {
        for (strength in TrendSmoothStrength.entries) {
            val p = TrendSmoothing.pointAt(listOf(DailyValue(10, 75_000.0)), strength, 10.0)!!
            assertEquals(75_000.0, p.value, 1e-9)
            assertEquals(0.0, p.slopePerDay, 1e-9)
        }
    }

    @Test
    fun `constant series stays flat`() {
        val pts = (0L..20L).map { DailyValue(it, 72_000.0) }
        for (strength in TrendSmoothStrength.entries) {
            val p = TrendSmoothing.pointAt(pts, strength, 13.0)!!
            assertEquals(72_000.0, p.value, 1e-6)
            assertEquals(0.0, p.slopePerDay, 1e-6)
        }
    }

    @Test
    fun `linear series is reproduced exactly by every strength`() {
        val pts = linear(slope = -120.0, intercept = 80_000.0, days = 0L..30L)
        for (strength in TrendSmoothStrength.entries) {
            val p = TrendSmoothing.pointAt(pts, strength, 15.0)!!
            assertEquals(80_000.0 - 120.0 * 15, p.value, 1e-3)
            assertEquals(-120.0, p.slopePerDay, 1e-3)
        }
    }

    @Test
    fun `none interpolates between days and extrapolates past the data`() {
        val pts = linear(slope = -100.0, intercept = 80_000.0, days = 0L..10L)
        val mid = TrendSmoothing.pointAt(pts, TrendSmoothStrength.NONE, 4.5)!!
        assertEquals(80_000.0 - 100.0 * 4.5, mid.value, 1e-9)
        assertEquals(-100.0, mid.slopePerDay, 1e-9)
        val past = TrendSmoothing.pointAt(pts, TrendSmoothStrength.NONE, 17.0)!!
        assertEquals(80_000.0 - 100.0 * 17, past.value, 1e-9)
        assertEquals(-100.0, past.slopePerDay, 1e-9)
    }

    @Test
    fun `gap between measurement clusters stays bounded`() {
        val early = (0L..5L).map { DailyValue(it, 80_000.0) }
        val late = (35L..40L).map { DailyValue(it, 75_000.0) }
        val p = TrendSmoothing.pointAt(early + late, TrendSmoothStrength.MEDIUM, 20.0)!!
        assertTrue(p.value in 75_000.0..80_000.0)
    }

    @Test
    fun `sparse records bridge linearly instead of snapping to the last value`() {
        val pts = listOf(DailyValue(0, 80_000.0), DailyValue(365, 160_000.0))
        for (strength in listOf(
            TrendSmoothStrength.SOFT,
            TrendSmoothStrength.MEDIUM,
            TrendSmoothStrength.STRONG
        )) {
            val mid = TrendSmoothing.pointAt(pts, strength, 182.0)!!
            assertEquals(80_000.0 + 80_000.0 * 182.0 / 365.0, mid.value, 1e-6)
            val quarter = TrendSmoothing.pointAt(pts, strength, 91.0)!!
            assertTrue(quarter.value > 80_000.0 && quarter.value < 120_000.0)
        }
    }

    @Test
    fun `outside the logged range the endpoint value is carried`() {
        val pts = listOf(DailyValue(0, 80_000.0), DailyValue(365, 160_000.0))
        assertEquals(
            80_000.0,
            TrendSmoothing.pointAt(pts, TrendSmoothStrength.SOFT, -50.0)!!.value,
            1.0
        )
        assertEquals(
            160_000.0,
            TrendSmoothing.pointAt(pts, TrendSmoothStrength.SOFT, 400.0)!!.value,
            1.0
        )
    }

    @Test
    fun `sparse linear records form one straight ramp without shelves`() {
        val pts = (0L..4L).map { DailyValue(it * 90, 80_000.0 + it * 2_000.0) }
        for (strength in listOf(
            TrendSmoothStrength.SOFT,
            TrendSmoothStrength.MEDIUM,
            TrendSmoothStrength.STRONG
        )) {
            for (day in listOf(45.0, 95.0, 175.0, 265.0)) {
                val p = TrendSmoothing.pointAt(pts, strength, day)!!
                assertEquals(80_000.0 + 2_000.0 * day / 90.0, p.value, 1e-3)
            }
            val ramp = TrendSmoothing.series(pts, strength, (0L..360L).map { it.toDouble() })
                .map { it.value }
            ramp.zipWithNext().forEach { (a, b) -> assertTrue(b >= a - 1e-6) }
        }
    }

    @Test
    fun `stronger smoothing reduces variation of a noisy series`() {
        val rnd = Random(42)
        val pts = (0L..60L).map { DailyValue(it, 80_000.0 + rnd.nextDouble(-500.0, 500.0)) }
        val days = (0L..60L).map { it.toDouble() }
        val none = variation(TrendSmoothing.series(pts, TrendSmoothStrength.NONE, days))
        val soft = variation(TrendSmoothing.series(pts, TrendSmoothStrength.SOFT, days))
        val medium = variation(TrendSmoothing.series(pts, TrendSmoothStrength.MEDIUM, days))
        val strong = variation(TrendSmoothing.series(pts, TrendSmoothStrength.STRONG, days))
        assertTrue(soft < none)
        assertTrue(medium < soft)
        assertTrue(strong < medium)
    }

    @Test
    fun `smoothing pulls noise toward the true level`() {
        val rnd = Random(7)
        val pts = (0L..40L).map { DailyValue(it, 70_000.0 + rnd.nextDouble(-800.0, 800.0)) }
        val days = (10L..30L).map { it.toDouble() }
        for (strength in listOf(
            TrendSmoothStrength.SOFT,
            TrendSmoothStrength.MEDIUM,
            TrendSmoothStrength.STRONG
        )) {
            val maxError =
                TrendSmoothing.series(pts, strength, days).maxOf { abs(it.value - 70_000.0) }
            assertTrue(maxError < 800.0)
        }
    }

    @Test
    fun `slope at the last measurement carries the trend direction`() {
        val rising = linear(slope = 80.0, intercept = 60_000.0, days = 0L..20L)
        val falling = linear(slope = -80.0, intercept = 90_000.0, days = 0L..20L)
        assertTrue(TrendSmoothing.slopeAtLast(rising, TrendSmoothStrength.MEDIUM)!! > 0)
        assertTrue(TrendSmoothing.slopeAtLast(falling, TrendSmoothStrength.MEDIUM)!! < 0)
    }

    @Test
    fun `unsorted input is handled`() {
        val pts = linear(slope = -100.0, intercept = 80_000.0, days = 0L..10L).shuffled(Random(3))
        val p = TrendSmoothing.pointAt(pts, TrendSmoothStrength.MEDIUM, 5.0)!!
        assertEquals(80_000.0 - 100.0 * 5, p.value, 1e-3)
    }

    @Test
    fun `setting keys map to strengths`() {
        assertEquals(TrendSmoothStrength.MEDIUM, TrendSmoothStrength.fromSetting(null))
        assertEquals(TrendSmoothStrength.NONE, TrendSmoothStrength.fromSetting("none"))
        assertEquals(TrendSmoothStrength.SOFT, TrendSmoothStrength.fromSetting("soft"))
        assertEquals(TrendSmoothStrength.MEDIUM, TrendSmoothStrength.fromSetting("medium"))
        assertEquals(TrendSmoothStrength.STRONG, TrendSmoothStrength.fromSetting("strong"))
        assertEquals(TrendSmoothStrength.MEDIUM, TrendSmoothStrength.fromSetting("bogus"))
        assertNull(TrendSmoothStrength.MEDIUM.settingKey)
        assertEquals("none", TrendSmoothStrength.NONE.settingKey)
        assertEquals("soft", TrendSmoothStrength.SOFT.settingKey)
        assertEquals("strong", TrendSmoothStrength.STRONG.settingKey)
    }

    @Test
    fun `weight daily averages group by diary day and skip corrupt rows`() {
        val zone = ZoneId.of("UTC")
        val entries = listOf(
            WeightEntry("1", 70_000.0, "2026-01-01T08:00:00Z"),
            WeightEntry("2", 71_000.0, "2026-01-01T20:00:00Z"),
            WeightEntry("3", 69_000.0, "2026-01-03T08:00:00Z"),
            WeightEntry("bad", 1.0, "corrupt"),
        )
        val averages = TrendSmoothing.weightDailyAverages(entries, zone)
        assertEquals(2, averages.size)
        assertEquals(LocalDate.parse("2026-01-01").toEpochDay(), averages[0].day)
        assertEquals(70_500.0, averages[0].value, 1e-9)
        assertEquals(LocalDate.parse("2026-01-03").toEpochDay(), averages[1].day)
        assertEquals(69_000.0, averages[1].value, 1e-9)
    }

    @Test
    fun `trend smoothing setting persists through the store`() = kotlinx.coroutines.runBlocking {
        val dir = java.io.File(
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().cacheDir,
            "trend-" + System.nanoTime()
        ).apply { mkdirs() }
        val file = java.io.File(dir, "frank.db")
        var db = TestDb.file(dir)
        val store = TestStores.nutrition(db)
        val repo = NutritionRepository(store)
        repo.updateSettings { it.copy(trendSmoothing = TrendSmoothStrength.STRONG.settingKey) }
        assertEquals("strong", repo.settings.value.trendSmoothing)
        store.flush()
        db = db.closeAndReopen(file)
        val reloaded = NutritionRepository(TestStores.nutrition(db))
        assertEquals("strong", reloaded.settings.value.trendSmoothing)
    }
}
