package app.frank.nutritionui

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.frank.ui.Dimens
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The product plate is the row's leading slot, not the photo: it must keep its size
 * with no photo at all, so a search result's text starts on one edge whichever rows
 * happened to have an image. A plate with nothing to show says so with its glyph.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductImagePlateTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a product without a photo keeps its plate and shows the no-photo glyph`() {
        rule.setContent {
            FrankTheme {
                ProductImage(
                    url = null,
                    contentDescription = null,
                    cornerRadius = Dimens.radiusListItemImage,
                )
            }
        }

        rule.onNodeWithTag("productImage").assertExists()
        rule.onNodeWithTag("productImageUnavailable").assertExists()
        rule.onNodeWithTag("productImageLoading").assertDoesNotExist()

        // The slot is the plate's size, not the photo's: no row reflows around it.
        val plate = rule.onNodeWithTag("productImage").fetchSemanticsNode().size
        val expected = with(rule.density) { Dimens.leadingImage.roundToPx() }
        assertEquals(expected, plate.height)
        assertEquals(expected, plate.width)
    }

    @Test
    fun `a decoded photo arrives on the fixed-size plate`() {
        val loader = ProductImageLoader(
            fetch = { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) },
        )
        try {
            rule.setContent {
                FrankTheme {
                    ProductImage(
                        url = "https://images.openfoodfacts.org/front.jpg",
                        contentDescription = "Product photo",
                        cornerRadius = Dimens.radiusListItemImage,
                        loader = loader,
                    )
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    rule.onNodeWithContentDescription("Product photo").fetchSemanticsNode()
                }.isSuccess
            }
            val plate = rule.onNodeWithTag("productImage").fetchSemanticsNode().size
            val expected = with(rule.density) { Dimens.leadingImage.roundToPx() }
            assertEquals(expected, plate.height)
            assertEquals(expected, plate.width)
        } finally {
            loader.close()
        }
    }

    @Test
    fun `a blank URL is the same no-photo state`() {
        rule.setContent {
            FrankTheme {
                ProductImage(
                    url = "   ",
                    contentDescription = null,
                    cornerRadius = 8.dp,
                )
            }
        }

        rule.onNodeWithTag("productImageUnavailable").assertExists()
        rule.onNodeWithTag("productImageLoading").assertDoesNotExist()
    }
}
