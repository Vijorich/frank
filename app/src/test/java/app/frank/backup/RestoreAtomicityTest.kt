package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.chat.ChatSession
import app.frank.health.HealthProfile
import app.frank.household.Product
import app.frank.nutrition.NutritionRepository
import app.frank.personas.Persona
import app.frank.progressphotos.ProgressPhotoStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class RestoreAtomicityTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun tmpDir(name: String): File =
        File(context.cacheDir, "atomic-$name-${System.nanoTime()}").apply { mkdirs() }

    private fun seedExport(): ByteArray {
        val sources = FullBackupSources.local(context, tmpDir("src"))
        sources.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Imported meal",
                mealType = "lunch",
                calories = 500.0,
                proteinG = 20.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            "2026-06-25T12:00:00Z", "im1",
        )
        sources.healthProfileStore.update { HealthProfile(name = "Importer") }
        sources.personaStore.upsert(Persona(id = "ip", name = "ImportCoach", systemPrompt = "p"))
        sources.householdStore.updateProducts {
            it + Product(
                id = "iprod",
                name = "Quark",
                normalizedName = "quark",
                createdAtIso = "2026-06-25T08:00:00Z"
            )
        }
        runBlocking {
            sources.nutritionStore.flush()
            sources.householdStore.flush()
        }
        val zipFile = File(context.cacheDir, "atomic-export-${System.nanoTime()}.zip")
        runBlocking {
            writeFullExportZip(
                sources,
                zipFile,
                "test-password".toCharArray(),
                Instant.parse("2026-06-26T10:00:00Z"),
            )
        }
        return zipFile.readBytes().also { sources.close() }
    }

    @Test
    fun `mid-restore fault rolls the whole transaction back and a retry completes`() {
        val parsed = readFullBackup(seedExport().inputStream(), "test-password".toCharArray())!!

        val dst = FullBackupSources.local(context, tmpDir("dst"))
        dst.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Original meal",
                mealType = "breakfast",
                calories = 100.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            "2026-06-20T08:00:00Z", "orig1",
        )
        dst.householdStore.updateProducts {
            it + Product(
                id = "orig",
                name = "Milk",
                normalizedName = "milk",
                createdAtIso = "2026-06-20T08:00:00Z"
            )
        }
        runBlocking {
            dst.nutritionStore.flush()
            dst.householdStore.flush()
        }

        val db = dst.database!!
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                BackupRestorer.restore(
                    parsed,
                    dst
                ) { error("simulated crash inside the transaction") }
            }
        }

        runBlocking {
            assertEquals(
                listOf("Original meal"),
                db.nutritionDao().allMeals().map { it.description })
            assertEquals(listOf("orig"), db.householdDao().allProducts().map { it.id })
            assertTrue(db.healthDao().profileRow()!!.profile.name.isEmpty())
            assertEquals(listOf("Frank"), db.personaDao().all().map { it.name })
            assertEquals(emptyList<ChatSession>(), db.chatDao().allSessions())
        }
        assertEquals(listOf("Original meal"), dst.nutritionRepo.meals.value.map { it.description })
        assertEquals(listOf("Milk"), dst.householdStore.products.value.map { it.name })
        assertTrue(dst.healthProfileStore.profile.value.name.isEmpty())

        val outcome = runBlocking { restoreFullBackup(parsed, dst) }
        assertTrue(outcome.photosComplete)

        runBlocking {
            assertEquals(
                listOf("Imported meal"),
                db.nutritionDao().allMeals().map { it.description })
            assertEquals(listOf("iprod"), db.householdDao().allProducts().map { it.id })
            assertEquals("Importer", db.healthDao().profileRow()!!.profile.name)
            assertEquals(
                listOf("Frank", "ImportCoach"),
                db.personaDao().all().map { it.name }.sorted(),
            )
        }
        assertEquals(listOf("Imported meal"), dst.nutritionRepo.meals.value.map { it.description })
        assertEquals(listOf("Quark"), dst.householdStore.products.value.map { it.name })
        assertEquals("Importer", dst.healthProfileStore.profile.value.name)
        assertEquals("ImportCoach", dst.personaStore.personas.value.first { it.id == "ip" }.name)
        dst.close()
    }

    @Test
    fun `an interrupted photo swap is finished and cleaned up at the next launch`() {
        val filesDir = tmpDir("recover")
        val photosRoot = BackupRestorer.chatPhotosRoot(filesDir)
        // Crash mid-tail: the DB is committed, the marker is written, the old photo root
        // is parked in PHOTOS_OLD and the staged PHOTOS_NEW is not yet promoted.
        val parked = File(filesDir, BackupRestorer.PHOTOS_OLD).apply { mkdirs() }
        File(parked, "stale.jpg").writeBytes(byteArrayOf(1))
        val pending = File(filesDir, BackupRestorer.PHOTOS_NEW).apply { mkdirs() }
        File(pending, "fresh.jpg").writeBytes(byteArrayOf(2))
        File(filesDir, BackupRestorer.RESTORE_MARKER).writeText("2026-06-26T10:00:00Z")

        BackupRestorer.finishInterruptedRestore(photosRoot)

        assertEquals(listOf("fresh.jpg"), photosRoot.list()!!.sorted())
        assertFalse(pending.exists())
        assertFalse(parked.exists())
        assertFalse(File(filesDir, BackupRestorer.RESTORE_MARKER).exists())

        // Crash after the swap: no pending dir is left — just the leftovers and the marker.
        parked.mkdirs()
        File(parked, "more.jpg").writeBytes(byteArrayOf(3))
        File(filesDir, BackupRestorer.RESTORE_MARKER).writeText("2026-06-26T10:05:00Z")

        BackupRestorer.finishInterruptedRestore(photosRoot)

        assertEquals(listOf("fresh.jpg"), photosRoot.list()!!.sorted())
        assertFalse(parked.exists())
        assertFalse(File(filesDir, BackupRestorer.RESTORE_MARKER).exists())
    }

    @Test
    fun `orphaned swap dirs are swept when no marker anchors a restore`() {
        val filesDir = tmpDir("orphans")
        val photosRoot = BackupRestorer.chatPhotosRoot(filesDir).apply { mkdirs() }
        File(photosRoot, "live.jpg").writeBytes(byteArrayOf(1))
        // Kill between staging and commit: the siblings exist but no marker does.
        File(filesDir, BackupRestorer.PHOTOS_NEW).mkdirs()
        File(filesDir, BackupRestorer.PHOTOS_OLD).mkdirs()

        BackupRestorer.finishInterruptedRestore(photosRoot)

        assertEquals(listOf("live.jpg"), photosRoot.list()!!.sorted())
        assertFalse(File(filesDir, BackupRestorer.PHOTOS_NEW).exists())
        assertFalse(File(filesDir, BackupRestorer.PHOTOS_OLD).exists())
    }

    @Test
    fun `an interrupted progress-photo swap is finished before the library is listed`() {
        val filesDir = tmpDir("progress-recover")
        val photosRoot = BackupRestorer.chatPhotosRoot(filesDir).apply { mkdirs() }
        File(photosRoot, "chat.jpg").writeBytes(byteArrayOf(1))
        // Crash between parking the live progress dir and promoting .new: the marker
        // is written first, so the corpus must not stay hidden behind progress_photos.old.
        val live = File(filesDir, ProgressPhotoStore.DIRECTORY_NAME)
        val parked = File(
            filesDir,
            ProgressPhotoStore.DIRECTORY_NAME + ProgressPhotoStore.OLD_SUFFIX,
        ).apply { mkdirs() }
        File(parked, "old.jpg").writeBytes(byteArrayOf(1))
        val pending = File(
            filesDir,
            ProgressPhotoStore.DIRECTORY_NAME + ProgressPhotoStore.STAGING_SUFFIX,
        ).apply { mkdirs() }
        File(pending, "fresh.jpg").writeBytes(byteArrayOf(2))
        File(filesDir, BackupRestorer.RESTORE_MARKER).writeText("2026-06-26T10:00:00Z")
        assertFalse(live.exists())

        BackupRestorer.finishInterruptedRestore(photosRoot)

        assertEquals(listOf("fresh.jpg"), live.list()!!.sorted())
        assertFalse(pending.exists())
        assertFalse(parked.exists())
        assertFalse(File(filesDir, BackupRestorer.RESTORE_MARKER).exists())
    }

    @Test
    fun `an interrupted progress-photo swap rolls back when no promotion is pending`() {
        val filesDir = tmpDir("progress-rollback")
        val photosRoot = BackupRestorer.chatPhotosRoot(filesDir).apply { mkdirs() }
        val live = File(filesDir, ProgressPhotoStore.DIRECTORY_NAME)
        val parked = File(
            filesDir,
            ProgressPhotoStore.DIRECTORY_NAME + ProgressPhotoStore.OLD_SUFFIX,
        ).apply { mkdirs() }
        File(parked, "old.jpg").writeBytes(byteArrayOf(1))
        File(filesDir, BackupRestorer.RESTORE_MARKER).writeText("2026-06-26T10:00:00Z")
        assertFalse(live.exists())

        BackupRestorer.finishInterruptedRestore(photosRoot)

        assertEquals(listOf("old.jpg"), live.list()!!.sorted())
        assertFalse(parked.exists())
        assertFalse(File(filesDir, BackupRestorer.RESTORE_MARKER).exists())
    }

    @Test
    fun `a failed marker write aborts the swap and keeps the photo corpus`() {
        val parsed = readFullBackup(seedExport().inputStream(), "test-password".toCharArray())!!
        val dstDir = tmpDir("nomarker")
        val dst = FullBackupSources.local(context, dstDir)
        // Live corpus the swap must not destroy.
        val photosRoot = BackupRestorer.chatPhotosRoot(dstDir)
        File(photosRoot, "keep").mkdirs()
        File(photosRoot, "keep/old.jpg").writeBytes(byteArrayOf(9))
        // A directory at the marker path makes the marker write fail (ENOSPC/EIO stand-in).
        val marker = File(dstDir, BackupRestorer.RESTORE_MARKER)
        marker.mkdirs()

        val outcome = runBlocking { restoreFullBackup(parsed, dst) }

        // The DB is fully restored, but with no recovery anchor the corpus stays and the
        // staged photos are dropped.
        assertFalse(outcome.chatPhotosRestored)
        assertEquals(1, dst.nutritionRepo.meals.value.size)
        assertEquals(listOf("keep"), photosRoot.list()!!.sorted())
        assertEquals(byteArrayOf(9).toList(), File(photosRoot, "keep/old.jpg").readBytes().toList())
        assertFalse(File(dstDir, BackupRestorer.PHOTOS_NEW).exists())
        assertFalse(File(dstDir, BackupRestorer.PHOTOS_OLD).exists())
        assertFalse(marker.exists())
        parsed.releaseStagedPhotos()
        dst.close()
    }

    @Test
    fun `a failed photo stage keeps the existing corpus while the DB restores`() {
        val exported = readFullBackup(seedExport().inputStream(), "test-password".toCharArray())!!
        // One staged source file is gone: its copy fails and staging reports it.
        val broken = ParsedFullBackup(
            exported.backup,
            photoFiles = mapOf(
                "s/photos/m-0.jpg" to File(
                    context.cacheDir,
                    "missing-${System.nanoTime()}.jpg"
                )
            ),
        )
        exported.releaseStagedPhotos()
        val dstDir = tmpDir("stagefail")
        val dst = FullBackupSources.local(context, dstDir)
        val photosRoot = BackupRestorer.chatPhotosRoot(dstDir)
        File(photosRoot, "keep").mkdirs()
        File(photosRoot, "keep/old.jpg").writeBytes(byteArrayOf(9))

        val outcome = runBlocking { restoreFullBackup(broken, dst) }

        // DB restored (degraded state documented in BackupRestorer's crash-windows
        // comment) — but no failed staging may ever swap away the originals.
        assertFalse(outcome.photosComplete)
        assertEquals(1, dst.nutritionRepo.meals.value.size)
        assertEquals(listOf("keep"), photosRoot.list()!!.sorted())
        assertFalse(File(dstDir, BackupRestorer.PHOTOS_NEW).exists())
        assertFalse(File(dstDir, BackupRestorer.PHOTOS_OLD).exists())
        assertFalse(File(dstDir, BackupRestorer.RESTORE_MARKER).exists())
        dst.close()
    }

    @Test
    fun `a failed promotion rolls the parked corpus back over the root`() {
        val filesDir = tmpDir("rollback")
        val photosRoot = BackupRestorer.chatPhotosRoot(filesDir).apply { mkdirs() }
        File(photosRoot, "old.jpg").writeBytes(byteArrayOf(9))
        val oldPhotos = File(filesDir, BackupRestorer.PHOTOS_OLD)
        // The staged dir is gone, so promotion fails after the park succeeded.
        val swapped = BackupRestorer.swapPhotoRoots(
            photosRoot,
            File(filesDir, BackupRestorer.PHOTOS_NEW),
            oldPhotos,
        )

        assertFalse(swapped)
        assertEquals(listOf("old.jpg"), photosRoot.list()!!.sorted())
        assertFalse(oldPhotos.exists())
    }

    @Test
    fun `an eager write inside the restore window fails fast instead of landing`() {
        val parsed = readFullBackup(seedExport().inputStream(), "test-password".toCharArray())!!
        val dst = FullBackupSources.local(context, tmpDir("window"))
        var windowFailure: String? = null
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                BackupRestorer.restore(
                    parsed,
                    dst,
                    midRestoreFault = {
                        // Deep inside the restore's suspend-writes window: the eager
                        // ChatStore write must be refused, not silently deferred or
                        // wiped by the adopt.
                        try {
                            dst.chatStore.appendMessage(
                                "no-such-chat",
                                app.frank.chat.StoredMessage(role = "user", text = "mid-restore"),
                            )
                        } catch (e: IllegalStateException) {
                            windowFailure = e.message
                            throw e
                        }
                    },
                )
            }
        }
        assertTrue(
            "expected the ChatStore write-suspension gate, got: $windowFailure",
            windowFailure?.contains("suspended") == true,
        )
        dst.close()
    }

    @Test
    fun `restore hands the wizard-done flag to the target sources`() {
        val src = FullBackupSources.local(context, tmpDir("flag-src"), onboardingDone = { true })
        val zipFile = File(context.cacheDir, "flag-export-${System.nanoTime()}.zip")
        runBlocking {
            writeFullExportZip(src, zipFile, "test-password".toCharArray())
        }
        val parsed = readFullBackup(zipFile.inputStream(), "test-password".toCharArray())!!
        assertTrue(parsed.backup.settings?.onboardingDone == true)
        src.close()

        var setCalled = false
        val dst = FullBackupSources.local(context, tmpDir("flag-dst"), setOnboardingDone = { setCalled = true })
        runBlocking { restoreFullBackup(parsed, dst) }
        assertTrue(setCalled)
        dst.close()
    }

    @Test
    fun `a restore from an archive that never finished onboarding leaves the flag alone`() {
        val src = FullBackupSources.local(context, tmpDir("noflag-src"), onboardingDone = { false })
        val zipFile = File(context.cacheDir, "noflag-export-${System.nanoTime()}.zip")
        runBlocking {
            writeFullExportZip(src, zipFile, "test-password".toCharArray())
        }
        val parsed = readFullBackup(zipFile.inputStream(), "test-password".toCharArray())!!
        src.close()

        var setCalled = false
        val dst = FullBackupSources.local(context, tmpDir("noflag-dst"), setOnboardingDone = { setCalled = true })
        runBlocking { restoreFullBackup(parsed, dst) }
        assertFalse(setCalled)
        dst.close()
    }
}
