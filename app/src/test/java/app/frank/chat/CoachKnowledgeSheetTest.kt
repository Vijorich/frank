package app.frank.chat

import app.frank.todayNoonIso

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.DietStyle
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.nutrition.TestRepos
import app.frank.personas.Persona
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoachKnowledgeSheetTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val healthStore = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val nutritionRepo = TestRepos.nutrition()
        val deps = ContextInfoSheetDeps(
            runtime = testChatRuntime(
                ctx = ctx,
                healthProfileRepo = healthStore,
                nutritionRepo = nutritionRepo,
            ),
        )
    }

    private fun show(fixture: Fixture, deps: ContextInfoSheetDeps = fixture.deps) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CoachKnowledgeSheet(
                    onDismiss = {},
                    onOpenProfile = {},
                    onOpenGoals = {},
                    onOpenMemory = {},
                    onOpenContextInfo = {},
                    deps = deps,
                )
            }
        }
    }

    private fun showWithCallbacks(
        fixture: Fixture,
        onOpenProfile: () -> Unit = {},
        onOpenGoals: () -> Unit = {},
        onOpenMemory: () -> Unit = {},
    ) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CoachKnowledgeSheet(
                    onDismiss = {},
                    onOpenProfile = onOpenProfile,
                    onOpenGoals = onOpenGoals,
                    onOpenMemory = onOpenMemory,
                    onOpenContextInfo = {},
                    deps = fixture.deps,
                )
            }
        }
    }

    @Test
    fun `empty stores hide data sections but blocks remain`() {
        val fixture = Fixture()
        show(fixture)
        rule.onNodeWithTag("knowledgeSheet").assertIsDisplayed()
        rule.onNodeWithTag("knowledgeSectionProfile").assertDoesNotExist()
        rule.onNodeWithTag("knowledgeSectionGoals").assertDoesNotExist()
        rule.onNodeWithTag("knowledgeSectionMemory").assertDoesNotExist()
        rule.onNodeWithTag("knowledgeSectionBlocks").assertIsDisplayed()
    }

    @Test
    fun `profile values render with labels`() {
        val fixture = Fixture()
        fixture.healthStore.update {
            HealthProfile(
                name = "Ann",
                birthDateIso = java.time.LocalDate.now().minusYears(30).toString(),
                heightCm = 170f,
                sex = Sex.FEMALE,
                goalDirection = GoalDirection.LOSE,
                dietStyle = DietStyle.VEGETARIAN,
                allergies = listOf("peanuts", "latex"),
            )
        }
        show(fixture)
        rule.onNodeWithTag("knowledgeSectionProfile").assertIsDisplayed()
        rule.onNodeWithText("Ann").assertExists()
        rule.onNodeWithText("30").assertExists()
        rule.onNodeWithText("Female").assertExists()
        rule.onNodeWithText("Vegetarian").assertExists()
        rule.onNodeWithText("peanuts, latex").assertExists()
    }

    @Test
    fun `profile height and weight follow the unit settings`() {
        val fixture = Fixture()
        fixture.healthStore.update { HealthProfile(name = "Ann", heightCm = 170f) }
        fixture.nutritionRepo.logWeight(70_000.0, todayNoonIso())
        // Pin the units: the app default follows the locale (en-US = in/lb), and this
        // test is about the sheet honouring the SETTING, not about that default.
        fixture.nutritionRepo.updateSettings { it.copy(lengthUnit = "cm", weightUnit = "kg") }
        show(fixture)
        rule.onNodeWithText("170 cm").assertExists()
        rule.onNodeWithText("70 kg").assertExists()

        // The rows read the settings and weight flows, so a switch to imperial
        // re-renders them without reopening the sheet.
        fixture.nutritionRepo.updateSettings { it.copy(lengthUnit = "in", weightUnit = "lb") }
        rule.waitForIdle()
        rule.onNodeWithText("5'7\"").assertExists()
        rule.onNodeWithText("154.3 lb").assertExists()
    }

    @Test
    fun `goals section renders set goals`() {
        val fixture = Fixture()
        fixture.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0, dailyProteinG = 120.0) }
        show(fixture)
        rule.onNodeWithTag("knowledgeSectionGoals").assertIsDisplayed()
        rule.onNodeWithText("Daily calories").assertIsDisplayed()
        rule.onNodeWithText("2000 kcal").assertIsDisplayed()
        rule.onNodeWithText("120 g").assertIsDisplayed()
    }

    @Test
    fun `memory shows count and at most ten facts`() {
        val fixture = Fixture()
        repeat(12) { fixture.nutritionRepo.addMemory("Fact number $it", createdByUser = false) }
        show(fixture)
        rule.onNodeWithTag("knowledgeSectionMemory").assertIsDisplayed()
        rule.onNodeWithText("12 facts").assertExists()
        rule.onNodeWithTag("knowledgeFact0").assertExists()
        rule.onNodeWithTag("knowledgeFact9").assertExists()
        rule.onNodeWithTag("knowledgeFact10").assertDoesNotExist()
    }

    @Test
    fun `section actions invoke callbacks exactly once`() {
        val fixture = Fixture()
        fixture.healthStore.update { it.copy(name = "Ann") }
        fixture.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) }
        fixture.nutritionRepo.addMemory("Loves cooking")
        var profileCalls = 0
        var goalsCalls = 0
        var memoryCalls = 0
        showWithCallbacks(
            fixture,
            onOpenProfile = { profileCalls++ },
            onOpenGoals = { goalsCalls++ },
            onOpenMemory = { memoryCalls++ },
        )
        rule.onNodeWithTag("knowledgeEditProfile").performClick()
        rule.onNodeWithTag("knowledgeEditGoals").performClick()
        rule.onNodeWithTag("knowledgeManageMemory").performClick()
        assertEquals(1, profileCalls)
        assertEquals(1, goalsCalls)
        assertEquals(1, memoryCalls)
    }

    @Test
    fun `active persona row shows the current default`() {
        val fixture = Fixture()
        show(fixture)
        rule.onNodeWithTag("knowledgeActivePersona").assertIsDisplayed()
        rule.onNodeWithText("🥗 Frank").assertExists()
    }

    @Test
    fun `BMI row renders when height and latest weight are available`() {
        val fixture = Fixture()
        fixture.healthStore.update { HealthProfile(name = "Ann", heightCm = 170f) }
        fixture.nutritionRepo.logWeight(70_000.0, todayNoonIso())
        fixture.nutritionRepo.updateSettings { it.copy(lengthUnit = "cm", weightUnit = "kg") }
        show(fixture)
        rule.onNodeWithTag("knowledgeBmi").assertExists()
        rule.onNodeWithText("24.2").assertExists()
    }

    @Test
    fun `chat persona id resolves the sheet's persona over the current default`() {
        val fixture = Fixture()
        val repo = fixture.deps.runtime.personaRepo
        val current = Persona(name = "Current", emoji = "🥗", systemPrompt = "current")
        val chat = Persona(name = "Chat Coach", emoji = "🎯", systemPrompt = "chat")
        repo.store.upsert(current)
        repo.store.upsert(chat)
        repo.select(current.id)
        show(fixture, fixture.deps.copy(chatPersonaId = chat.id))
        rule.onNodeWithText("🎯 Chat Coach").assertExists()
    }

    @Test
    fun `without a chat persona the sheet shows the current default selection`() {
        val fixture = Fixture()
        val repo = fixture.deps.runtime.personaRepo
        val current = Persona(name = "Current", emoji = "🥗", systemPrompt = "current")
        repo.store.upsert(current)
        repo.select(current.id)
        show(fixture)
        rule.onNodeWithText("🥗 Current").assertExists()
    }
}
