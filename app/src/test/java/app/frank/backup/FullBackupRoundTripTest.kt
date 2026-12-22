package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.StoredMessage
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.Product

import app.frank.nutrition.MealItemInput
import app.frank.nutrition.NutritionRepository
import app.frank.personas.Persona
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FullBackupRoundTripTest {

    private val testPassphrase = "test-passphrase".toCharArray()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun tmpDir(name: String): File =
        File(context.cacheDir, "fb-$name-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `restored legacy plan entries get unique non-blank ids`() {
        fun legacySlot(date: String, id: String = "") = MenuPlanSlot(
            date = date,
            slot = MealSlot.BREAKFAST,
            updatedAtIso = "2026-09-03T08:00:00Z",
            id = id,
        )
        val raw = HouseholdBackup(
            menuPlan = listOf(
                legacySlot("2026-09-03"),
                legacySlot("2026-09-03"),
                legacySlot("2026-09-04", id = "duplicate"),
                legacySlot("2026-09-05", id = "duplicate"),
            ),
        )
        val restored = BackupRestorer.normalizedHousehold(raw)
        assertEquals(4, restored.menuPlan.size)
        assertTrue(restored.menuPlan.all { it.id.isNotBlank() })
        assertEquals(4, restored.menuPlan.map { it.id }.distinct().size)
        assertEquals(
            listOf("2026-09-03", "2026-09-03", "2026-09-04", "2026-09-05"),
            restored.menuPlan.map { it.date },
        )
        // The explicit id survives when unique; duplicates are renamed.
        assertTrue(restored.menuPlan.any { it.id == "duplicate" })
    }

    @Test
    fun `skip counts toward the pick cap instead of stepping past it`() {
        val over = CappedInputStream(ByteArray(1024).inputStream(), cap = 512)
        assertThrows(IOException::class.java) { over.skip(600) }
        val capped = CappedInputStream(ByteArray(1024).inputStream(), cap = 512)
        assertEquals(512, capped.skip(512))
        assertThrows(IOException::class.java) { capped.read() }
    }

    @Test
    fun `the archive this app writes always fits the import ceiling`() {
        // Export caps photos at MAX_PHOTOS_BYTES and JSON at MAX_FULL_JSON_BYTES, and
        // the CSVs ride along: an export larger than the pick cap would be rejected by
        // this same app as "not a valid backup" — unrecoverable for a phone migration.
        assertTrue(MAX_PICKED_ARCHIVE_BYTES >= MAX_PHOTOS_BYTES + MAX_FULL_JSON_BYTES)
    }

    @Test
    fun `export then restore moves every domain to a fresh store set`() {
        val sourceDir = tmpDir("src")
        val sources = FullBackupSources.local(context, sourceDir)

        sources.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Oats",
                mealType = "breakfast",
                calories = 300.0,
                proteinG = 10.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
                items = listOf(MealItemInput("Rolled oats", grams = 80.0, calories = 300.0)),
            ),
            "2026-06-20T08:00:00Z", "k1",
        )
        sources.nutritionRepo.logWater(250, "2026-06-20T08:05:00Z", "w1")
        sources.nutritionRepo.setGoals { it.copy(dailyCalories = 2200.0) }
        sources.healthProfileStore.update { HealthProfile(name = "Ada", sex = Sex.FEMALE) }
        sources.personaStore.upsert(
            Persona(id = "p1", name = "Coach", emoji = "🥗", systemPrompt = "hi", isDefault = false),
        )
        sources.householdStore.updateProducts {
            it + Product(
                id = "prod1", name = "Milk", normalizedName = "milk", defaultUnit = "l",
                createdAtIso = "2026-06-20T08:00:00Z",
            )
        }
        val planEntry = MenuPlanSlot(
            date = "2026-06-20",
            slot = MealSlot.LUNCH,
            productId = "prod1",
            quantity = 2.0,
            unit = "l",
            status = MenuPlanSlotStatus.PLANNED,
            updatedAtIso = "2026-06-20T09:00:00Z",
            id = "entry-1",
            position = 0,
            note = "after workout",
        )
        sources.householdStore.updateMenuPlan { listOf(planEntry) }
        val chat = sources.chatStore.create()
        sources.chatStore.rename(chat.id, "First")
        sources.chatStore.appendMessage(
            chat.id,
            StoredMessage(id = "m1", role = "user", text = "hello", createdAt = 5L),
        )
        sources.chatStore.writePhoto(chat.id, "m1", 0, byteArrayOf(1, 2, 3, 4))
        val progressPhoto =
            sources.progressPhotoStore.add(byteArrayOf(7, 8, 9), nowEpochMs = 123_456L)!!
        sources.nutritionRepo.logWeight(
            72_000.0,
            "2026-06-20T07:00:00Z",
            photoIds = listOf(progressPhoto.id),
        )

        val now = Instant.parse("2026-06-21T10:00:00Z")
        val zipFile = File(context.cacheDir, "fb-export-${System.nanoTime()}.zip")
        runBlocking { writeFullExportZip(sources, zipFile, testPassphrase, now) }
        val zip = zipFile.readBytes()
        val parsed = readFullBackup(zip.inputStream(), testPassphrase)!!
        // Photo files are staged on disk, never held in memory.
        assertEquals(1, parsed.photoFiles.size)
        assertEquals(1, parsed.progressPhotoFiles.size)

        val targetDir = tmpDir("dst")
        val target = FullBackupSources.local(context, targetDir)
        runBlocking { restoreFullBackup(parsed, target) }
        parsed.releaseStagedPhotos()

        assertEquals(1, target.nutritionRepo.meals.value.size)
        assertEquals("Oats", target.nutritionRepo.meals.value.first().description)
        assertEquals(2200.0, target.nutritionRepo.goals.value.dailyCalories!!, 0.0)
        assertEquals("Ada", target.healthProfileStore.profile.value.name)
        assertEquals(Sex.FEMALE, target.healthProfileStore.profile.value.sex)
        assertEquals("Coach", target.personaStore.personas.value.first { it.id == "p1" }.name)
        assertEquals(listOf("Milk"), target.householdStore.products.value.map { it.name })
        assertEquals(listOf(planEntry), target.householdStore.menuPlan.value)
        val restoredId = target.chatStore.sessions.value.first { it.title == "First" }.id
        val restored = target.chatStore.get(restoredId)!!
        assertEquals("hello", restored.messages.first().text)
        assertEquals(
            4,
            target.chatStore.photoFile("$restoredId/photos/m1-0.jpg")?.readBytes()?.size
        )
        assertArrayEquals(
            byteArrayOf(7, 8, 9),
            target.progressPhotoStore.list().single().file.readBytes(),
        )
        assertEquals(
            listOf(progressPhoto.id),
            target.nutritionRepo.weight.value.single().photoIds,
        )
        // A completed restore parks no marker and no swap leftovers.
        assertFalse(File(targetDir, BackupRestorer.RESTORE_MARKER).exists())
        assertFalse(File(targetDir, BackupRestorer.PHOTOS_NEW).exists())
        assertFalse(File(targetDir, BackupRestorer.PHOTOS_OLD).exists())
        // personas round-trip exactly; the seeded default plus the added Coach
        assertEquals(
            sources.personaStore.personas.value.map { it.name }.sorted(),
            target.personaStore.personas.value.map { it.name }.sorted(),
        )
        assertTrue(target.personaStore.personas.value.any { it.name == "Coach" })

        target.close()
        val verified = FullBackupSources.local(context, targetDir)
        try {
            assertEquals(1, verified.nutritionRepo.meals.value.size)
            assertEquals("Oats", verified.nutritionRepo.meals.value.first().description)
            assertEquals(listOf("Rolled oats"), verified.nutritionRepo.mealItems.value.map { it.name })
            assertEquals("Ada", verified.healthProfileStore.profile.value.name)
            assertEquals(listOf("Milk"), verified.householdStore.products.value.map { it.name })
            assertEquals(listOf(planEntry), verified.householdStore.menuPlan.value)
            val verifiedId = verified.chatStore.sessions.value.first { it.title == "First" }.id
            assertEquals("hello", verified.chatStore.get(verifiedId)!!.messages.first().text)
            assertEquals(
                4,
                verified.chatStore.photoFile("$verifiedId/photos/m1-0.jpg")?.readBytes()?.size
            )
            assertEquals(
                listOf(progressPhoto.id),
                verified.nutritionRepo.weight.value.single().photoIds,
            )
        } finally {
            verified.close()
        }
        sources.close()
    }

    @Test
    fun `an encrypted export rejects a missing or wrong password`() {
        val sources = FullBackupSources.local(context, tmpDir("crypto"))
        val file = File(context.cacheDir, "fb-crypto-${System.nanoTime()}.fbk")
        runBlocking {
            writeFullExportZip(
                sources,
                file,
                "correct-password".toCharArray(),
                Instant.parse("2026-06-21T10:00:00Z"),
            )
        }
        assertNull(readFullBackup(file.inputStream()))
        assertNull(readFullBackup(file.inputStream(), "wrong-password".toCharArray()))
        sources.close()
    }

    @Test
    fun `bare full-backup json parses and restores`() {
        val dir = tmpDir("bare")
        val sources = FullBackupSources.local(context, dir)
        sources.nutritionRepo.logWeight(72_000.0, "2026-06-20T07:00:00Z", "wt1")
        val backup = runBlocking { collectFullBackup(sources) }
        val bytes = encodeFullBackup(backup).toByteArray(Charsets.UTF_8)
        val parsed = readFullBackup(bytes.inputStream())!!
        val target = FullBackupSources.local(context, tmpDir("baredst"))
        runBlocking { restoreFullBackup(parsed, target) }
        assertEquals(1, target.nutritionRepo.weight.value.size)
    }

    @Test
    fun `photos that escape the chats root are dropped at parse and never restored`() {
        val sources = FullBackupSources.local(context, tmpDir("escape-src"))
        val outside = File(tmpDir("escape-root"), "escaped-${System.nanoTime()}")
        val zip = ByteArrayOutputStream().let { raw ->
            ZipOutputStream(raw).use { zip ->
                zip.putNextEntry(ZipEntry(EXPORT_PREFIX + "photos/../../" + outside.name))
                zip.write(byteArrayOf(9))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(EXPORT_PREFIX + FULL_BACKUP_ENTRY))
                zip.write(
                    encodeFullBackup(runBlocking { collectFullBackup(sources) }).toByteArray(
                        Charsets.UTF_8
                    )
                )
                zip.closeEntry()
            }
            raw.toByteArray()
        }
        val parsed = readFullBackup(zip.inputStream())!!
        assertTrue(parsed.photoFiles.isEmpty())

        val target = FullBackupSources.local(context, tmpDir("escape-dst"))
        runBlocking { restoreFullBackup(parsed, target) }
        parsed.releaseStagedPhotos()
        assertFalse(outside.exists())
    }

    @Test
    fun `photos without a parseable snapshot return null and leak no staging dir`() {
        fun stagingDirs(): Int =
            File(System.getProperty("java.io.tmpdir")!!)
                .listFiles { f -> f.name.startsWith("frank-import-photos") }?.size ?: 0

        val before = stagingDirs()
        val zip = ByteArrayOutputStream().let { raw ->
            ZipOutputStream(raw).use { zip ->
                zip.putNextEntry(ZipEntry(EXPORT_PREFIX + "photos/orphan.jpg"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
            raw.toByteArray()
        }
        assertNull(readFullBackup(zip.inputStream()))
        assertEquals(
            "staging dir must be cleaned up when no snapshot parses",
            before,
            stagingDirs()
        )
    }

    @Test
    fun `an out-of-memory while reading the pick returns null instead of crashing`() {
        val exploding = object : InputStream() {
            override fun read(): Int = throw OutOfMemoryError("simulated")
        }
        assertNull(readFullBackup(exploding))
    }

    @Test
    fun `the settings block carries the wizard-done flag into the archive`() {
        val sources = FullBackupSources.local(context, tmpDir("flag"), onboardingDone = { true })
        val backup = runBlocking { collectFullBackup(sources) }
        assertTrue(backup.settings?.onboardingDone == true)
        sources.close()
    }

    @Test
    fun `palette round-trips through full backup and restore`() {
        val sources = FullBackupSources.local(context, tmpDir("palette-src"))
        sources.uiPrefs.setPalette(ThemePalette.BERRY)
        sources.uiPrefs.setAmoledDark(true)
        val backup = runBlocking { collectFullBackup(sources) }
        assertEquals(ThemePalette.BERRY.name, backup.settings?.ui?.palette)
        assertTrue(backup.settings?.ui?.amoledDark == true)

        val parsed = parseFullBackup(encodeFullBackup(backup))!!
        assertEquals(ThemePalette.BERRY.name, parsed.settings?.ui?.palette)
        assertTrue(parsed.settings?.ui?.amoledDark == true)

        // Simulate a device still on the default before restoring the archive.
        sources.uiPrefs.setPalette(ThemePalette.FOREST)
        sources.uiPrefs.setAmoledDark(false)
        assertEquals(ThemePalette.FOREST, sources.uiPrefs.palette.value)
        val target = FullBackupSources.local(context, tmpDir("palette-dst"))
        runBlocking { restoreFullBackup(ParsedFullBackup(parsed), target) }
        assertEquals(ThemePalette.BERRY, target.uiPrefs.palette.value)
        assertTrue(target.uiPrefs.amoledDark.value)

        target.close()
        sources.close()
    }

    @Test
    fun `legacy backup without palette restores Forest and unknown palette falls back`() {
        // An archive written before the palette field existed: no "palette" key.
        val legacyJson = """
            {"version":1,"exportedAtIso":"2026-01-01T00:00:00Z","nutrition":{},
             "settings":{"ui":{"theme":"DARK"}}}
        """.trimIndent()
        val legacy = parseFullBackup(legacyJson)!!
        assertEquals(ThemePalette.FOREST.name, legacy.settings?.ui?.palette)
        assertEquals(false, legacy.settings?.ui?.amoledDark)

        val target = FullBackupSources.local(context, tmpDir("legacy-palette"))
        target.uiPrefs.setPalette(ThemePalette.AMBER)
        target.uiPrefs.setAmoledDark(true)
        runBlocking { restoreFullBackup(ParsedFullBackup(legacy), target) }
        assertEquals(ThemePalette.FOREST, target.uiPrefs.palette.value)
        assertEquals(false, target.uiPrefs.amoledDark.value)
        assertEquals(ThemeMode.DARK, target.uiPrefs.theme.value)

        // A future/garbled palette name restores the safe default rather than crashing.
        val unknownJson = """
            {"version":1,"exportedAtIso":"2026-01-01T00:00:00Z","nutrition":{},
             "settings":{"ui":{"theme":"LIGHT","palette":"NEON"}}}
        """.trimIndent()
        val unknown = parseFullBackup(unknownJson)!!
        assertEquals("NEON", unknown.settings?.ui?.palette)
        target.uiPrefs.setPalette(ThemePalette.BERRY)
        runBlocking { restoreFullBackup(ParsedFullBackup(unknown), target) }
        assertEquals(ThemePalette.FOREST, target.uiPrefs.palette.value)

        // A retired Slate choice migrates to Ocean instead of falling back to Forest.
        val slateJson = """
            {"version":1,"exportedAtIso":"2026-01-01T00:00:00Z","nutrition":{},
             "settings":{"ui":{"theme":"DARK","palette":"SLATE"}}}
        """.trimIndent()
        val slate = parseFullBackup(slateJson)!!
        assertEquals("SLATE", slate.settings?.ui?.palette)
        runBlocking { restoreFullBackup(ParsedFullBackup(slate), target) }
        assertEquals(ThemePalette.OCEAN, target.uiPrefs.palette.value)

        target.close()
    }
}
