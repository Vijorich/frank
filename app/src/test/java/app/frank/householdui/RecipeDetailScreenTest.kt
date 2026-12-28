package app.frank.householdui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import app.frank.ui.AppButtonSize
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

// Phone-height viewport: the default 320x470dp Robolectric window clips the date
// picker's last week rows (unplaced day cells), so choosing a day that landed in
// them silently did nothing on those dates.
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class RecipeDetailScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo(): HouseholdRepository {
        val dir = Files.createTempDirectory("recipedetail").toFile()
        return HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
    }

    private fun seed(): Pair<HouseholdRepository, String> {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(
                    IngredientInput("Молоко", 0.5, "l"),
                    IngredientInput("Овсянка", 80.0, "g")
                ),
                steps = listOf("Сварить.", "Подать."),
                servings = 2.0,
                timeMinutes = 15,
                notes = "На молоке",
            ),
        )
        return r to added.recipe.id
    }

    private fun textLayout(text: String, substring: Boolean = false): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = rule.onNodeWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
        action?.invoke(layouts)
        assertTrue("no text layout result for $text", layouts.isNotEmpty())
        return layouts.single()
    }

    @Test
    fun `the card shows ingredients with quantities, numbered steps and meta`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Каша").assertExists()
        rule.onNodeWithText("Молоко").assertExists()
        rule.onNodeWithText("0.5 l").assertExists()
        rule.onNodeWithText("Овсянка").assertExists()
        rule.onNodeWithText("80 g").assertExists()
        rule.onNodeWithText("Сварить.").assertExists()
        rule.onNodeWithText("Подать.").assertExists()
        rule.onNodeWithText("Servings: 2", substring = true).assertExists()
        rule.onNodeWithText("Time: 15 min", substring = true).assertExists()
        rule.onNodeWithText("На молоке").assertExists()
    }

    @Test
    fun `the top-bar star marks and clears the favorite`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeFavoriteButton").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.recipes.value.single().isFavorite }
        // The star lives on the bar next to the overflow, so the frequent action is
        // one tap away and the destructive ones stay behind the menu.
        rule.onNodeWithTag("recipeMoreButton").assertExists()

        rule.onNodeWithTag("recipeFavoriteButton").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { !r.recipes.value.single().isFavorite }
    }

    @Test
    fun `bottom-bar actions use the medium screen-level button size`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddIngredientsButton")
            .assertHeightIsAtLeast(AppButtonSize.M.containerHeight)
        rule.onNodeWithTag("recipePlanButton")
            .assertHeightIsAtLeast(AppButtonSize.M.containerHeight)
    }

    @Test
    fun `a missing recipe shows the empty state`() {
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = "no-such-id",
                    onBack = {},
                    deps = RecipeDetailScreenDeps(repo())
                )
            }
        }
        rule.waitForIdle()
        // A recipe deleted under the screen is a detail-level miss, not an empty library.
        rule.onNodeWithText("Recipe not found").assertExists()
    }

    @Test
    fun `editing the title through the editor renames the dish`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        // Edit lives inside the top-bar overflow now.
        rule.onNodeWithTag("recipeMoreButton").performClick()
        rule.onNodeWithTag("recipeEditButton").performClick()
        rule.onNodeWithTag("recipeTitleField").performTextClearance()
        rule.onNodeWithTag("recipeTitleField").performTextInput("Овсяная каша")
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { r.recipes.value.single().title == "Овсяная каша" }
        rule.onNodeWithText("Овсяная каша").assertExists()
    }

    @Test
    fun `deleting removes the dish and hands the undo payload to the caller`() {
        val (r, id) = seed()
        var deleted: RecipeDeleted? = null
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    onDeleted = { deleted = it },
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        // Delete moved behind the top-bar overflow; the menu item is labelled with
        // the action name.
        rule.onNodeWithTag("recipeMoreButton").performClick()
        rule.onNodeWithText("Delete recipe").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { r.recipes.value.isEmpty() }
        assertEquals("Каша", deleted?.title)
        assertTrue(r.products.value.isNotEmpty())
    }

    @Test
    fun `the add-ingredients button stocks the shopping list and reports the result`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddIngredientsButton").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.shoppingItems.value.size == 2 }

        val items = r.shoppingItems.value
        assertEquals(2, items.size)
        assertTrue(items.all { it.reason!!.contains("Каша") })
        rule.onNodeWithTag("recipeAddIngredientsResult").assertExists()
        rule.onNodeWithText("Added 2, merged 0").assertExists()
    }

    @Test
    fun `the add-ingredients button says so when everything is already on the list`() {
        val (r, id) = seed()
        r.addItem("Молоко", quantity = 1.0, unit = "l")
        r.addItem("Овсянка", quantity = 200.0, unit = "g")
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddIngredientsButton").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Everything is already on the list").assertExists()
        assertEquals(2, r.shoppingItems.value.size)
    }


    @Test
    fun `undo after add-missing reverts the stocked shopping items`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddIngredientsButton").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.shoppingItems.value.size == 2 }
        rule.onNodeWithText("Undo").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { r.shoppingItems.value.isEmpty() }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("recipeAddIngredientsResult").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithTag("recipeAddIngredientsResult").assertDoesNotExist()
    }

    @Test
    fun `a failed add-ingredients undo keeps the result visible`() {
        val dir = Files.createTempDirectory("recipedetail-undo-fail").toFile()
        val armed = AtomicBoolean(false)
        val r = HouseholdRepository(
            TestStores.household(
                TestDb.forDir(dir),
                faultInjector = { if (armed.get()) throw IOException("disk full (injected)") },
            ),
        )
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
            ),
        ).recipe.id
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddIngredientsButton").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.shoppingItems.value.size == 1 }
        rule.onNodeWithTag("recipeAddIngredientsResult").assertExists()
        armed.set(true)
        rule.onNodeWithText("Undo").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Couldn't undo the change").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("recipeAddIngredientsResult").assertExists()
        assertEquals(1, r.shoppingItems.value.size)
    }

    @Test
    fun `the card lists every ingredient row`() {
        val (r, id) = seed()
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("recipe-ingredient-0").assertExists()
        rule.onNodeWithTag("recipe-ingredient-1").assertExists()
        rule.onNodeWithTag("recipe-step-0").assertExists()
        rule.onNodeWithTag("recipe-step-1").assertExists()
        rule.onNodeWithText("Сварить.").assertExists()
        rule.onNodeWithText("Подать.").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h2000dp-mdpi", fontScale = 1.5f)
    fun `a long ingredient name wraps without ellipsizing`() {
        val r = repo()
        val longName = "Очень длинное название продукта с несколькими важными уточнениями, " +
            "которое должно полностью оставаться видимым на узком экране"
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput(longName, 80.0, "g")),
                steps = listOf("Сварить."),
            ),
        ).recipe.id
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r),
                )
            }
        }
        rule.waitForIdle()

        val layout = textLayout(longName)
        assertTrue("ingredient stayed on one line", layout.lineCount > 1)
        assertFalse("ingredient was ellipsized", layout.hasVisualOverflow)
    }

    @Test
    fun `planning announces the journal window so the destination can host the undo`() {
        val (r, id) = seed()
        var marks: JournalMarks? = null
        var backs = 0
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = { backs++ },
                    onPlanned = { marks = it },
                    deps = RecipeDetailScreenDeps(r),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipePlanButton").performClick()
        rule.onNodeWithTag("recipePlanConfirm").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { marks != null }

        // The Nav layer owns the pop; this screen must stay put until it does.
        assertEquals(0, backs)
        assertEquals(id, r.planFor(LocalDate.now().toString()).single().recipeId)
        assertTrue(marks!!.after > marks.before)
    }

    @Test
    fun `planning a recipe stores the chosen servings`() {
        val (r, id) = seed()
        val zone = ZoneId.of("UTC")
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r, zone = { zone }),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipePlanButton").performClick()
        rule.onNodeWithTag("recipePlanServingsField").performScrollTo()
            .performTextClearance()
        rule.onNodeWithTag("recipePlanServingsField").performTextInput("2")
        rule.onNodeWithTag("recipePlanConfirm").performClick()

        val today = LocalDate.now(zone).toString()
        rule.waitUntil(timeoutMillis = 5_000) { r.planFor(today).isNotEmpty() }
        val entry = r.planFor(today).single()
        assertEquals(2.0, entry.quantity, 0.0)
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `planning day and slot survive state restoration`() {
        val (r, id) = seed()
        val zone = ZoneId.of("UTC")
        // Pinned mid-month day: the picker renders only the month it opens on, so
        // a wall-clock "tomorrow" is unselectable on the last day of a month.
        val today = LocalDate.of(2026, 12, 15)
        val tomorrow = today.plusDays(1)
        val tester = StateRestorationTester(rule)
        tester.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r, zone = { zone }, today = { today }),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipePlanButton").performClick()
        rule.onNodeWithTag("recipePlanDayField").performScrollTo().performClick()
        rule.waitForIdle()
        val dayLabel = java.text.DateFormat.getDateInstance(
            java.text.DateFormat.FULL,
            Locale.US,
        ).format(
            java.util.Date(tomorrow.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        )
        rule.onNode(hasText(dayLabel, substring = true)).performScrollTo().performClick()
        rule.onNodeWithTag("recipePlanDatePickerConfirm").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("recipePlanSlotField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("recipePlanSlot_breakfast").performClick()
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("recipePlanSlotField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("recipePlanSlot_breakfast").assertIsSelected().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("recipePlanConfirm").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.planFor(tomorrow.toString()).isNotEmpty() }
        assertEquals(MealSlot.BREAKFAST, r.planFor(tomorrow.toString()).single().slot)
    }

    @Test
    fun `a failed household write shows the banner on the pushed detail screen`() {
        val dir = Files.createTempDirectory("recipedetail-fail").toFile()
        val armed = AtomicBoolean(false)
        val r = HouseholdRepository(
            TestStores.household(
                TestDb.forDir(dir),
                faultInjector = { if (armed.get()) throw IOException("disk full (injected)") },
            ),
        )
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
            ),
        ).recipe.id
        armed.set(true)
        r.addItem("Молоко")

        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { r.lastWriteFailed.value }
        rule.onNodeWithTag("household-write-failed-banner").assertExists()
    }

    @Test
    fun `nutrition values are shown per serving`() {
        val r = repo()
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
                caloriesKcal = 120.0,
                proteinG = 5.0,
                carbsG = 20.0,
                fatG = 2.0,
            ),
        ).recipe.id
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("120 kcal").assertExists()
        rule.onNodeWithText("5 g protein").assertExists()
        rule.onNodeWithText("20 g carbs").assertExists()
        rule.onNodeWithText("2 g fat").assertExists()
    }

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h2000dp-mdpi", fontScale = 2.0f)
    fun `large Russian macro values reflow inside the screen at large font`() {
        val r = repo()
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
                caloriesKcal = 100_000.0,
                proteinG = 100_000.0,
                carbsG = 100_000.0,
                fatG = 100_000.0,
            ),
        ).recipe.id
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r),
                )
            }
        }
        rule.waitForIdle()

        val screenWidth = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val macroLabels = listOf("г белков", "г углеводов", "г жиров")
        val macroTops = macroLabels.map { label ->
            val bounds = rule.onNodeWithText(label, substring = true, useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
            assertTrue(
                "$label escapes the window: $bounds, width=$screenWidth",
                bounds.left >= 0f && bounds.right <= screenWidth,
            )
            val layout = textLayout(label, substring = true)
            assertTrue(
                "$label exceeds width size=${layout.size} " +
                    "constraints=${layout.layoutInput.constraints}",
                layout.size.width <= layout.layoutInput.constraints.maxWidth,
            )
            assertTrue(
                "$label exceeds height size=${layout.size} " +
                    "constraints=${layout.layoutInput.constraints}",
                layout.size.height <= layout.layoutInput.constraints.maxHeight,
            )
            bounds.top
        }
        assertTrue("macros did not reflow", macroTops.distinct().size > 1)
    }

    @Test
    fun `recipe images are shown when present`() {
        val r = repo()
        val id = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
                images = listOf("data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQABAAD"),
            ),
        ).recipe.id
        rule.setContent {
            FrankTheme {
                RecipeDetailScreen(
                    recipeId = id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(r)
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeImages").assertExists()
        rule.onNodeWithTag("recipeImage-0").assertExists()
    }
}
