package app.frank.householdui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.household.RecipeDraft
import app.frank.ui.Dimens
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Recipe editor restoration, photo encoding, and adaptive layout contracts. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
@Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
class RecipeEditorRestorationTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `title and notes survive state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            RecipeEditorDialog(onConfirm = {}, onDismiss = {})
        }
        rule.waitForIdle()

        rule.onNodeWithTag("recipeTitleField").performTextInput("Pancakes")
        rule.onNodeWithTag("recipeNotesField").performTextInput("Sunday batch")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("recipeTitleField").assertTextContains("Pancakes")
        rule.onNodeWithTag("recipeNotesField").assertTextContains("Sunday batch")
    }

    @Test
    fun `an editing dialog seeds from its recipe, not a stale draft`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            RecipeEditorDialog(
                onConfirm = {}, onDismiss = {},
                initial = RecipeEditorInitial(title = "Borscht"),
                editing = true,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("recipeTitleField").assertTextContains("Borscht")
    }

    @Test
    fun `discard confirmation survives state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            RecipeEditorDialog(onConfirm = {}, onDismiss = {})
        }
        rule.onNodeWithTag("recipeTitleField").performTextInput("Pancakes")
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithTag("recipeDiscardConfirm").assertExists()

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("recipeDiscardConfirm").assertExists()
    }

    @Test
    fun `save waits for delayed photo encoding`() {
        val owner = pickerOwner(Uri.parse("content://test/photo"))
        val encodeStarted = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        var saved: RecipeDraft? = null
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                ValidRecipeEditor(
                    onConfirm = { saved = it },
                    photoEncoder = { _, _ ->
                        encodeStarted.incrementAndGet()
                        gate.await()
                        png1x1
                    },
                )
            }
        }

        rule.onNodeWithTag("recipeAddPhoto").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { encodeStarted.get() == 1 }
        rule.onNodeWithTag("dirtySaveBar").assertIsNotEnabled()
        assertNull(saved)

        gate.complete(Unit)
        awaitPhoto()
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled().performClick()
        assertEquals(listOf(png1x1), saved?.images)
    }

    @Test
    fun `completed picked photo re-encodes after state restoration`() {
        val tester = StateRestorationTester(rule)
        val owner = pickerOwner(Uri.parse("content://test/photo"))
        val encodeCalls = AtomicInteger()
        var saved: RecipeDraft? = null
        tester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                ValidRecipeEditor(
                    onConfirm = { saved = it },
                    photoEncoder = { _, _ ->
                        encodeCalls.incrementAndGet()
                        png1x1
                    },
                )
            }
        }

        rule.onNodeWithTag("recipeAddPhoto").performClick()
        awaitPhoto()
        assertEquals(1, encodeCalls.get())

        tester.emulateSavedInstanceStateRestore()
        awaitPhoto()

        assertEquals(2, encodeCalls.get())
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled().performClick()
        assertEquals(listOf(png1x1), saved?.images)
    }

    @Test
    fun `in-flight picked photo re-encodes after state restoration`() {
        val tester = StateRestorationTester(rule)
        val owner = pickerOwner(Uri.parse("content://test/photo"))
        val encodeCalls = AtomicInteger()
        val firstEncode = CompletableDeferred<Unit>()
        tester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                ValidRecipeEditor(
                    photoEncoder = { _, _ ->
                        if (encodeCalls.incrementAndGet() == 1) firstEncode.await()
                        png1x1
                    },
                )
            }
        }

        rule.onNodeWithTag("recipeAddPhoto").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { encodeCalls.get() == 1 }

        tester.emulateSavedInstanceStateRestore()
        awaitPhoto()

        assertEquals(2, encodeCalls.get())
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled()
    }

    @Test
    fun `editor panel and children keep concentric radii`() {
        val outline = recipeEditorPanelShape.createOutline(
            Size(300f, 300f), LayoutDirection.Ltr, Density(1f),
        ) as Outline.Rounded

        assertEquals(
            Dimens.radiusStackedOuter.value,
            outline.roundRect.topLeftCornerRadius.x,
            0f,
        )
        assertEquals(
            Dimens.radiusStackedOuter.value,
            outline.roundRect.bottomRightCornerRadius.x,
            0f,
        )
    }

    @Test
    fun `valid quantity and unit fields keep matching heights`() {
        rule.setContent { ValidRecipeEditor() }
        rule.waitForIdle()

        val quantity = rule.onNodeWithTag("recipeIngredientQty-0").fetchSemanticsNode().boundsInRoot
        val unit = rule.onNodeWithTag("recipeIngredientUnit-0").fetchSemanticsNode().boundsInRoot
        assertEquals("valid quantity reserved a blank error tail", unit.height, quantity.height, 0.5f)
    }

    @Test
    @Config(qualifiers = "w360dp-h2000dp-mdpi", fontScale = 1.4f)
    fun `large fonts stack nutrition fields without clipping labels`() {
        rule.setContent { ValidRecipeEditor() }
        rule.waitForIdle()

        val tags = listOf(
            "recipeCaloriesField",
            "recipeProteinField",
            "recipeCarbsField",
            "recipeFatField",
        )
        val fields = tags.map { tag -> rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot }
        fields.zipWithNext().forEachIndexed { index, (upper, lower) ->
            assertTrue("${tags[index]} did not stack", upper.bottom <= lower.top)
            assertEquals("stacked field width", fields.first().width, lower.width, 0.5f)
        }

        listOf("Calories", "Protein", "Carbs", "Fat").forEach { label ->
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(layouts)
            val layout = layouts.single()
            assertEquals("$label wrapped", 1, layout.lineCount)
            assertTrue(
                "$label exceeds width size=${layout.size} " +
                    "constraints=${layout.layoutInput.constraints}",
                layout.size.width <= layout.layoutInput.constraints.maxWidth,
            )
            assertEquals(
                "$label was truncated",
                label.length,
                layout.getLineEnd(0, visibleEnd = true),
            )
        }
    }

    @Composable
    private fun ValidRecipeEditor(
        onConfirm: (RecipeDraft) -> Unit = {},
        photoEncoder: suspend (Context, Uri) -> String? = { _, _ -> png1x1 },
    ) {
        RecipeEditorDialog(
            onConfirm = onConfirm,
            onDismiss = {},
            initial = RecipeEditorInitial(
                title = "Pancakes",
                ingredients = listOf(IngredientDraft(name = "Oats")),
            ),
            photoEncoder = photoEncoder,
        )
    }

    private fun pickerOwner(uri: Uri): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, listOf(uri))
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    }

    private fun awaitPhoto() {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("recipePhotoRemove-0").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private val png1x1 =
        "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
}
