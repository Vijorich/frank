package app.frank.householdui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.RecipeDraft
import app.frank.ui.Dimens
import app.frank.ui.FrankTheme
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecipesScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): RecipesScreenDeps {
        val dir = Files.createTempDirectory("recipes").toFile()
        return RecipesScreenDeps(HouseholdRepository(TestStores.household(TestDb.forDir(dir))))
    }

    private fun seed(title: String = "Каша"): HouseholdRepository {
        val d = deps()
        d.householdRepo.createRecipe(
            RecipeDraft(
                title = title,
                ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                steps = listOf("Сварить.", "Подать."),
                servings = 2.0,
                timeMinutes = 15,
                notes = "На молоке",
            ),
        )
        return d.householdRepo
    }

    @Test
    fun `empty recipes show the empty state`() {
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = deps()) } }
        rule.waitForIdle()
        rule.onNodeWithText("No recipes yet").assertExists()
        // The summary hero was removed outright: the list is the browse surface.
        rule.onNodeWithTag("recipesHeroPanel").assertDoesNotExist()
    }

    @Test
    fun `rows read alphabetically whatever the save order`() {
        val repo = seed("Яблоко")
        listOf("Абрикос", "Молоко").forEach { title ->
            repo.createRecipe(
                RecipeDraft(
                    title = title,
                    ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                    steps = listOf("Подать."),
                ),
            )
        }
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = RecipesScreenDeps(repo)) } }
        rule.waitForIdle()

        val tops = listOf("Абрикос", "Молоко", "Яблоко").map {
            rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals("rows must run A -> Z, not in save order", tops.sorted(), tops)
    }

    @Test
    fun `the star marks a recipe as a favorite and clears it again`() {
        val repo = seed()
        val recipe = repo.recipes.value.single()
        var opened: String? = null
        rule.setContent {
            FrankTheme {
                RecipesPane(onOpenRecipe = { opened = it }, deps = RecipesScreenDeps(repo))
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipe-favorite-${recipe.id}").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.recipes.value.single().isFavorite }
        // Marking never touches the row's own navigation.
        rule.onNodeWithTag("recipe-row-${recipe.id}").assertExists()
        assertNull("starring must not open the recipe", opened)

        rule.onNodeWithTag("recipe-favorite-${recipe.id}").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { !repo.recipes.value.single().isFavorite }
    }

    @Test
    fun `a short list keeps the alphabet rail hidden`() {
        val repo = seed("Абрикос")
        listOf("Банан", "Виноград", "Груша", "Дыня", "Ежевика", "Жимолость")
            .forEach { title ->
                repo.createRecipe(
                    RecipeDraft(
                        title = title,
                        ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                        steps = listOf("Подать."),
                    ),
                )
            }
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = RecipesScreenDeps(repo)) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAlphabetRail").assertDoesNotExist()

        // A search that leaves one match keeps the rail out of the no-match/match
        // states whose grid indices do not carry the rail's offset.
        rule.onNodeWithTag("recipeSearch").performTextInput("Груша")
        rule.waitForIdle()
        rule.onNodeWithTag("recipeAlphabetRail").assertDoesNotExist()
    }

    @Test
    fun `the alphabet rail jumps to the tapped section`() {
        val repo = seed("Абрикос")
        listOf("Авокадо", "Банан", "Виноград", "Груша", "Дыня", "Ежевика", "Жимолость", "Земляника")
            .forEach { title ->
                repo.createRecipe(
                    RecipeDraft(
                        title = title,
                        ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                        steps = listOf("Подать."),
                    ),
                )
            }
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = RecipesScreenDeps(repo)) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAlphabetRail").assertExists()
        rule.onNodeWithTag("recipeAlphabet-Г").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Груша").assertIsDisplayed()
        val targetTop = rule.onNodeWithText("Груша").fetchSemanticsNode().boundsInRoot.top
        val previousTop = runCatching {
            rule.onNodeWithText("Виноград").fetchSemanticsNode().boundsInRoot.top
        }.getOrNull()
        assertTrue(
            "the rail must land on Груша, not on an earlier section's row",
            previousTop == null || targetTop < previousTop,
        )

        rule.onNodeWithTag("recipeAlphabet-З").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Земляника").assertIsDisplayed()
        rule.onNodeWithText("Абрикос").assertIsNotDisplayed()
    }

    @Test
    fun `add dialog stores the recipe and shows it as a row`() {
        val d = deps()
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddButton").performClick()
        rule.onNodeWithTag("recipeTitleField").performTextInput("Каша")
        rule.onNodeWithTag("recipeIngredientName-0").performTextInput("Молоко")
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.recipes.value.isNotEmpty() }
        val recipe = d.householdRepo.recipes.value.single()
        assertEquals("Каша", recipe.title)
        rule.onNodeWithText("Каша").assertExists()
        rule.onNodeWithText("1 ingredient").assertExists()
        assertEquals(
            "Молоко",
            d.householdRepo.productById(recipe.ingredients.single().productId)!!.name
        )
    }

    @Test
    fun `rows show the cooking time when the dish has one`() {
        val repo = seed()
        rule.setContent {
            FrankTheme {
                RecipesPane(
                    onOpenRecipe = {},
                    deps = RecipesScreenDeps(repo)
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("1 ingredient · 15 min").assertExists()
    }

    @Test
    fun `tapping a row opens its card`() {
        val repo = seed()
        val recipe = repo.recipes.value.single()
        var opened: String? = null
        rule.setContent {
            FrankTheme {
                RecipesPane(onOpenRecipe = { opened = it }, deps = RecipesScreenDeps(repo))
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipe-row-${recipe.id}").performClick()
        assertEquals(recipe.id, opened)
    }

    @Test
    @Config(qualifiers = "w840dp-h1000dp-mdpi")
    fun `expanded recipe columns keep one adaptive outer gutter`() {
        val repo = seed("One")
        repo.createRecipe(
            RecipeDraft(
                title = "Two",
                ingredients = listOf(IngredientInput("Milk", 1.0, "l")),
                steps = listOf("Serve."),
            ),
        )
        rule.setContent {
            FrankTheme {
                CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                    RecipesPane(onOpenRecipe = {}, deps = RecipesScreenDeps(repo))
                }
            }
        }
        rule.waitForIdle()

        val rows = repo.recipes.value
            .map { rule.onNodeWithTag("recipe-row-${it.id}").fetchSemanticsNode() }
            .sortedBy { it.boundsInRoot.left }
        assertEquals(2, rows.size)
        val rootWidth = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val gutter = with(rule.density) { Dimens.space24.toPx() }
        val contentCap = with(rule.density) { Dimens.contentListMaxWidth.toPx() }
        val expectedLeft = (rootWidth - minOf(rootWidth, contentCap)) / 2 + gutter
        assertEquals("left column lost or doubled its gutter", expectedLeft, rows[0].boundsInRoot.left, 0.5f)
        assertEquals("right column lost or doubled its gutter", rootWidth - expectedLeft, rows[1].boundsInRoot.right, 0.5f)
    }

    @Test
    fun `look-alike ingredient in the add dialog shows the merge hint`() {
        val d = deps()
        d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
        )
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddButton").performClick()
        rule.onNodeWithTag("recipeTitleField").performTextInput("Омлет")
        rule.onNodeWithTag("recipeIngredientName-0").performTextInput("молоко 2.5%")
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.onNodeWithText("Similar product exists").assertExists()
        rule.onNodeWithTag("mergeConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.products.value.size == 1 }
        assertTrue(d.householdRepo.recipes.value.all { it.ingredients.all { i -> i.productId == d.householdRepo.products.value.single().id } })
    }

    @Test
    fun `fractional servings block saving from the editor`() {
        val d = deps()
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddButton").performClick()
        rule.onNodeWithTag("recipeTitleField").performTextInput("Каша")
        rule.onNodeWithTag("recipeIngredientName-0").performTextInput("Овсянка")
        rule.onNodeWithTag("recipeServingsField").performTextInput("0.5")
        rule.onNodeWithTag("dirtySaveBar").assertIsNotEnabled()

        rule.onNodeWithTag("recipeServingsField").performTextClearance()
        rule.onNodeWithTag("recipeServingsField").performTextInput("2")
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled()
    }

    @Test
    fun `add dialog stores nutrition values`() {
        val d = deps()
        rule.setContent { FrankTheme { RecipesPane(onOpenRecipe = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeAddButton").performClick()
        rule.onNodeWithTag("recipeTitleField").performTextInput("Каша")
        rule.onNodeWithTag("recipeIngredientName-0").performTextInput("Овсянка")
        rule.onNodeWithTag("recipeCaloriesField").performTextInput("120")
        rule.onNodeWithTag("recipeProteinField").performTextInput("5")
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.recipes.value.isNotEmpty() }
        val recipe = d.householdRepo.recipes.value.single()
        assertEquals(120.0, recipe.caloriesKcal)
        assertEquals(5.0, recipe.proteinG)
    }
}
