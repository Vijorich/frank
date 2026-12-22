package app.frank.visual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.KeyVault
import app.frank.connections.ProviderStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import app.frank.models.ModelSelection
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.notify.ReminderSettings
import app.frank.notify.ReminderSettingsStore
import app.frank.onboarding.OnboardingScreenDeps
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.settings.UiPrefs
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job

/**
 * Hermetic data seeds shared by the visual review classes: every repo is built
 * over in-memory/test stores exactly like the ordinary screen tests, so no
 * capture depends on `App.graph` or on execution order.
 */

internal fun nutritionRepo(): NutritionRepository =
    // Water tracking on: the review seeds log water and the diary/hub captures
    // are meant to show the row as it looks for a tracking user.
    TestRepos.nutrition()
        .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }

internal fun profileRepo(): HealthProfileRepository =
    HealthProfileRepository(TestStores.health(TestDb.inMemory()))

internal fun personaRepo(): PersonaRepository =
    PersonaRepository(TestStores.personas(TestDb.inMemory()))

internal fun householdRepo(): HouseholdRepository =
    HouseholdRepository(TestStores.household(TestDb.inMemory()))

internal fun onboardingScreenDeps(
    repo: NutritionRepository,
    profiles: HealthProfileRepository,
    registry: ConnectionRegistry,
    modelSelection: ModelSelection,
    exit: (Context) -> Unit = {},
): OnboardingScreenDeps {
    val context = reviewContext()
    return OnboardingScreenDeps(
        registry = registry,
        modelSelection = modelSelection,
        healthProfileRepo = profiles,
        nutritionRepo = repo,
        uiPrefs = UiPrefs.get(context),
        exit = exit,
    )
}

internal fun atHour(repo: NutritionRepository, hour: Int, minute: Int = 0): String =
    LocalDate.now(repo.zone()).atTime(hour, minute).atZone(repo.zone()).toInstant().toString()

internal fun daysAgoIso(zone: ZoneId, days: Long, hour: Int = 12): String =
    LocalDate.now(zone).minusDays(days).atTime(hour, 0).atZone(zone).toInstant().toString()

internal fun meal(
    description: String,
    mealType: String,
    calories: Double,
    protein: Double,
    carbs: Double,
    fat: Double,
    fiber: Double = 6.0,
    sugar: Double = 8.0,
    caffeine: Double = 0.0,
    notes: String? = null,
) = NutritionRepository.MealFields(
    description = description,
    mealType = mealType,
    calories = calories,
    proteinG = protein,
    carbsG = carbs,
    fatG = fat,
    fiberG = fiber,
    sugarG = sugar,
    caffeineMg = caffeine,
    notes = notes,
)

/** Goals + a full day of meals, water and a weight reading. */
internal fun seedDiary(repo: NutritionRepository) {
    repo.setGoals {
        it.copy(
            dailyCalories = 2100.0,
            dailyProteinG = 140.0,
            dailyCarbsG = 230.0,
            dailyFatG = 70.0,
            dailyFiberG = 30.0,
            dailySugarG = 50.0,
            dailyCaffeineMg = 400.0,
            dailyWaterMl = 2500,
            targetWeightG = 75_000.0,
        )
    }
    val meals = listOf(
        meal(
            "Greek yogurt bowl with berries and granola",
            "breakfast",
            380.0,
            24.0,
            45.0,
            9.0,
            fiber = 6.0,
            sugar = 18.0
        ),
        meal(
            "Grilled chicken salad with olive oil",
            "lunch",
            520.0,
            42.0,
            28.0,
            22.0,
            fiber = 7.0,
            sugar = 6.0
        ),
        meal(
            "Latte and a banana",
            "snack",
            190.0,
            7.0,
            30.0,
            4.0,
            fiber = 3.0,
            sugar = 22.0,
            caffeine = 120.0
        ),
        meal(
            "Salmon with quinoa and roasted broccoli",
            "dinner",
            640.0,
            45.0,
            52.0,
            24.0,
            fiber = 8.0,
            sugar = 5.0
        ),
    )
    val hours = listOf(8, 13, 16, 19)
    meals.forEachIndexed { i, m ->
        repo.logMeal(
            m,
            atHour(repo, hours[i]),
            idempotencyKey = ""
        )
    }
    for (h in listOf(9, 11, 14, 17, 20)) repo.logWater(400, atHour(repo, h, 30))
    repo.logWeight(78_400.0, atHour(repo, 7, 30))
}

/** ~2 weeks of weight so trend strips and stats have history. */
internal fun seedWeightHistory(repo: NutritionRepository, days: Long = 13) {
    for (d in days downTo 0) {
        repo.logWeight(79_600.0 - (days - d) * 90.0, daysAgoIso(repo.zone(), d, 8))
    }
}

/** A few real records so the export card's counts line is reviewed as shipped
 *  instead of an empty database where the line is suppressed. */
internal fun seedBackupCounts(repo: NutritionRepository) {
    val zone = repo.zone()
    repo.logMeal(
        meal("Oatmeal with banana", "breakfast", 420.0, 18.0, 60.0, 12.0),
        daysAgoIso(zone, 0, 8),
        ""
    )
    repo.logMeal(
        meal("Chicken caesar salad", "lunch", 520.0, 38.0, 22.0, 30.0),
        daysAgoIso(zone, 0, 13),
        ""
    )
    repo.logMeal(
        meal("Salmon teriyaki", "dinner", 640.0, 42.0, 48.0, 26.0),
        daysAgoIso(zone, 1, 19),
        ""
    )
    repo.logWater(500, daysAgoIso(zone, 0, 9), "")
    repo.logWater(250, daysAgoIso(zone, 0, 15), "")
    repo.logWeight(78_400.0, daysAgoIso(zone, 0, 7), "")
}

internal fun addCustomPersona(
    repo: PersonaRepository,
    name: String,
    emoji: String,
    prompt: String
): Persona {
    val p = Persona(name = name, emoji = emoji, systemPrompt = prompt)
    repo.store.upsert(p)
    return p
}

/** A tiny synthetic "progress photo": flat tone with a lighter inset plate —
 *  enough for the grid layout review, small enough to write fast. */
internal fun jpegBlock(tone: Int): ByteArray {
    val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
    Canvas(bmp).apply {
        drawColor(tone)
        drawRect(60f, 100f, 240f, 300f, Paint().apply { color = 0x40FFFFFF })
    }
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
    return out.toByteArray()
}

private val photoTones = listOf(0xFF8D6E63.toInt(), 0xFFA1887F.toInt(), 0xFFBCAAA4.toInt())

internal fun seededPhotoStore(count: Int): ProgressPhotoStore {
    val store = ProgressPhotoStore(Files.createTempDirectory("visual-photos").toFile())
    repeat(count) { i ->
        store.add(
            jpegBlock(photoTones[i % photoTones.size]),
            System.currentTimeMillis() - (i * 3 + 1) * 86_400_000L,
        )
    }
    return store
}

internal fun providerRegistry(): Pair<ConnectionRegistry, ProviderStore> {
    val store = ProviderStore(reviewContext(), "visual_review_providers_${System.nanoTime()}")
    val vault = object : KeyVault {
        override fun put(providerId: String, key: String) = Unit
        override fun get(providerId: String): String = "sk-fake-key"
        override fun delete(providerId: String) = Unit
        override fun has(providerId: String): Boolean = true
        override fun clearAll() = Unit
    }
    val registry = ConnectionRegistry(
        store,
        vault,
        ConnectionValidator(),
        CoroutineScope(Job() + Dispatchers.Unconfined)
    )
    return registry to store
}

internal fun reminderStore(): ReminderSettingsStore =
    ReminderSettingsStore(ApplicationProvider.getApplicationContext()) { _, _ -> }.apply {
        restore(ReminderSettings())
        setMealEnabled(true)
        setWater(true, listOf(9, 12, 15, 18))
        setEvening(true, 21, 15)
        setWeekly(true, 11)
    }

/** Recipes, a two-day plan and a partially purchased shopping list, so the
 *  household panes review their busiest shipped state. */
internal fun seedHousehold(repo: HouseholdRepository) {
    val today = LocalDate.now()
    fun day(d: Long) = today.plusDays(d).toString()

    val oats = repo.createRecipe(
        RecipeDraft(
            title = "Overnight oats",
            ingredients = listOf(
                IngredientInput("Rolled oats", 80.0, "g"),
                IngredientInput("Milk", 0.3, "l"),
                IngredientInput("Honey", 15.0, "g"),
                IngredientInput("Blueberries", 50.0, "g"),
            ),
            steps = listOf("Mix everything in a jar.", "Chill overnight.", "Top with berries."),
            servings = 2.0,
            timeMinutes = 10,
        ),
    ).recipe
    val soup = repo.createRecipe(
        RecipeDraft(
            title = "Chicken noodle soup",
            ingredients = listOf(
                IngredientInput("Chicken breast", 400.0, "g"),
                IngredientInput("Egg noodles", 200.0, "g"),
                IngredientInput("Carrot", 2.0, "pcs"),
            ),
            steps = listOf("Sear the chicken.", "Add stock and noodles, simmer 12 minutes."),
            servings = 4.0,
            timeMinutes = 40,
        ),
    ).recipe
    repo.createRecipe(
        RecipeDraft(
            title = "Protein pancakes",
            ingredients = listOf(
                IngredientInput("Oats", 60.0, "g"),
                IngredientInput("Eggs", 2.0, "pcs"),
                IngredientInput("Cottage cheese", 150.0, "g"),
            ),
            steps = listOf("Blend the batter.", "Fry small pancakes on medium heat."),
            servings = 2.0,
            timeMinutes = 20,
        ),
    )

    repo.setPlanSlot(day(0), MealSlot.BREAKFAST, recipeId = oats.id)
    repo.setPlanSlot(
        day(0),
        MealSlot.LUNCH,
        productName = "Chicken noodle soup",
        quantity = 1.0
    )
    repo.setPlanSlot(
        day(0),
        MealSlot.DINNER,
        productName = "Salmon with quinoa",
        quantity = 1.0
    )
    repo.setPlanSlot(day(1), MealSlot.BREAKFAST, recipeId = soup.id)
    repo.setPlanSlot(day(1), MealSlot.LUNCH, productName = "Turkey wrap", quantity = 2.0)
    repo.setPlanSlot(day(2), MealSlot.DINNER, productName = "Homemade pizza", quantity = 1.0)

    val items = listOf(
        Triple("Milk", 2.0, "l" as String?),
        Triple("Eggs", 10.0, "pcs"),
        Triple("Sourdough bread", 1.0, null),
        Triple("Greek yogurt", 4.0, "pcs"),
        Triple("Spinach", 200.0, "g"),
        Triple("Bananas", 6.0, "pcs"),
    )
    // Two coach-added rows carry a reason, so the capture always exercises the row's
    // overline (reason) above its supporting quantity line.
    val reasons = mapOf(
        "Spinach" to "for the chicken noodle soup",
        "Sourdough bread" to "breakfast toast",
    )
    items.forEachIndexed { i, (name, qty, unit) ->
        val added = repo.addItem(
            name,
            quantity = qty,
            unit = unit,
            actor = if (reasons.containsKey(name)) HouseholdActor.COACH else HouseholdActor.USER,
            reason = reasons[name],
        )
        if (i < 2) repo.purchaseItem(added.item.id)
    }
}
