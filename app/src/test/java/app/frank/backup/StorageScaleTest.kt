package app.frank.backup

import android.content.Context
import androidx.room3.withWriteTransaction
import androidx.test.core.app.ApplicationProvider
import app.frank.chat.ChatSession
import app.frank.chat.StoredMessage
import app.frank.db.ChatMessageRow
import app.frank.db.TestDb
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.RecipeIngredient
import app.frank.nutrition.Meal
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.WaterEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import kotlin.time.measureTime

@RunWith(RobolectricTestRunner::class)
class StorageScaleTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun tmpDir(name: String): File =
        File(context.cacheDir, "scale-$name-${System.nanoTime()}").apply { mkdirs() }

    private fun mealIso(i: Int): String =
        "2026-08-%02dT%02d:00:00Z".format((i % 28) + 1, i % 24)

    private fun meal(i: Int) = Meal(
        id = "m$i", description = "meal $i", mealType = "breakfast", calories = 300.0 + i,
        proteinG = 10.0, carbsG = 40.0, fatG = 10.0, loggedAtIso = mealIso(i),
    )

    @Test
    fun `ten-thousand-row domains round-trip end to end`() {
        val dir = tmpDir("src")
        val seedDb = TestDb.file(dir)
        runBlocking {
            seedDb.withWriteTransaction {
                val n = seedDb.nutritionDao()
                n.upsertMeals((1..10_000).map { meal(it) })
                n.upsertWater((1..2_000).map { WaterEntry("w$it", 250, mealIso(it)) })
                n.upsertMeasurements(
                    (1..3_000).map {
                        MeasurementEntry(
                            "ms$it",
                            MetricKind.entries[it % MetricKind.entries.size],
                            70.0 + it,
                            mealIso(it)
                        )
                    },
                )
                val h = seedDb.householdDao()
                h.upsertProducts(
                    (1..1_000).map {
                        Product(
                            id = "sp$it",
                            name = "Product $it",
                            normalizedName = "product $it",
                            createdAtIso = mealIso(it)
                        )
                    },
                )
                h.upsertRecipes(
                    (1..500).map {
                        Recipe(
                            id = "r$it", title = "Recipe $it",
                            ingredients = listOf(
                                RecipeIngredient("sp$it", 1.0),
                                RecipeIngredient("sp9", 2.0, "g")
                            ),
                            steps = listOf("mix", "bake"), createdAtIso = mealIso(it),
                        )
                    },
                )
                val c = seedDb.chatDao()
                c.upsertSessions(
                    (1..50).map {
                        ChatSession(
                            id = "s$it",
                            title = "chat $it",
                            updatedAt = 1_000L + it
                        )
                    },
                )
                c.upsertMessages(
                    (1..50).flatMap { s ->
                        (1..200).map { i ->
                            ChatMessageRow(
                                "s$s",
                                i.toLong(),
                                StoredMessage(
                                    id = "sm$s-$i",
                                    role = "user",
                                    text = "msg $i in chat $s"
                                )
                            )
                        }
                    },
                )
            }
        }
        seedDb.close()

        val sources = FullBackupSources.local(context, dir)
        val store = sources.nutritionStore
        assertEquals(10_000, store.meals.value.size)
        assertEquals(1_000, sources.householdStore.products.value.size)
        assertEquals(50, sources.chatStore.sessions.value.size)

        val appendMs = runBlocking {
            val t = measureTime {
                store.updateMeals { current -> current + (10_001..11_000).map { meal(it) } }
                store.flush()
            }
            t.inWholeMilliseconds
        }
        assertEquals(11_000, store.meals.value.size)

        val collectMs =
            measureTime { runBlocking { collectFullBackup(sources) } }.inWholeMilliseconds
        val zipFile = File(context.cacheDir, "scale-export-${System.nanoTime()}.zip")
        val zipMs = measureTime {
            runBlocking {
                writeFullExportZip(
                    sources,
                    zipFile,
                    "test-password".toCharArray(),
                    Instant.parse("2026-09-01T00:00:00Z")
                )
            }
        }.inWholeMilliseconds
        val zipBytes = zipFile.readBytes()
        val parsed = readFullBackup(zipBytes.inputStream(), "test-password".toCharArray())!!
        assertEquals(11_000, parsed.backup.nutrition.meals.size)

        val targetDir = tmpDir("dst")
        val target = FullBackupSources.local(context, targetDir)
        val restoreMs =
            measureTime { runBlocking { restoreFullBackup(parsed, target) } }.inWholeMilliseconds

        assertEquals(11_000, target.nutritionRepo.meals.value.size)
        assertEquals(1_000, target.householdStore.products.value.size)
        assertEquals(500, target.householdStore.recipes.value.size)
        assertEquals(50, target.chatStore.sessions.value.size)
        assertEquals(200, target.chatStore.get("s1")!!.messages.size)

        println(
            "scale(room): append1000-on-10k-flush=${appendMs}ms collect=${collectMs}ms " +
                "zip=${zipMs}ms (${zipBytes.size / 1024}KB) restore=${restoreMs}ms",
        )

        sources.close()
        target.close()
    }
}
