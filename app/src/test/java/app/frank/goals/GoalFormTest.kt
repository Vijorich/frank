package app.frank.goals

import app.frank.todayNoonIso

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
class GoalFormTest {

    private fun repos(): Pair<NutritionRepository, HealthProfileRepository> {
        val repo = TestRepos.nutrition()
        val profile = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profile.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now(repo.zone()).minusYears(30).toString(),
                sex = Sex.MALE,
                activityLevel = ActivityLevel.SEDENTARY
            )
        }
        return repo to profile
    }

    private fun form(): Pair<GoalForm, NutritionRepository> {
        val dir = File.createTempFile("goalform", "test").apply { delete(); mkdirs() }
        val (repo, profile) = repos()
        val today = LocalDate.now(repo.zone())
        repo.logWeight(
            80_000.0,
            LocalDateTime.of(today.minusDays(1), java.time.LocalTime.NOON).atZone(repo.zone())
                .toInstant().toString()
        )
        return GoalForm(repo, profile) { LocalDate.now(repo.zone()) } to repo
    }

    @Test
    fun `seeding an empty form applies maintenance suggestions`() {
        val (f, _) = form()
        f.seedIfEmpty()
        assertEquals("2098", f.calories)
    }

    @Test
    fun `saving cleared goals stops the editor from re-seeding them`() {
        val (repo, profile) = repos()
        fun openForm() = GoalForm(repo, profile) { LocalDate.now(repo.zone()) }

        // First session: a fresh app seeds suggestions, then the user wipes
        // every field and saves — exactly the flow that used to resurrect.
        val session = openForm()
        session.seedIfEmpty()
        session.calories = ""
        session.protein = ""
        session.carbs = ""
        session.fat = ""
        session.water = ""
        session.save()
        assertNull(repo.goals.value.dailyCalories)
        assertTrue(repo.goals.value.everSaved)

        // Reopening shows the stored emptiness; no suggestion refill.
        val reopened = openForm()
        reopened.seedIfEmpty()
        assertEquals("", reopened.calories)
        assertEquals("", reopened.water)
    }

    @Test
    fun `everSaved does not make goals non-empty`() {
        val savedButEmpty = NutritionGoals(everSaved = true)
        assertTrue(savedButEmpty.isEmpty)
        assertFalse(NutritionGoals(dailyCalories = 2000.0).isEmpty)
    }

    @Test
    fun `choosing lose defaults to a half-kilo week and re-suggests`() {
        val (f, _) = form()
        f.seedIfEmpty()
        f.selectDirection(GoalDirection.LOSE)
        assertEquals(0.5f, f.paceMagnitude, 1e-6f)
        assertEquals(1.0f, f.sliderMaxKg, 1e-6f)
        assertEquals("1672", f.calories)
        assertNull(f.targetWeightG)
    }

    @Test
    fun `a target date puts the slider on the derived pace and extends the range`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(7))
        assertEquals(4.0f, f.sliderMaxKg, 1e-6f)
        assertEquals(-4.0, f.actualPaceKg()!!, 1e-6)
        assertEquals(4.0f, f.paceForSlider(), 1e-6f)
        assertTrue(f.hasRiskyPace())
    }

    @Test
    fun `dragging the slider clears the date and keeps the extended range`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(7))
        f.setPace(2.0f)
        assertNull(f.targetDate)
        assertEquals(4.0f, f.sliderMaxKg, 1e-6f)
        assertEquals(-2.0, f.actualPaceKg()!!, 1e-6)
        assertTrue(f.hasRiskyPace())
        f.setPace(0.8f)
        assertEquals(4.0f, f.sliderMaxKg, 1e-6f)
        assertFalse(f.hasRiskyPace())
    }

    @Test
    fun `re-choosing a date re-derives pace and warning`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, null)
        f.setPace(0.8f)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(14))
        assertEquals(-2.0, f.actualPaceKg()!!, 1e-6)
        assertTrue(f.hasRiskyPace())
        assertEquals(2.0f, f.sliderMaxKg, 1e-6f)
    }

    @Test
    fun `a pace change overwrites manually edited fields`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.calories = "9999"
        f.setPace(0.8f)
        assertEquals("1672", f.calories)
    }

    @Test
    fun `save writes fields, target, date and the signed pace`() {
        val (f, repo) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, null)
        f.setPace(0.8f)
        f.save()
        assertEquals(76_000.0, repo.goals.value.targetWeightG!!, 0.0)
        assertNull(repo.goals.value.targetDateIso)
        assertEquals(-0.8, repo.goals.value.weeklyWeightChangeKg!!, 1e-9)
        assertEquals(1672.0, repo.goals.value.dailyCalories!!, 0.0)
    }

    @Test
    fun `maintaining clears the weight-goal trio`() {
        val (f, repo) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(7))
        f.selectDirection(GoalDirection.MAINTAIN)
        assertNull(f.targetWeightG)
        assertNull(f.targetDate)
        assertEquals(1.0f, f.sliderMaxKg, 1e-6f)
        f.save()
        assertNull(repo.goals.value.weeklyWeightChangeKg)
        assertNull(repo.goals.value.targetWeightG)
    }

    @Test
    fun `the form seeds from stored goals`() {
        val dir = File.createTempFile("goalform", "test").apply { delete(); mkdirs() }
        val repo = TestRepos.nutrition()
        val profile = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profile.update { it.copy(goalDirection = GoalDirection.LOSE) }
        repo.setGoals {
            it.copy(
                dailyCalories = 1800.0,
                targetWeightG = 76_000.0,
                weeklyWeightChangeKg = -0.4
            )
        }
        val f = GoalForm(repo, profile) { LocalDate.now() }
        assertEquals("1800", f.calories)
        assertEquals(76_000.0, f.targetWeightG!!, 0.0)
        assertEquals(0.4f, f.paceMagnitude, 1e-6f)
        assertEquals(0.4f, f.paceForSlider(), 1e-6f)
    }

    @Test
    fun `signature turns dirty on any owned value`() {
        val (f, _) = form()
        val baseline = f.signature()
        assertEquals(baseline, f.signature())
        f.setPace(0.9f)
        assertTrue(baseline != f.signature())
    }

    @Test
    fun `snapshot keeps the suggestion diagnostics through restore`() {
        val (f, _) = form()
        f.calorieFloorKcal = 1672.0
        f.effectivePaceKg = -0.388
        val snapshot = f.snapshot()

        val (restored, _) = form()
        restored.restoreSignature(snapshot)

        assertEquals(1672.0, restored.calorieFloorKcal!!, 0.0)
        assertEquals(-0.388, restored.effectivePaceKg!!, 1e-6)
    }

    @Test
    fun `clearing a limit clears its hard ceiling and zero remains selectable`() {
        val (repo, profile) = repos()
        repo.setGoals {
            it.copy(dailySugarG = 25.0, hardCeilings = listOf(GoalLimit.SUGAR))
        }
        val f = GoalForm(repo, profile) { LocalDate.now(repo.zone()) }

        assertTrue(f.isHardCeiling(GoalLimit.SUGAR))
        f.setGoalField(GoalLimit.SUGAR, "")
        assertFalse(f.isHardCeiling(GoalLimit.SUGAR))

        f.setGoalField(GoalLimit.SUGAR, "0")
        assertTrue(f.canBeHardCeiling(GoalLimit.SUGAR))
        f.setHardCeiling(GoalLimit.SUGAR, true)
        assertTrue(f.isHardCeiling(GoalLimit.SUGAR))
        f.save()
        assertTrue(GoalLimit.SUGAR in repo.goals.value.hardCeilings)
        assertEquals(0.0, repo.goals.value.dailySugarG!!, 0.0)
    }

    @Test
    fun `removing a required input clears untouched suggestions but keeps manual edits`() {
        val (f, repo) = form()
        f.seedIfEmpty()
        val suggestedCalories = f.calories
        assertTrue(suggestedCalories.isNotBlank())
        f.protein = "123"

        f.updateProfile { it.copy(heightCm = null) }

        assertEquals("", f.calories)
        assertEquals("123", f.protein)
        assertNull(f.calorieFloorKcal)
    }

    @Test
    fun `changing direction while a date is set re-derives the range`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(7))
        assertEquals(4.0f, f.sliderMaxKg, 1e-6f)
        f.selectDirection(GoalDirection.GAIN)
        assertEquals(4.0f, f.sliderMaxKg, 1e-6f)
        assertEquals(-4.0, f.actualPaceKg()!!, 1e-6)
        assertTrue(f.hasRiskyPace())
    }

    @Test
    fun `an extended manual pace survives save and reopen`() {
        val dir = File.createTempFile("goalform", "test").apply { delete(); mkdirs() }
        val repo = TestRepos.nutrition()
        val profile = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profile.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now(repo.zone()).minusYears(30).toString(),
                sex = Sex.MALE,
                activityLevel = ActivityLevel.SEDENTARY
            )
        }
        repo.logWeight(
            80_000.0,
            LocalDateTime.of(LocalDate.now().minusDays(1), java.time.LocalTime.NOON)
                .atZone(repo.zone()).toInstant().toString()
        )
        val f = GoalForm(repo, profile) { LocalDate.now(repo.zone()) }
        f.selectDirection(GoalDirection.LOSE)
        f.commitTarget(76_000.0, LocalDate.now().plusDays(7))
        f.setPace(2.0f)
        f.save()
        assertEquals(-2.0, repo.goals.value.weeklyWeightChangeKg!!, 1e-6)
        val again = GoalForm(repo, profile) { LocalDate.now(repo.zone()) }
        assertEquals(2.0f, again.paceForSlider(), 1e-6f)
        assertEquals(2.0f, again.sliderMaxKg, 1e-6f)
        again.save()
        assertEquals(-2.0, repo.goals.value.weeklyWeightChangeKg!!, 1e-6)
    }

    @Test
    fun `a form with blank or garbage fields is not ready to commit`() {
        val (f, _) = form()
        assertFalse(f.readyToCommit())
        f.applySuggestions()
        assertTrue(f.readyToCommit())
        f.fiber = "abc"
        assertFalse(f.readyToCommit())
    }

    @Test
    fun `a minor is capped at half a kilo a week`() {
        val repo = TestRepos.nutrition()
        val profile = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profile.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now(repo.zone()).minusYears(15).toString(),
                sex = Sex.MALE,
                activityLevel = ActivityLevel.SEDENTARY
            )
        }
        repo.logWeight(80_000.0, Instant.now().minus(Duration.ofDays(1)).toString())
        val f = GoalForm(repo, profile) { LocalDate.now(repo.zone()) }
        assertTrue(f.isMinor)
        f.selectDirection(GoalDirection.LOSE)
        f.setPace(1.0f)
        assertEquals(0.5f, f.paceMagnitude, 1e-6f)
        assertEquals(-0.5, f.actualPaceKg()!!, 1e-6)
        assertEquals("1672", f.calories)
        assertEquals(0.5f, f.sliderMaxKg, 1e-6f)
    }

    @Test
    fun `a pace past the calorie floor freezes the fields but reports the floor`() {
        val (f, _) = form()
        f.selectDirection(GoalDirection.LOSE)
        val frozen = f.calories
        f.setPace(0.9f)
        // 0.5 and 0.9 kg/wk both land on the 1672 kcal macro minimum — the form
        // must surface the floor and the milder pace those calories support.
        assertEquals(frozen, f.calories)
        assertEquals(1672.0, f.calorieFloorKcal!!, 0.0)
        assertEquals(-0.388, f.effectivePaceKg!!, 0.001)
        // A pace the physiology can deliver clears the floor state.
        f.setPace(0.25f)
        assertNull(f.calorieFloorKcal)
    }

    @Test
    fun `body fat logged through the form feeds the suggestions`() {
        val (f, repo) = form()
        f.selectDirection(GoalDirection.LOSE)
        assertEquals("144", f.protein)
        // 35% body fat switches the obesity medicine path: 1.4 g/kg total weight.
        f.logBodyFat(350.0)
        assertEquals(350.0, repo.latestMeasurement(MetricKind.BODY_FAT)!!.value, 0.0)
        assertEquals("112", f.protein)
        f.clearBodyFat()
        assertNull(repo.latestMeasurement(MetricKind.BODY_FAT))
        assertEquals("144", f.protein)
    }

    @Test
    fun `profile and weight edits through the form re-run the suggestions`() {
        val (f, repo) = form()
        f.seedIfEmpty()
        assertEquals("2098", f.calories)
        f.updateProfile { it.copy(activityLevel = ActivityLevel.MODERATELY_ACTIVE) }
        assertEquals("2711", f.calories)
        f.logWeightRecord(90_000.0, todayNoonIso())
        assertEquals(90_000.0, repo.weight.value.maxByLoggedAt { it.loggedAtIso }!!.weightG, 0.0)
        assertEquals("2866", f.calories)
    }
}
