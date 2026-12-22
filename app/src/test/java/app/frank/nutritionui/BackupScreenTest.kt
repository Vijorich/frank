package app.frank.nutritionui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.frank.App
import app.frank.backup.BackupAutoSettings
import app.frank.backup.FullBackupSources
import app.frank.backup.local
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun showBackupScreen() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sources = FullBackupSources.local(ctx, File(ctx.filesDir, "scratch-backup-screen"))
        rule.setContent { BackupScreen(onBack = {}, sources = sources) }
        rule.waitForIdle()
    }

    @Test
    fun `renders the three transfer sections`() {
        showBackupScreen()
        rule.onNodeWithText("Full backup").assertExists()
        rule.onNodeWithText("Restore").assertExists()
        rule.onNodeWithText("From a backup file").assertExists()
        rule.onNodeWithText("From another app").assertExists()
        rule.onNodeWithTag("backup-export-action").assertExists()
        rule.onNodeWithTag("backup-restore-action").assertExists()
        rule.onNodeWithTag("backup-csv-action").assertExists()
    }

    @Test
    fun `the data and backup title is shown`() {
        showBackupScreen()
        rule.onNodeWithText("Data and backup").assertExists()
    }

    @Test
    fun `the mode row names the current mode`() {
        // Seed OFF explicitly: the assertions below cover the OFF card shape.
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.OFF)
        showBackupScreen()
        rule.onNodeWithTag("auto_backup_mode").performScrollTo().assertExists()
        rule.onNodeWithText("Mode").assertExists()
        rule.onNodeWithText("Off").assertExists()
        // OFF is the seeded default: the schedule and folder rows stay away.
        rule.onNodeWithTag("auto_backup_frequency").assertDoesNotExist()
        rule.onNodeWithTag("auto_backup_folder").assertDoesNotExist()
    }

    @Test
    fun `picking remind in the mode menu reveals the weekly toggle`() {
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.OFF)
        showBackupScreen()
        rule.onNodeWithTag("auto_backup_mode").performScrollTo().performClick()
        rule.onNodeWithTag("auto_backup_mode-REMIND").assertExists().performClick()
        rule.onNodeWithTag("auto_backup_frequency").assertExists()
        rule.onNodeWithText("Remind").assertExists()
    }

    @Test
    fun `switching the mode back to off collapses the weekly row without crashing`() {
        // Regression: the disclosure keeps the weekly row composed while it
        // collapses, and the row's segment slot used to index past the card
        // once the OFF state shrank it to a single row (IndexOutOfBoundsException).
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.REMIND)
        showBackupScreen()
        rule.onNodeWithTag("auto_backup_mode").performScrollTo().performClick()
        rule.onNodeWithTag("auto_backup_mode-OFF").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("auto_backup_frequency").assertDoesNotExist()
    }

    @Test
    fun `switching the mode from auto to remind collapses the auto rows without crashing`() {
        // Same regression class from the other direction: three rows (folder,
        // password, copies) stay composed through their exits while the card
        // snaps to its REMIND shape.
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.AUTO)
        showBackupScreen()
        rule.onNodeWithTag("auto_backup_mode").performScrollTo().performClick()
        rule.onNodeWithTag("auto_backup_mode-REMIND").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("auto_backup_folder").assertDoesNotExist()
        rule.onNodeWithTag("auto_backup_password").assertDoesNotExist()
        rule.onNodeWithTag("auto_backup_copies").assertDoesNotExist()
        rule.onNodeWithTag("auto_backup_frequency").assertExists()
    }

    @Test
    fun `export asks for a password before writing`() {
        showBackupScreen()
        rule.onNodeWithTag("backup-export-action").performClick()
        rule.onNodeWithText("Encrypt backup").assertExists()
        rule.onNodeWithTag("backupPassword").assertExists()
        rule.onNodeWithTag("backupPasswordConfirm").assertExists()
    }

    @Test
    fun `export password gate survives state restoration`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sources = FullBackupSources.local(ctx, File(ctx.filesDir, "scratch-backup-export-restore"))
        @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
        val tester = StateRestorationTester(rule)
        tester.setContent { BackupScreen(onBack = {}, sources = sources) }
        rule.onNodeWithTag("backup-export-action").performClick()

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Encrypt backup").assertExists()
        rule.onNodeWithTag("backupPassword").assertExists()
        rule.onNodeWithTag("backupPasswordConfirm").assertExists()
    }

    @Test
    fun `restore password gate survives state restoration`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.fromFile(
            File(ctx.cacheDir, "invalid-backup-${System.nanoTime()}.fbk").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
        )
        val sources = FullBackupSources.local(ctx, File(ctx.filesDir, "scratch-backup-restore-gate"))
        @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
        val tester = StateRestorationTester(rule)
        tester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickerOwner(uri)) {
                BackupScreen(onBack = {}, sources = sources)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("backup-restore-action").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("backupPassword").fetchSemanticsNodes().isNotEmpty()
        }

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("backupPassword").assertExists()
        rule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `mode switch reveals the weekly row through an intermediate animation frame`() {
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.OFF)
        showBackupScreen()
        rule.onNodeWithTag("auto_backup_mode").performScrollTo()
        rule.onNodeWithTag("backup-restore-action").performScrollTo()
        val initialTop = rule.onNodeWithTag("backup-restore-action")
            .fetchSemanticsNode().boundsInRoot.top

        rule.onNodeWithTag("auto_backup_mode").performClick()
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.onNodeWithTag("auto_backup_mode-REMIND").performClick()
            sampleTop("backup-restore-action")
        } finally {
            rule.mainClock.autoAdvance = true
        }

        val settled = tops.last()
        assertTrue(
            "the transfer section must move down (initial=$initialTop settled=$settled)",
            settled > initialTop + 1f,
        )
        assertTrue(
            "the push must pass through an intermediate frame (samples=$tops)",
            tops.any { it > initialTop + 0.5f && it < settled - 0.5f },
        )
        rule.onNodeWithTag("auto_backup_frequency").assertExists()
    }

    private fun pickerOwner(uri: Uri): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, uri)
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    }
}
