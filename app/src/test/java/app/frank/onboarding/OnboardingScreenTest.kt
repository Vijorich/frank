package app.frank.onboarding

import app.frank.todayNoonIso

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalActivity
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.models.ModelSelection
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.nutrition.WeightStats
import app.frank.providers.AddProviderUiState
import app.frank.providers.AddProviderViewModel
import app.frank.providers.ProvidersScreenDeps
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.UiPrefs
import app.frank.settings.UiPrefsSnapshot
import app.frank.ui.FrankTheme
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class OnboardingScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture(
        seedProfile: Boolean = true,
        nutritionFault: (() -> Unit)? = null,
        profileFault: (() -> Unit)? = null,
        onExit: () -> Unit = {},
    ) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val uiPrefs = UiPrefs(ctx).apply { replaceAll(UiPrefsSnapshot()) }
        val repo: NutritionRepository
        val profileRepo: HealthProfileRepository
        val deps: OnboardingScreenDeps
        val providerVm: AddProviderViewModel

        init {
            repo = TestRepos.nutrition(faultInjector = nutritionFault)
            profileRepo = HealthProfileRepository(
                TestStores.health(TestDb.inMemory(), faultInjector = profileFault)
            )
            if (seedProfile) {
                profileRepo.update {
                    it.copy(
                        name = "Alex",
                        birthDateIso = LocalDate.now().minusYears(30).toString(),
                        sex = app.frank.health.Sex.MALE,
                        heightCm = 175f,
                        // 80 kg @ 175 cm reads as overweight, so the BMI preselect
                        // would force "Lose"; these tests pin Maintain-direction
                        // suggestion numbers and seed the direction explicitly.
                        goalDirection = app.frank.health.GoalDirection.MAINTAIN,
                        activityLevel = app.frank.health.ActivityLevel.SEDENTARY,
                    )
                }
                repo.logWeight(80_000.0, todayNoonIso())
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            deps = OnboardingScreenDeps(
                registry = ConnectionRegistry(
                    ProviderStore(ctx, fileName = "onb-screen-test-providers-${System.nanoTime()}"),
                    ObfuscatedKeyVault(ctx),
                    ConnectionValidator(),
                    scope,
                ),
                modelSelection = ModelSelection(ctx),
                healthProfileRepo = profileRepo,
                nutritionRepo = repo,
                uiPrefs = uiPrefs,
                exit = { onExit() },
            )
            providerVm = AddProviderViewModel(ProvidersScreenDeps(deps.registry, deps.modelSelection))
        }

        fun copyDeps(exit: (Context) -> Unit = { }): OnboardingScreenDeps =
            OnboardingScreenDeps(
                registry = deps.registry,
                modelSelection = deps.modelSelection,
                healthProfileRepo = profileRepo,
                nutritionRepo = repo,
                uiPrefs = uiPrefs,
                exit = exit,
            )
    }

    private fun awaitText(text: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNoTag(tag: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun setContent(
        fx: Fixture,
        onDone: () -> Unit = {},
    ) {
        rule.setContent {
            OnboardingScreen(onDone = onDone, deps = fx.deps, providerVm = fx.providerVm)
        }
    }

    private fun clickNextAwait(tag: String) {
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag(tag)
        rule.waitForIdle()
    }

    private fun Fixture.seedRequiredProfile() {
        profileRepo.update {
            it.copy(
                name = "Alex",
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = app.frank.health.Sex.MALE,
                heightCm = 175f,
                activityLevel = app.frank.health.ActivityLevel.SEDENTARY,
            )
        }
        repo.logWeight(80_000.0, todayNoonIso())
    }

    private fun advanceToGoals(fx: Fixture) {
        setContent(fx)
        clickNextAwait("onb-weight-unit") // You -> Body
        clickNextAwait("profileListField") // Body -> Food
        rule.onNodeWithTag("wizard-next").performClick() // Food -> Goals
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
    }

    private fun advanceToProvider(fx: Fixture) {
        advanceToGoals(fx)
        rule.onNodeWithTag("wizard-skip-step").performClick() // Goals -> Provider
        awaitTag("wizard-ai-toggle")
        rule.waitForIdle()
    }

    private fun advanceFromProviderToWelcome(fx: Fixture) {
        awaitTag("wizard-ai-toggle")
        rule.onNodeWithTag("wizard-skip-step").performClick() // Provider -> Appearance
        awaitTag("onb-theme-row")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-welcome")
        rule.waitForIdle()
    }

    private fun advanceToAppearance(fx: Fixture) {
        advanceToProvider(fx)
        rule.onNodeWithTag("wizard-skip-step").performClick() // Provider -> Appearance
        awaitTag("onb-theme-row")
    }

    private fun advanceToWelcome(fx: Fixture) {
        advanceToAppearance(fx)
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-welcome")
        rule.waitForIdle()
    }

    @Test
    fun `first screen is profile with restore and continue and no skip or back`() {
        val fx = Fixture()
        setContent(fx)
        assertEquals("Step 1 of 7", progressStateDescription())
        val title = rule.onNodeWithText("About you").fetchSemanticsNode()
        assertTrue(title.config.contains(SemanticsProperties.Heading))
        rule.onNodeWithTag("wizard-next").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("wizard-next").assertTextEquals("Continue")
        rule.onNodeWithTag("wizard-restore-backup").assertIsDisplayed()
        rule.onNodeWithTag("wizard-start-defaults").assertDoesNotExist()
        rule.onNodeWithTag("wizard-back").assertDoesNotExist()
        rule.onNodeWithTag("wizard-skip-step").assertDoesNotExist()
    }

    @Test
    fun `continue waits for name birth date and sex on the first screen`() {
        val fx = Fixture(seedProfile = false)
        setContent(fx)
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update { it.copy(name = "Alex") }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update {
            it.copy(birthDateIso = LocalDate.now().minusYears(30).toString())
        }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update { it.copy(sex = app.frank.health.Sex.UNSPECIFIED) }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update { it.copy(sex = app.frank.health.Sex.MALE) }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsEnabled()
    }

    @Test
    fun `next waits for height weight and activity on the body screen`() {
        val fx = Fixture(seedProfile = false)
        fx.profileRepo.update {
            it.copy(
                name = "Alex",
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = app.frank.health.Sex.MALE,
            )
        }
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update { it.copy(heightCm = 175f) }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.profileRepo.update { it.copy(activityLevel = app.frank.health.ActivityLevel.SEDENTARY) }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        fx.repo.logOnboardingWeight(80_000.0, todayNoonIso())
        rule.waitUntil(timeoutMillis = 5_000) { fx.repo.weight.value.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-next").assertIsEnabled()
    }

    @Test
    fun `the first step offers restore-from-backup and it targets the backup route`() {
        val fx = Fixture()
        setContent(fx)
        app.frank.nav.AppDeepLinks.consumePending()
        rule.onNodeWithTag("wizard-restore-backup").performClick()
        assertEquals(
            app.frank.nav.AppDeepLinks.Target.Backup,
            app.frank.nav.AppDeepLinks.consumePending(),
        )
    }

    @Test
    fun `the restore affordance disappears after the first screen`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        rule.onNodeWithTag("wizard-restore-backup").assertDoesNotExist()
        rule.onNodeWithTag("wizard-back").assertIsDisplayed()
    }

    @Test
    fun `optional pages advance without optional data and gated pages keep explicit skips`() {
        val fx = Fixture(seedProfile = false).also { it.seedRequiredProfile() }
        setContent(fx)
        clickNextAwait("onb-weight-unit") // You -> Body
        clickNextAwait("profileListField") // Body -> Food
        rule.onNodeWithTag("wizard-next").performClick() // Food -> Goals
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        rule.onNodeWithTag("wizard-skip-step").assertIsDisplayed().performClick()
        awaitTag("wizard-ai-toggle")
        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        rule.onNodeWithTag("wizard-skip-step").assertIsDisplayed().performClick()
        awaitTag("onb-theme-row")
        rule.onNodeWithTag("wizard-skip-step").assertDoesNotExist()
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-welcome")
        assertEquals("Alex", fx.profileRepo.profile.value.name)
        assertNull(fx.repo.goals.value.dailyCalories)
    }

    @Test
    fun `goals skip after entry never commits seeded suggestions`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("2098")
        assertNull(fx.repo.goals.value.dailyCalories)
        rule.onNodeWithTag("wizard-skip-step").performClick()
        advanceFromProviderToWelcome(fx)
        assertNull(fx.repo.goals.value.dailyCalories)
    }

    @Test
    fun `back from goals never commits and the draft survives inside the wizard`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("2098")
        rule.onNodeWithTag("wizard-back").performClick()
        awaitTag("profileListField") // back to Food
        assertNull(fx.repo.goals.value.dailyCalories)
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("2098")
        assertNull(fx.repo.goals.value.dailyCalories)
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-ai-toggle")
        assertEquals(2098.0, fx.repo.goals.value.dailyCalories!!, 0.0)
        assertNull(fx.repo.goals.value.targetWeightG)
        assertNull(fx.repo.goals.value.weeklyWeightChangeKg)
    }

    @Test
    fun `completion waits for both writers and retry finishes onboarding`() {
        val armed = AtomicBoolean(false)
        var exited = false
        var done = false
        val fx = Fixture(
            nutritionFault = { if (armed.get()) throw IOException("nutrition write failed") },
            profileFault = { if (armed.get()) throw IOException("profile write failed") },
            onExit = { exited = true },
        )
        rule.setContent {
            OnboardingScreen(onDone = { done = true }, deps = fx.deps, providerVm = fx.providerVm)
        }
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("2098")
        armed.set(true)
        fx.profileRepo.update { it.copy(heightCm = 176f) }
        rule.onNodeWithTag("wizard-next").performClick() // Goals -> Provider (commits draft)
        awaitTag("wizard-ai-toggle")
        advanceFromProviderToWelcome(fx)

        rule.onNodeWithTag("wizard-start").performClick()
        awaitTag("onboarding-write-failed")
        assertFalse(done)
        assertFalse(exited)
        assertTrue(fx.repo.lastWriteFailed.value)
        assertTrue(fx.profileRepo.lastWriteFailed.value)

        armed.set(false)
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { done }
        assertTrue(exited)
        assertFalse(fx.repo.lastWriteFailed.value)
        assertFalse(fx.profileRepo.lastWriteFailed.value)
    }

    @Test
    fun `final welcome step exposes a heading and replaces the review card`() {
        val fx = Fixture()
        advanceToWelcome(fx)

        val title = rule.onNodeWithText("Welcome to Frank").fetchSemanticsNode()
        assertTrue(title.config.contains(SemanticsProperties.Heading))
        rule.onNodeWithTag("wizard-welcome").assertIsDisplayed()
        rule.onNodeWithTag("wizard-review-panel").assertDoesNotExist()
        rule.onNodeWithText("This is your Frank").assertDoesNotExist()
    }

    @Test
    fun `opting out of AI opens the provider gate and continues to appearance`() {
        val fx = Fixture()
        advanceToProvider(fx)

        rule.onNodeWithTag("wizard-next").assertIsNotEnabled()
        rule.onNodeWithTag("wizard-skip-step").assertIsDisplayed()
        rule.onNodeWithTag("wizard-ai-toggle").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { !fx.uiPrefs.aiFeaturesEnabled.value }
        rule.waitForIdle()

        assertFalse(fx.uiPrefs.aiFeaturesEnabled.value)
        rule.onNodeWithTag("wizard-next").assertIsEnabled()
        rule.onNodeWithTag("wizard-skip-step").assertDoesNotExist()
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("onb-theme-row")
    }

    @Test
    fun `appearance leads straight to welcome with no reminders or kitchen controls`() {
        val fx = Fixture()
        advanceToAppearance(fx)
        rule.onNodeWithTag("wizard-kitchen-tools").assertDoesNotExist()
        rule.onNodeWithTag("wizard-cadence-off").assertDoesNotExist()
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-welcome")
    }

    @Test
    fun `profile title exposes heading semantics`() {
        val fx = Fixture()
        setContent(fx)
        val title = rule.onNodeWithText("About you").fetchSemanticsNode()
        assertTrue(title.config.contains(SemanticsProperties.Heading))
    }

    @Test
    fun `back never overwrites stored goals while the form is invalid`() {
        val fx = Fixture()
        fx.repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("1800")
        rule.onNodeWithText("1800").performTextInput("x")
        rule.onNodeWithTag("wizard-back").performClick()
        awaitTag("profileListField")
        assertEquals(1800.0, fx.repo.goals.value.dailyCalories!!, 0.0)
    }

    @Test
    fun `picking a goal direction reveals and hides the target weight live`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        rule.onNodeWithTag("goal-target-weight-row").assertDoesNotExist()
        rule.onNodeWithContentDescription("Goal", substring = true).performClick()
        rule.onNodeWithText("Lose").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("goal-target-weight-row").assertIsDisplayed()
        rule.onNodeWithText("Slower").assertIsDisplayed()
        rule.onNodeWithContentDescription("Goal", substring = true).performClick()
        rule.onNodeWithText("Maintain").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("goal-target-weight-row").assertDoesNotExist()
        rule.onNodeWithText("Slower").assertDoesNotExist()
    }

    private fun fixtureAt175Cm(weightG: Double): Fixture = Fixture(seedProfile = false).also { fx ->
        fx.profileRepo.update {
            it.copy(
                name = "Alex",
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = app.frank.health.Sex.MALE,
                heightCm = 175f,
                activityLevel = app.frank.health.ActivityLevel.SEDENTARY,
            )
        }
        fx.repo.logWeight(weightG, todayNoonIso())
    }

    @Test
    fun `goals page preselects Lose for an overweight BMI`() {
        val fx = fixtureAt175Cm(80_000.0)
        advanceToGoals(fx)
        rule.waitForIdle()
        assertEquals(
            app.frank.health.GoalDirection.LOSE,
            fx.profileRepo.profile.value.goalDirection,
        )
    }

    @Test
    fun `goals page preselects Maintain for a normal BMI`() {
        val fx = fixtureAt175Cm(70_000.0)
        advanceToGoals(fx)
        rule.waitForIdle()
        assertEquals(
            app.frank.health.GoalDirection.MAINTAIN,
            fx.profileRepo.profile.value.goalDirection,
        )
    }

    @Test
    fun `goals page preselects Gain for an underweight BMI`() {
        val fx = fixtureAt175Cm(50_000.0)
        advanceToGoals(fx)
        rule.waitForIdle()
        assertEquals(
            app.frank.health.GoalDirection.GAIN,
            fx.profileRepo.profile.value.goalDirection,
        )
    }

    @Test
    fun `food preferences follow body and goals follow food`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("profileListField")
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("profileListField").fetchSemanticsNodes().size >= 4
        }
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
    }

    @Test
    fun `onboarding weight edits replace the single draft entry`() {
        val fx = Fixture(seedProfile = false)
        fx.repo.logOnboardingWeight(80_000.0, todayNoonIso())
        fx.repo.logOnboardingWeight(82_400.0, todayNoonIso())

        assertEquals(1, fx.repo.weight.value.size)
        assertEquals(82_400.0, fx.repo.weight.value.single().weightG, 0.0)
    }

    @Test
    fun `body page weight dialog logs the wizard draft like the in-app editor`() {
        val fx = Fixture(seedProfile = false)
        fx.profileRepo.update {
            it.copy(
                name = "Alex",
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = app.frank.health.Sex.MALE,
            )
        }
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.0")
        assertEquals(0, fx.repo.weight.value.size)
        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.repo.weight.value.singleOrNull()?.weightG == 70_100.0
        }

        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.repo.weight.value.let { it.size == 1 && it.single().weightG == 70_200.0 }
        }
    }

    @Test
    fun `body page switches units and stores them in settings`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")

        rule.onNodeWithTag("onb-weight-unit").performClick()
        awaitText("Pounds")
        rule.onNodeWithText("Pounds").performClick()
        rule.waitForIdle()
        assertEquals("lb", fx.repo.settings.value.weightUnit)

        rule.onNodeWithTag("onb-length-unit").performClick()
        awaitText("Centimeters")
        rule.onNodeWithText("Centimeters").performClick()
        rule.waitForIdle()
        assertEquals("cm", fx.repo.settings.value.lengthUnit)
    }

    @Test
    fun `goals form survives a deps rebuild while composed`() {
        val fx = Fixture()
        var deps by mutableStateOf(fx.deps)
        rule.setContent { OnboardingScreen(onDone = {}, deps = deps, providerVm = fx.providerVm) }
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        awaitText("2098")
        deps = fx.copyDeps()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("2098").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `goals page exposes calculation inputs and body fat`() {
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")
        clickNextAwait("profileListField")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitText("Daily nutrition targets")
        rule.waitForIdle()
        rule.onNodeWithTag("goal-inputs").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("calc-bmr-method").assertDoesNotExist()

        rule.onNodeWithText("80").assertExists()
        rule.onNodeWithTag("goal-body-fat-row").performScrollTo().performClick()
        rule.onNodeWithTag("goal-body-fat-ruler-value").performClick()
        rule.onNodeWithTag("goal-body-fat-ruler-value").performTextReplacement("36.0")
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.repo.latestMeasurement(app.frank.nutrition.MetricKind.BODY_FAT) != null
        }
        assertEquals(
            360.0,
            fx.repo.latestMeasurement(app.frank.nutrition.MetricKind.BODY_FAT)!!.value,
            0.0
        )
        val fat = rule.onNodeWithTag("goal-field-fat")
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text
        assertTrue(fat.isNotEmpty())
        assertTrue("fat target should recalculate after body fat", fat != "80")
    }

    @Test
    fun `you avatar picker and remove update ui prefs and name updates profile`() {
        val fx = Fixture(seedProfile = false)
        val file = File(fx.ctx.cacheDir, "onboarding-avatar-test.jpg")
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val owner = pickerOwner(Uri.fromFile(file))
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                OnboardingScreen(onDone = {}, deps = fx.deps, providerVm = fx.providerVm)
            }
        }
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        awaitText("Choose photo")
        rule.onNodeWithText("Choose photo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.uiPrefs.avatarJpegBase64.value != null
        }
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        awaitText("Change photo")
        rule.onNodeWithText("Remove photo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.uiPrefs.avatarJpegBase64.value == null
        }
        rule.onNodeWithTag("profileNameField").performTextInput("Alex")
        rule.waitUntil(timeoutMillis = 5_000) {
            fx.profileRepo.profile.value.name == "Alex"
        }
    }

    @Test
    fun `appearance writes prefs immediately and hides palettes and amoled as required`() {
        val fx = Fixture()
        advanceToAppearance(fx)
        // Light theme hides the dark-only AMOLED row.
        rule.onNodeWithTag("onb-amoled-dark-row").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-ocean").performClick()
        awaitText("Ocean")
        assertEquals(ThemePalette.OCEAN, fx.uiPrefs.palette.value)
        rule.onNodeWithTag("onb-theme-row").performClick()
        awaitText("Dark")
        rule.onNodeWithText("Dark").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { fx.uiPrefs.theme.value == ThemeMode.DARK }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("onb-amoled-dark-row").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("onb-amoled-dark-row").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { fx.uiPrefs.amoledDark.value }
        assertTrue(fx.uiPrefs.amoledDark.value)
        rule.onNodeWithTag("onb-system-font-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { fx.uiPrefs.useSystemFont.value }
        rule.onNodeWithTag("onb-dynamic-color-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { fx.uiPrefs.useDynamicColor.value }
        rule.waitForIdle()
        assertTrue(fx.uiPrefs.useDynamicColor.value)
        assertEquals(ThemePalette.OCEAN, fx.uiPrefs.palette.value)
        // Wallpaper colors hide the fixed palette entirely; AMOLED stays usable
        // with the same single subtitle.
        rule.onNodeWithTag("paletteOption-forest").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-ocean").assertDoesNotExist()
        rule.onNodeWithTag("onb-amoled-dark-row")
            .performScrollTo()
            .assertIsEnabled()
            .assertIsOn()
        rule.onNodeWithText("Pure black surfaces").assertExists()
        // Back leaves the explicit visual selections applied.
        rule.onNodeWithTag("wizard-back").performClick()
        awaitNoTag("onb-theme-row")
        assertEquals(ThemePalette.OCEAN, fx.uiPrefs.palette.value)
        assertTrue(fx.uiPrefs.amoledDark.value)
        assertEquals(ThemeMode.DARK, fx.uiPrefs.theme.value)
    }

    private fun setContentWithGestureInput(
        fx: Fixture,
        onDone: () -> Unit = {},
    ): Pair<DirectNavigationEventInput, android.app.Activity> {
        var owner: NavigationEventDispatcherOwner? = null
        var host: android.app.Activity? = null
        rule.setContent {
            owner = LocalNavigationEventDispatcherOwner.current
            host = LocalActivity.current
            OnboardingScreen(onDone = onDone, deps = fx.deps, providerVm = fx.providerVm)
        }
        rule.waitForIdle()
        val input = DirectNavigationEventInput()
        rule.runOnIdle {
            requireNotNull(owner).navigationEventDispatcher.addInput(input)
        }
        return input to requireNotNull(host)
    }

    private fun gestureHalfway(input: DirectNavigationEventInput) {
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f))
            input.backProgressed(NavigationEvent(progress = 0.5f))
        }
        rule.waitForIdle()
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    private fun titleLefts(text: String): List<Float> =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().map { it.boundsInRoot.left }

    private fun progressStateDescription(): String = rule.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
    ).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    private fun progressTop(): Float = rule.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
    ).fetchSemanticsNode().boundsInRoot.top

    private fun progressValue(): Float = rule.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
    ).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    private fun pickerOwner(uri: Uri): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (contract is ActivityResultContracts.PickVisualMedia) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, uri as O)
                }
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    }

    @Test
    fun `a step change slides both bodies and interpolates progress without moving chrome`() {
        setAnimatorScale(1f)
        val fx = Fixture()
        setContent(fx)
        val progressBefore = progressTop()
        val oldProgress = progressValue()

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("wizard-next").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(48)

            val outgoingLefts = titleLefts("About you")
            val incomingLefts = titleLefts("Body")
            assertEquals("outgoing page body must still be composed mid-transition", 1, outgoingLefts.size)
            assertEquals("incoming page body must be composed mid-transition", 1, incomingLefts.size)
            assertTrue(
                "the bodies must sit on opposite sides ($outgoingLefts vs $incomingLefts)",
                abs(outgoingLefts.single() - incomingLefts.single()) > 1f,
            )
            assertEquals(
                "the progress chrome must not move with the step body",
                progressBefore,
                progressTop(),
                0.5f,
            )
            val targetProgress = 2f / 7f
            val intermediateProgress = progressValue()
            assertTrue(
                "progress must interpolate ($oldProgress -> $targetProgress, " +
                    "actual=$intermediateProgress)",
                intermediateProgress > oldProgress && intermediateProgress < targetProgress,
            )

            rule.mainClock.advanceTimeBy(2_000)
            assertTrue(rule.onAllNodesWithText("About you").fetchSemanticsNodes().isEmpty())
            assertEquals(targetProgress, progressValue(), 0.001f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `back reverses the step direction`() {
        setAnimatorScale(1f)
        val fx = Fixture()
        setContent(fx)
        clickNextAwait("onb-weight-unit")

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("wizard-back").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(48)

            val youLefts = titleLefts("About you")
            val bodyLefts = titleLefts("Body")
            assertEquals(1, youLefts.size)
            assertEquals(1, bodyLefts.size)
            // The outgoing body (Body) travels toward the end, to the right of incoming You.
            assertTrue(
                "outgoing body must sit right of incoming on back ($bodyLefts vs $youLefts)",
                bodyLefts.single() > youLefts.single(),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion changes the step and progress without spatial travel`() {
        setAnimatorScale(0f)
        try {
            val fx = Fixture()
            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT) {
                    OnboardingScreen(onDone = {}, deps = fx.deps, providerVm = fx.providerVm)
                }
            }
            rule.waitForIdle()
            val youLeft = titleLefts("About you").single()

            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("wizard-next").performClick()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                assertEquals(2f / 7f, progressValue(), 0.001f)
                val incomingLefts = titleLefts("Body")
                assertTrue(incomingLefts.isNotEmpty())
                assertTrue(
                    "reduced motion must not translate the incoming body ($incomingLefts)",
                    incomingLefts.all { abs(it - youLeft) < 0.5f },
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `committing back on the first wizard screen finishes the activity`() {
        val fx = Fixture()
        val (input, activity) = setContentWithGestureInput(fx)
        rule.onNodeWithTag("wizard-back").assertDoesNotExist()

        gestureHalfway(input)
        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("First-screen back must hand the gesture to the activity", activity.isFinishing)
    }

    @Test
    fun `committing back on a later wizard screen steps back instead of finishing`() {
        val fx = Fixture()
        val (input, activity) = setContentWithGestureInput(fx)
        clickNextAwait("onb-weight-unit")
        rule.onNodeWithTag("wizard-back").assertIsDisplayed()

        gestureHalfway(input)
        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertFalse("Step-back must not finish the activity", activity.isFinishing)
        rule.onNodeWithTag("wizard-back").assertDoesNotExist()
        awaitText("About you")
    }

    @Test
    fun `provider loading frame stays hidden during registry loading`() {
        var loading by mutableStateOf(true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ProviderStep(
                state = AddProviderUiState(),
                connections = emptyList(),
                registryLoading = loading,
            )
        }

        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag("onb-provider-loading").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading AI providers")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
        rule.onNodeWithTag("add_provider_kind").assertDoesNotExist()
        rule.onNodeWithTag("add_provider_connect").assertDoesNotExist()

        rule.runOnIdle { loading = false }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag("onb-provider-loading").assertDoesNotExist()
        rule.onNodeWithTag("add_provider_kind").assertIsDisplayed()
    }
}
