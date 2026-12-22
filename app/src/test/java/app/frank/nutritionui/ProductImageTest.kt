package app.frank.nutritionui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductImageTest {

    @Test
    fun `only OFF HTTPS image hosts are fetched`() {
        assertTrue(
            isAllowedProductImageUrl(
                "https://images.openfoodfacts.org/images/products/3017620422003/front_en.1.200.jpg",
            ),
        )
        assertTrue(isAllowedProductImageUrl("https://static.openfoodfacts.org/a.jpg"))
        assertFalse(isAllowedProductImageUrl("http://images.openfoodfacts.org/a.jpg"))
        assertFalse(isAllowedProductImageUrl("https://example.com/a.jpg"))
        assertFalse(isAllowedProductImageUrl("https://images.openfoodfacts.org.evil.test/a.jpg"))
        assertFalse(isAllowedProductImageUrl("not a url"))
    }
}
