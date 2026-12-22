package app.frank.db

import androidx.room3.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.ChatSession
import app.frank.chat.StoredMessage
import app.frank.health.ActivityLevel
import app.frank.health.DietStyle
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.household.HouseholdActor
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.RecipeIngredient
import app.frank.household.ShoppingItem
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.Meal
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MemoryEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WaterEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EntityRoundTripTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun meal(id: String) = Meal(
        id = id, description = "Oats", mealType = "breakfast", calories = 300.5, proteinG = 10.0,
        carbsG = 40.0, fatG = 8.0, fiberG = 3.0, sugarG = 2.0, caffeineMg = 50.0,
        loggedAtIso = "2026-06-20T08:00:00Z", notes = "after gym", idempotencyKey = "k1",
        sourceId = "s1",
    )

    @Test
    fun `nutrition tables round-trip identical objects`() = runBlocking {
        val dao = db.nutritionDao()
        val meal = meal("m1")
        val water = WaterEntry("w1", 250, "2026-06-20T08:05:00Z", "wk")
        val weight = MeasurementEntry("ms1", MetricKind.WEIGHT, 70_500.0, "2026-06-20T07:00:00Z")
        val wrist = MeasurementEntry("ms2", MetricKind.WRIST, 16.5, "2026-06-20T07:05:00Z")
        val goals = GoalsRow(
            goals = NutritionGoals(
                dailyCalories = 2200.0,
                targetWeightG = 68_000.0,
                targetDateIso = "2026-12-31"
            )
        )
        val settings = SettingsRow(
            settings = NutritionSettings(
                timezone = "Europe/Berlin",
                enabledMetrics = listOf("WEIGHT", "WAIST")
            )
        )
        val memory =
            MemoryEntry("mem1", "prefers fish", "2026-06-19T10:00:00Z", createdByUser = true)

        dao.upsertMeals(listOf(meal))
        dao.upsertWater(listOf(water))
        dao.upsertMeasurements(listOf(wrist, weight))
        dao.upsertGoalsRow(goals)
        dao.upsertSettingsRow(settings)
        dao.upsertMemory(listOf(memory))

        assertEquals(listOf(meal), dao.allMeals())
        assertEquals(listOf(water), dao.allWater())
        assertEquals(listOf(weight, wrist), dao.allMeasurements())
        assertEquals(goals, dao.goalsRow())
        assertEquals(settings, dao.settingsRow())
        assertEquals(listOf(memory), dao.allMemory())
    }

    @Test
    fun `delete by ids and delete all work per table`() = runBlocking {
        val dao = db.nutritionDao()
        dao.upsertMeals(listOf(meal("a"), meal("b"), meal("c")))
        dao.deleteMealsByIds(listOf("a", "c"))
        assertEquals(listOf("b"), dao.allMeals().map { it.id })
        dao.deleteAllMeals()
        assertEquals(emptyList<Meal>(), dao.allMeals())
    }

    @Test
    fun `singletons overwrite instead of duplicating`() = runBlocking {
        val dao = db.nutritionDao()
        dao.upsertGoalsRow(GoalsRow(goals = NutritionGoals(dailyCalories = 1000.0)))
        dao.upsertGoalsRow(GoalsRow(goals = NutritionGoals(dailyCalories = 2500.0)))
        assertEquals(listOf(2500.0), listOf(dao.goalsRow()!!.goals.dailyCalories))
    }

    @Test
    fun `household tables round-trip enums and json columns`() = runBlocking {
        val dao = db.householdDao()
        val product =
            Product("p1", "Milk", "milk", defaultUnit = "ml", createdAtIso = "2026-06-20T08:00:00Z")
        val shopping = ShoppingItem(
            "i1",
            "p1",
            2.0,
            unit = "l",
            addedBy = HouseholdActor.COACH,
            createdAtIso = "2026-06-20T08:00:00Z",
            purchasedAtIso = "2026-06-21T08:00:00Z",
            sortIndex = 3
        )
        val recipe = Recipe(
            "r1",
            "Pasta",
            ingredients = listOf(RecipeIngredient("p1", 0.5, "cup"), RecipeIngredient("p2", 2.0)),
            steps = listOf("boil", "mix"),
            images = listOf("img1", "img2"),
            servings = 2.5,
            timeMinutes = 30,
            caloriesKcal = 500.0,
            createdAtIso = "2026-06-20T08:00:00Z",
        )
        val slot = MenuPlanSlot(
            "2026-06-22",
            MealSlot.DINNER,
            recipeId = "r1",
            status = MenuPlanSlotStatus.COMPLETED,
            updatedAtIso = "2026-06-20T08:00:00Z"
        )

        dao.upsertProducts(listOf(product))
        dao.upsertShoppingItems(listOf(shopping))
        dao.upsertRecipes(listOf(recipe))
        dao.upsertMenuPlanSlots(listOf(slot))

        assertEquals(listOf(product), dao.allProducts())
        assertEquals(listOf(shopping), dao.allShoppingItems())
        assertEquals(listOf(recipe), dao.allRecipes())
        assertEquals(listOf(slot), dao.allMenuPlanSlots())

        dao.deleteMenuPlanSlot("2026-06-22", "DINNER")
        assertEquals(emptyList<MenuPlanSlot>(), dao.allMenuPlanSlots())
    }

    @Test
    fun `chat session and embedded message with tool calls round-trip`() = runBlocking {
        val dao = db.chatDao()
        val session = ChatSession(
            id = "c1",
            title = "Plan",
            personaId = "p1",
            createdAt = 11L,
            updatedAt = 22L,
            preview = "hi"
        )
        val message = StoredMessage(
            id = "msg1",
            role = "assistant",
            text = "hello",
            images = listOf("photo1.jpg"),
            evictedPhotos = 1,
            toolCalls = listOf(ToolCall("tc1", "function", FunctionCall("log_meal", "{\"a\":1}"))),
            toolCallId = "tc0",
            toolName = "log_meal",
            widgetUri = "widget://meal/1",
            reasoning = "thoughts",
            structuredContent = "{}",
            isError = true,
            interrupted = true,
            createdAt = 33L,
        )
        dao.upsertSessions(listOf(session))
        dao.upsertMessages(listOf(ChatMessageRow("c1", 1L, message)))

        assertEquals(listOf(session), dao.allSessions())
        assertEquals(listOf(ChatMessageRow("c1", 1L, message)), dao.messagesForChat("c1"))
        assertEquals(1L, dao.maxSeq("c1"))
        assertEquals(0L, dao.maxSeq("unknown"))
        assertEquals(true, dao.hasMessages("c1"))

        dao.deleteMessage("c1", "msg1")
        assertEquals(emptyList<ChatMessageRow>(), dao.messagesForChat("c1"))
        dao.deleteSessionsWithMessages(listOf("c1"))
        assertEquals(emptyList<ChatSession>(), dao.allSessions())
    }

    @Test
    fun `soft-deleted sessions stay hidden and latestPreviewRow skips tool rows`() = runBlocking {
        val dao = db.chatDao()
        val live = ChatSession(id = "live", updatedAt = 1L)
        val gone = ChatSession(id = "gone", updatedAt = 2L, deletedAt = 9L)
        dao.upsertSessions(listOf(live, gone))

        assertEquals(listOf(live), dao.allSessions())
        assertEquals(gone, dao.sessionRow("gone"))
        assertEquals(listOf("gone"), dao.deletedSessionIds())

        dao.upsertMessages(
            listOf(
                ChatMessageRow("live", 1L, StoredMessage(id = "u", role = "user", text = "hi")),
                ChatMessageRow("live", 2L, StoredMessage(id = "t", role = "tool", text = "{}")),
            ),
        )
        assertEquals("u", dao.latestPreviewRow("live")!!.message.id)
        assertNull(dao.latestPreviewRow("gone"))

        dao.deleteSessionsWithMessages(listOf("gone", "live"))
        assertEquals(emptyList<ChatSession>(), dao.allSessions())
        assertNull(dao.sessionRow("gone"))
        assertEquals(emptyList<ChatMessageRow>(), dao.messagesForChat("live"))
    }

    @Test
    fun `seq ordering, range deletes and truncate operate on seq`() = runBlocking {
        val dao = db.chatDao()
        // chat_messages now carries an FK to chat_sessions — seed the parent row.
        dao.upsertSessions(listOf(ChatSession(id = "c1", updatedAt = 0L)))
        val rows = (1L..5L).map {
            ChatMessageRow(
                "c1",
                it,
                StoredMessage(id = "m$it", role = "user", text = "t$it")
            )
        }
        dao.upsertMessages(rows)
        assertEquals(
            listOf("m1", "m2", "m3", "m4", "m5"),
            dao.messagesForChat("c1").map { it.message.id })
        dao.deleteMessagesAtSeqs("c1", listOf(2L, 3L))
        assertEquals(listOf("m1", "m4", "m5"), dao.messagesForChat("c1").map { it.message.id })
        dao.deleteMessagesAfter("c1", 4L)
        assertEquals(listOf("m1", "m4"), dao.messagesForChat("c1").map { it.message.id })
        assertEquals(4L, dao.maxSeq("c1"))
        dao.deleteMessagesForChats(listOf("c1"))
        dao.deleteAllMessages()
        assertEquals(emptyList<ChatMessageRow>(), dao.messagesForChat("c1"))
    }

    @Test
    fun `health profile singleton round-trips enums and list columns`() = runBlocking {
        val dao = db.healthDao()
        assertNull(dao.profileRow())
        val profile = HealthProfile(
            name = "Ada", birthDateIso = "1995-06-15", heightCm = 168.5f, sex = Sex.FEMALE,
            activityLevel = ActivityLevel.LIGHTLY_ACTIVE, goalDirection = GoalDirection.LOSE,
            dietStyle = DietStyle.VEGAN,
            allergies = listOf("peanut", "dust"), diseases = listOf("asthma"),
            likedFoods = listOf("fish"), dislikedFoods = emptyList(),
        )
        dao.upsertProfileRow(ProfileRow(profile = profile))
        assertEquals(profile, dao.profileRow()!!.profile)
        dao.deleteProfileRow()
        assertNull(dao.profileRow())
    }
}
