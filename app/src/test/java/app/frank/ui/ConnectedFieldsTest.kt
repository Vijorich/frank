package app.frank.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ConnectedFieldsTest {

    private val base = RoundedCornerShape(12.dp)
    private val inner = RoundedCornerShape(4.dp)

    private fun radii(shape: Shape): FloatArray {
        val r = shape as RoundedCornerShape
        val density = Density(1f)
        return floatArrayOf(
            r.topStart.toPx(Size.Zero, density),
            r.topEnd.toPx(Size.Zero, density),
            r.bottomEnd.toPx(Size.Zero, density),
            r.bottomStart.toPx(Size.Zero, density),
        )
    }

    @Test
    fun `a lone field keeps the base radius on every corner`() {
        assertArrayEquals(
            floatArrayOf(12f, 12f, 12f, 12f),
            radii(connectedFieldShape(0, 1, base, inner)),
            0f,
        )
    }

    @Test
    fun `the leading field shrinks only its bottom corners`() {
        assertArrayEquals(
            floatArrayOf(12f, 12f, 4f, 4f),
            radii(connectedFieldShape(0, 2, base, inner)),
            0f,
        )
    }

    @Test
    fun `the trailing field shrinks only its top corners`() {
        assertArrayEquals(
            floatArrayOf(4f, 4f, 12f, 12f),
            radii(connectedFieldShape(1, 2, base, inner)),
            0f,
        )
    }

    @Test
    fun `a middle field shrinks all four corners`() {
        assertArrayEquals(
            floatArrayOf(4f, 4f, 4f, 4f),
            radii(connectedFieldShape(1, 3, base, inner)),
            0f,
        )
    }

    @Test
    fun `an out-of-range index falls back to the base shape`() {
        assertArrayEquals(
            floatArrayOf(12f, 12f, 12f, 12f),
            radii(connectedFieldShape(-1, 2, base, inner)),
            0f,
        )
        assertArrayEquals(
            floatArrayOf(12f, 12f, 12f, 12f),
            radii(connectedFieldShape(2, 2, base, inner)),
            0f,
        )
    }

    @Test
    fun `corner shape resolves its radii at outline time`() {
        // The consumer's density converts the resolved corner sizes: the shape
        // itself depends on nothing from composition.
        val shape = StaticCornersShape(
            topStart = RoundedCornerShape(12.dp).topStart,
            topEnd = RoundedCornerShape(8.dp).topEnd,
            bottomEnd = RoundedCornerShape(8.dp).bottomEnd,
            bottomStart = RoundedCornerShape(8.dp).bottomStart,
        )
        val density = Density(1f)
        val size = Size(100f, 40f)

        val outline = shape.createOutline(size, LayoutDirection.Ltr, density) as Outline.Rounded
        assertEquals(12f, outline.roundRect.topLeftCornerRadius.x, 0f)
        assertEquals(8f, outline.roundRect.topRightCornerRadius.x, 0f)
        assertEquals(8f, outline.roundRect.bottomRightCornerRadius.x, 0f)
        assertEquals(8f, outline.roundRect.bottomLeftCornerRadius.x, 0f)
    }
}
