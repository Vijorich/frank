package app.frank.chat

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PhotoCarouselUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val pngPayload =
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="

    /** Unique refs with identical pixels: the composer's duplicate-URI guard means a
     *  real message never carries the same image twice, and the carousel keys by ref. */
    private fun png(index: Int = 0) = "data:image/png;slot=$index;base64,$pngPayload"

    private fun msg(images: List<String>) =
        StoredMessage(role = "user", text = "hi", images = images)

    private fun waitUntilTagExists(tag: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `photo count badge shows position and total`() {
        rule.setContent { MessageBubble(msg(List(3) { png(it) })) }
        waitUntilTagExists("photoCountBadge")
        rule.onNodeWithText("1/3", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `single photo has no badge and no show all button`() {
        rule.setContent { MessageBubble(msg(listOf(png()))) }
        waitUntilTagExists("photoPager")
        rule.onNodeWithTag("photoPager", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("photoCountBadge", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("photoShowAll", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tapping photo opens lightbox and close dismisses`() {
        rule.setContent { MessageBubble(msg(listOf(png()))) }
        waitUntilTagExists("photoImage")
        rule.onNodeWithTag("imageLightbox", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("photoImage", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("imageLightbox", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("imageLightboxClose", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("imageLightbox", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `show all opens grid and grid item opens lightbox`() {
        rule.setContent { MessageBubble(msg(List(6) { png(it) })) }
        waitUntilTagExists("photoShowAll")
        rule.onNodeWithTag("photoShowAll", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photoGridOverlay", useUnmergedTree = true).assertExists()
        waitUntilTagExists("photoGridItem-0")
        rule.onNodeWithTag("photoGridItem-0", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("imageLightbox", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("imageLightboxClose", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photoGridOverlay", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("photoGridClose", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photoGridOverlay", useUnmergedTree = true).assertDoesNotExist()
    }
}
