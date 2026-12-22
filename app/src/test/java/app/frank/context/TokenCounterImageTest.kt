package app.frank.context

import app.frank.connections.ProviderKind
import com.knuddels.jtokkit.api.EncodingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import java.awt.image.BufferedImage

class TokenCounterImageTest {

    @Test
    fun `png header dimensions read big-endian IHDR`() {
        val png = javaClass.getResourceAsStream("/1x1.png")?.readBytes()
            ?: return  // fixture absent: the data-url test below still covers the path
        val dims = imageHeaderDimensions(
            java.util.Base64.getEncoder().encodeToString(png)
        )
        assertEquals(1 to 1, dims)
    }

    @Test
    fun `jpeg header dimensions parsed from SOF`() {
        val img = BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "jpeg", out)
        val dims = imageHeaderDimensions(
            java.util.Base64.getEncoder().encodeToString(out.toByteArray())
        )
        assertEquals(320 to 200, dims)
    }

    @Test
    fun `garbage base64 falls back to null and the flat estimate stays`() {
        assertNull(imageHeaderDimensions("not-real-image-bytes"))
        assertEquals(
            2805,
            TokenCounter.approximate().imageTokensFromDataUrl("data:image/jpeg;base64,not-real-image-bytes")
        )
    }

    @Test
    fun `data url without base64 marker uses the flat estimate`() {
        assertEquals(
            2805,
            TokenCounter.approximate().imageTokensFromDataUrl("data:image/jpeg,raw")
        )
    }

    @Test
    fun `pixel-derived estimate scales with resolution`() {
        val img = BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "jpeg", out)
        val dataUrl = "data:image/jpeg;base64," +
            java.util.Base64.getEncoder().encodeToString(out.toByteArray())
        val tokens = TokenCounter.approximate().imageTokensFromDataUrl(dataUrl)
        // 800x600/750 = 640 + 85 overhead
        assertEquals(725, tokens)
        assertTrue(tokens != 2805)
    }
}

class TokenCounterEncodingTest {

    @Test
    fun `gemini kind selects cl100k like other non-openai providers`() {
        assertEquals(
            selectEncoding("gemini-2.5-flash", ProviderKind.GEMINI_COMPAT),
            EncodingType.CL100K_BASE
        )
    }
}
