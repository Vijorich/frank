package app.frank.health

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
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
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.TestRepos
import app.frank.settings.UiPrefs
import app.frank.todayNoonIso
import app.frank.ui.FrankTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HealthScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun uiPrefs(): UiPrefs =
        UiPrefs(ApplicationProvider.getApplicationContext())

    private fun deps(): HealthScreenDeps =
        HealthScreenDeps(
            HealthProfileRepository(TestStores.health(TestDb.inMemory())),
            // Water tracking on: this suite covers the hub's water row and dialog.
            TestRepos.nutrition()
                .apply { updateSettings { it.copy(waterTrackingEnabled = true) } },
            uiPrefs(),
        )

    /** Fresh deps pair for the profile-detail tests below (kept as one helper so
     *  both repos share a db per test, like the hub tests above). */
    private fun profileDeps(): ProfileDetailScreenDeps {
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val nutritionRepo = TestRepos.nutrition()
        return ProfileDetailScreenDeps(profileRepo, nutritionRepo, uiPrefs())
    }

    private fun setProfileScreen(
        d: ProfileDetailScreenDeps,
        onGoals: () -> Unit = {},
    ) {
        rule.setContent {
            ProfileDetailScreen(
                onBack = {},
                onOpenGoals = onGoals,
                deps = d,
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `hub shows the health sections`() {
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = deps(),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Profile").assertExists()
        rule.onNodeWithText("Goals").assertExists()
        rule.onNodeWithText("Body").assertExists()
        // Fresh state, nothing logged and no goals: the hub starts at its
        // sections — no hero, no goal-prompt card, no water row.
        rule.onNodeWithTag("health-goal-prompt").assertDoesNotExist()
        rule.onNodeWithTag("health-hero").assertDoesNotExist()
        rule.onNodeWithTag("healthWaterRow").assertDoesNotExist()
        rule.onNodeWithText("Analytics").assertExists()
        rule.onNodeWithText("Menu plan").assertExists()
        rule.onNodeWithText("Shopping list").assertExists()
        rule.onNodeWithText("Recipes").assertExists()
        rule.onNodeWithText("Health Connect").assertExists()
        rule.onNodeWithText("Fridge").assertDoesNotExist()
    }

    @Test
    fun `water tracking off hides the hub row even with water logged`() {
        // Water is opt-in: the hub row is a tracking surface, so a fresh repo
        // (tracking off) shows neither the row nor the sheet.
        val d = HealthScreenDeps(
            HealthProfileRepository(TestStores.health(TestDb.inMemory())),
            TestRepos.nutrition(),
            uiPrefs(),
        )
        d.nutritionRepo.setGoals { it.copy(dailyWaterMl = 2000) }
        d.nutritionRepo.logWater(1200, todayNoonIso(), "w1")
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("healthWaterRow").assertDoesNotExist()
    }

    @Test
    fun `goals row opens the goals editor and shows the calorie goal`() {
        val d = deps()
        d.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) }
        var goalsOpened = 0
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = { goalsOpened++ },
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("health-goals-row").assertTextContains("2000 kcal", substring = true)
        rule.onNodeWithText("Goals").performScrollTo().performClick()
        assertEquals(1, goalsOpened)
    }

    @Test
    fun `a zero calorie goal renders as no goal`() {
        val d = deps()
        d.nutritionRepo.setGoals { it.copy(dailyCalories = 0.0) }
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("health-hero").assertDoesNotExist()
        rule.onNodeWithTag("health-goals-row").assertTextContains("No calorie goal set", substring = true)
        rule.onAllNodesWithText("0 kcal", substring = true).assertCountEquals(0)
    }

    @Test
    fun `hero shows today's total and calorie goal`() {
        val d = deps()
        d.nutritionRepo.setGoals { it.copy(dailyCalories = 2504.0) }
        d.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal",
                mealType = "lunch",
                calories = 100.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        // The view model seeds an empty today and re-emits from the store flow;
        // the hero renders instantly now, so await the real totals before asserting.
        rule.waitUntil(5_000) {
            runCatching {
                rule.onNodeWithTag("health-hero")
                    .assertTextContains("100", substring = true)
            }.isSuccess
        }
        rule.onNodeWithTag("health-hero").assertTextContains("100", substring = true)
        rule.onNodeWithTag("health-hero").assertTextContains("2504 kcal", substring = true)
    }

    @Test
    fun `tapping the hero opens the diary`() {
        var opened = 0
        val d = deps()
        d.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) }
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = { opened++ },
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("health-hero").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `water row under the hero opens the water sheet`() {
        val d = deps()
        d.nutritionRepo.setGoals { it.copy(dailyWaterMl = 2000) }
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("healthWaterRow").performClick()
        rule.onNodeWithTag("waterSheet").assertExists()
    }

    @Test
    fun `unnamed profile hides the greeting`() {
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = deps(),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("healthGreeting").assertDoesNotExist()
        rule.onNodeWithText("Health").assertExists()
    }

    @Test
    fun `named profile shows the greeting in the top app bar`() {
        val d = deps()
        d.profileRepo.update { it.copy(name = "Alex") }
        rule.setContent {
            HealthScreen(
                onOpenProfile = {},
                onOpenGoals = {},
                onOpenMeasurements = {},
                onOpenNutrition = {},
                onOpenAnalytics = {},
                deps = d,
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            runCatching { rule.onNodeWithTag("healthGreeting").assertExists() }.isSuccess
        }
        rule.onNodeWithTag("healthGreeting")
            .assertTextContains("Alex", substring = true)
        // No monogram avatar in the greeting: the profile tile owns the avatar.
        rule.onAllNodesWithText("A").assertCountEquals(0)
        rule.onNodeWithTag("healthProfileAvatar", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `greeting uses the period from the diary clock`() {
        val state = HealthUiState(
            profileName = "Alex",
            settings = NutritionSettings(timezone = "UTC"),
        )
        rule.setContent {
            FrankTheme {
                HealthContent(
                    state = state,
                    onOpenProfile = {},
                    onOpenGoals = {},
                    onOpenMeasurements = {},
                    onOpenNutrition = {},
                    onOpenAnalytics = {},
                    now = { Instant.parse("2026-06-01T07:00:00Z") },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("healthGreeting").assertTextEquals("Good morning, Alex")
    }

    @Test
    fun `profile detail renders the three sections without sliders`() {
        setProfileScreen(profileDeps())
        rule.onNodeWithTag("profile-section-basics").assertIsDisplayed()
        rule.onNodeWithTag("profile-section-body").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("profile-section-food").performScrollTo().assertIsDisplayed()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(0)
    }

    @Test
    fun `profile avatar row shows avatar left, name right and photo actions in the menu`() {
        var picked = 0
        var removed = 0
        val state = ProfileDetailUiState(
            profile = app.frank.health.HealthProfile(name = "Ada"),
            avatarJpegBase64 = "abc",
        )
        rule.setContent {
            FrankTheme {
                ProfileDetailContent(
                    state = state,
                    zone = java.time.ZoneId.of("UTC"),
                    onPickAvatar = { picked++ },
                    onRemoveAvatar = { removed++ },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("profileAvatar").assertExists().assertHasNoClickAction()
        rule.onNodeWithTag("profileAvatarName").assertTextEquals("Ada")
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Edit name").assertExists()
        rule.onNodeWithText("Change photo").assertExists()
        rule.onNodeWithText("Remove photo").performClick()
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Change photo").performClick()
        assertEquals(1, picked)
        assertEquals(1, removed)
    }

    @Test
    fun `generated avatar shows name and offers edit and choose in the menu`() {
        var picked = 0
        val state = ProfileDetailUiState(profile = app.frank.health.HealthProfile(name = "Ada"))
        rule.setContent {
            FrankTheme {
                ProfileDetailContent(
                    state = state,
                    zone = java.time.ZoneId.of("UTC"),
                    onPickAvatar = { picked++ },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("profileAvatar").assertExists().assertHasNoClickAction()
        rule.onNodeWithTag("profileAvatarName").assertTextEquals("Ada")
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Edit name").assertExists()
        rule.onNodeWithText("Choose photo").performClick()
        assertEquals(1, picked)
    }

    @Test
    fun `profile detail renders the stored height`() {
        val d = profileDeps()
        d.profileRepo.update { it.copy(heightCm = 175f) }
        d.nutritionRepo.updateSettings { it.copy(lengthUnit = "cm") }
        setProfileScreen(d)
        // The read-only trigger is the merged TalkBack node: "Height: 175 cm".
        rule.onNodeWithContentDescription("175 cm", substring = true)
            .performScrollTo()
            .assertExists()
    }

    @Test
    fun `profile weight opens the record dialog and saves a measurement`() {
        val d = profileDeps()
        setProfileScreen(d)

        // The seed row's dialog is the plain ruler: no date or time, Save logs
        // "now"; the unset weight starts at the typical-adult grip.
        rule.onNodeWithTag("weight-trigger").performScrollTo().performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.0")
        rule.onNodeWithTag("weight-ruler-value").performClick()
        rule.onNodeWithTag("weight-ruler-value").performTextReplacement("70.1")
        rule.onNodeWithText("Save").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.nutritionRepo.weight.value.isNotEmpty() }
        assertEquals(70_100.0, d.nutritionRepo.weight.value.single().weightG, 0.0)
    }

    @Test
    fun `edit name menu opens the dialog and saves the updated name`() {
        val d = profileDeps()
        setProfileScreen(d)
        rule.onNodeWithTag("profileAvatarMenu").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Edit name").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("profileEditNameField").performTextInput("Alex")
        rule.onNodeWithTag("profileEditNameSave").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { d.profileRepo.profile.value.name == "Alex" }
        rule.waitForIdle()
        rule.onNodeWithTag("profileAvatarName").assertTextEquals("Alex")
    }

    @Test
    fun `diet style dropdown writes the profile`() {
        val d = profileDeps()
        setProfileScreen(d)
        // Read-only selector row: the label and value live in the row's content
        // description, not in a text node (the field leaves the a11y tree).
        rule.onNodeWithContentDescription("Dietary restrictions", substring = true)
            .performScrollTo()
            .performClick()
        rule.onNodeWithText("Vegan").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.profileRepo.profile.value.dietStyle == DietStyle.VEGAN
        }
    }

    @Test
    fun `goal row shows the direction and target and opens the goals editor`() {
        val d = profileDeps()
        d.profileRepo.update { it.withGoal(GoalDirection.LOSE) }
        d.nutritionRepo.setGoals { it.copy(targetWeightG = 75_000.0) }
        var opened = 0
        setProfileScreen(d, onGoals = { opened++ })
        // The link row's spoken value is "Goal: <direction> · target <weight>".
        rule.onNodeWithContentDescription("Goal: Lose", substring = true)
            .performScrollTo()
            .assertExists()
        rule.onNodeWithContentDescription("target 75 kg", substring = true).assertExists()
        rule.onNodeWithTag("profile-goal-row").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `list editor adds an allergy chip into the store`() {
        val d = profileDeps()
        setProfileScreen(d)
        // All four list editors share the field tag and the Add button; the
        // allergies editor is the first by layout order.
        rule.onAllNodesWithTag("profileListField")[0].performScrollTo()
        rule.onAllNodesWithTag("profileListField")[0].performTextInput("peanuts")
        rule.onAllNodesWithText("Add")[0].performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.profileRepo.profile.value.allergies == listOf("peanuts")
        }
    }

    @Test
    fun `list editor chip tap removes the value`() {
        val d = profileDeps()
        d.profileRepo.update { it.copy(allergies = listOf("peanuts")) }
        setProfileScreen(d)
        rule.onNodeWithText("peanuts").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.profileRepo.profile.value.allergies.isEmpty()
        }
    }

    @Test
    fun `list editor stops at the shared item bound`() {
        val d = profileDeps()
        d.profileRepo.update { it.copy(allergies = List(MAX_PROFILE_LIST) { "item$it" }) }
        setProfileScreen(d)

        rule.onAllNodesWithTag("profileListField")[0].performScrollTo()
        rule.onNodeWithText("Limit reached: $MAX_PROFILE_LIST items").assertExists()
        rule.onAllNodesWithTag("profileListField")[0].assertIsNotEnabled()
        rule.onAllNodesWithText("Add")[0].assertIsNotEnabled()
    }
}
