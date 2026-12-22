package app.frank.chat

import androidx.compose.runtime.CompositionLocalProvider
import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.capture.PhotoAttachment
import app.frank.ui.FrankTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatComposerTest {

    @get:Rule
    val rule = createComposeRule()

    private fun photo() =
        PhotoAttachment(uri = "content://x", dataUrl = "data:image/png;base64,xx")

    private val png1x1 =
        "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="

    @Test
    fun `send tapped when idle calls on send not on cancel`() {
        var sent: String? = null
        var cancelled = false
        rule.setContent {
            ChatComposer(
                photos = listOf(photo()).toImmutableList(),
                onSend = { sent = it; true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                isRunning = false,
                onCancel = { cancelled = true },
            )
        }
        rule.onNodeWithContentDescription("Send").performClick()
        assertEquals("", sent)
        assertTrue(!cancelled)
    }

    @Test
    fun `mic button hidden when voice input unavailable`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                voiceInputEnabled = false,
            )
        }
        rule.onNodeWithTag("voiceButton").assertDoesNotExist()
    }

    @Test
    fun `mic button shown when voice input available`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                voiceInputEnabled = true,
            )
        }
        rule.onNodeWithTag("voiceButton").assertIsDisplayed()
    }

    @Test
    fun `typing swaps the mic for the send button`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                voiceInputEnabled = true,
            )
        }
        rule.onNodeWithTag("voiceButton").assertIsDisplayed()
        rule.onNodeWithTag("sendButton").assertDoesNotExist()
        rule.onNodeWithTag("composerCapsule").performTextInput("Dinner")
        rule.onNodeWithTag("sendButton").assertIsDisplayed()
        rule.onNodeWithTag("voiceButton").assertDoesNotExist()
    }

    @Test
    fun `a suggestion replaces the draft instead of appending to it`() {
        val suggestion = mutableStateOf<String?>(null)
        var sent: String? = null
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { sent = it; true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                suggestionToInsert = suggestion.value,
                onSuggestionInserted = { suggestion.value = null },
            )
        }
        rule.onNodeWithTag("composerCapsule").performTextInput("Log my dinner")
        rule.runOnIdle { suggestion.value = "How much water do I need?" }
        rule.waitForIdle()
        rule.onNodeWithTag("sendButton").performClick()
        assertEquals("How much water do I need?", sent)
    }

    @Test
    fun `two suggestions in a row keep only the second`() {
        val suggestion = mutableStateOf<String?>(null)
        var sent: String? = null
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { sent = it; true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                suggestionToInsert = suggestion.value,
                onSuggestionInserted = { suggestion.value = null },
            )
        }
        rule.runOnIdle { suggestion.value = "Log my dinner" }
        rule.waitForIdle()
        rule.runOnIdle { suggestion.value = "How much water do I need?" }
        rule.waitForIdle()
        rule.onNodeWithTag("sendButton").performClick()
        assertEquals("How much water do I need?", sent)
    }

    @Test
    fun `tap while running fires on cancel not on send`() {
        var sent: String? = null
        var cancelled = false
        rule.setContent {
            ChatComposer(
                photos = listOf(photo()).toImmutableList(),
                onSend = { sent = it; true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                isRunning = true,
                onCancel = { cancelled = true },
            )
        }
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
        rule.onNodeWithContentDescription("Message").assertExists()
        rule.onAllNodes(
            SemanticsMatcher.expectValue(
                SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button,
            )
        ).let { nodes ->
            nodes[nodes.fetchSemanticsNodes().size - 1].performClick()
        }
        assertTrue(cancelled)
        assertEquals(null, sent)
    }

    @Test
    fun `stop button carries content description when running`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                isRunning = true,
                onCancel = {},
            )
        }
        rule.onNodeWithContentDescription("Stop").assertExists()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    @Test
    fun `attach icons use correct glyphs`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithContentDescription("Attach photo").performClick()
        rule.onNodeWithText("Gallery").assertIsDisplayed()
        rule.onNodeWithText("Camera").assertIsDisplayed()
    }

    @Test
    fun `ime enter inserts newline only button sends`() {
        var sent: String? = null
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { sent = it; true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithTag("composerCapsule").performTextInput("line1\nline2")
        rule.onNodeWithTag("composerCapsule").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default),
        )
        assertEquals(null, sent)
        rule.onNodeWithContentDescription("Send").performClick()
        assertTrue(
            "button sends the typed text, got: $sent",
            sent?.contains("line1") == true && sent.contains("line2")
        )
    }

    @Test
    fun `many lines cap composer height at five and a half lines`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithTag("composerCapsule")
            .performTextInput((1..5).joinToString("\n") { "line$it" })
        rule.waitForIdle()
        val five = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot.height
        rule.onNodeWithTag("composerCapsule")
            .performTextInput("\n" + (6..12).joinToString("\n") { "line$it" })
        rule.waitForIdle()
        val twelve = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot.height
        rule.onNodeWithTag("composerCapsule")
            .performTextInput("\n" + (13..40).joinToString("\n") { "line$it" })
        rule.waitForIdle()
        val forty = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            "five lines must still grow past five (five=$five, twelve=$twelve)",
            twelve > five,
        )
        assertTrue(
            "composer height must cap at 5.5 visible lines (twelve=$twelve, forty=$forty)",
            kotlin.math.abs(forty - twelve) < 2f,
        )
    }

    @Test
    fun `multiline text grows capsule height`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        val single = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot.height
        rule.onNodeWithTag("composerCapsule").performTextInput("a\nb\nc")
        rule.waitForIdle()
        val multi = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            "capsule must grow with line count (single=$single, multi=$multi)",
            multi > single
        )
    }

    @Test
    fun `capsule box height animates through an intermediate frame`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.waitForIdle()
        val box = rule.onNodeWithTag("composerCapsuleBox", useUnmergedTree = true)
        val start = box.fetchSemanticsNode().boundsInRoot.height
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("composerCapsule").performTextInput("a\nb\nc")
            val heights = mutableListOf<Float>()
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                heights.add(box.fetchSemanticsNode().boundsInRoot.height)
            }
            val settled = heights.last()
            assertTrue(
                "capsule box must grow with lines (start=$start settled=$settled)",
                settled > start + 1f,
            )
            assertTrue(
                "capsule box must pass through an intermediate height (heights=$heights)",
                heights.any { it > start + 0.5f && it < settled - 0.5f },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion snaps the capsule box height`() {
        setAnimatorScale(0f)
        try {
            rule.setContent {
                FrankTheme {
                    ChatComposer(
                        photos = persistentListOf(),
                        onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                    )
                }
            }
            rule.waitForIdle()
            val box = rule.onNodeWithTag("composerCapsuleBox", useUnmergedTree = true)
            val start = box.fetchSemanticsNode().boundsInRoot.height
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("composerCapsule").performTextInput("a\nb\nc")
                repeat(4) {
                    rule.mainClock.advanceTimeByFrame()
                    rule.waitForIdle()
                }
                val expanded = box.fetchSemanticsNode().boundsInRoot.height
                assertTrue(
                    "capsule box must grow under reduced motion (start=$start expanded=$expanded)",
                    expanded > start + 1f,
                )
                rule.mainClock.advanceTimeBy(500)
                assertEquals(
                    "no intermediate capsule height frame under reduced motion",
                    expanded,
                    box.fetchSemanticsNode().boundsInRoot.height,
                    0.5f,
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    @Test
    fun `tapping thumbnail opens lightbox and close dismisses`() {
        rule.setContent {
            ChatComposer(
                photos = listOf(photo().copy(dataUrl = png1x1)).toImmutableList(),
                onSend = { false }, onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("photoThumb").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("attachmentLightbox", useUnmergedTree = true).assertDoesNotExist()
        val thumbNode =
            rule.onNodeWithTag("photoThumb", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "thumb must carry OnClickAction",
            thumbNode.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick),
        )
        rule.onNodeWithTag("photoThumb", useUnmergedTree = true).performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.OnClick,
        )
        rule.waitForIdle()
        rule.onNodeWithTag("attachmentLightbox", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("lightboxClose", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("attachmentLightbox", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp-mdpi", fontScale = 2f)
    fun `composer stays named with a draft at 200 percent`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithContentDescription("Message").assertExists()
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertIsDisplayed()

        rule.onNodeWithTag("composerCapsule").performTextInput("Dinner")

        rule.onNodeWithContentDescription("Message").assertExists()
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h800dp-mdpi", fontScale = 2f)
    fun `Russian composer stays named with photo and text at 200 percent`() {
        rule.setContent {
            ChatComposer(
                photos = listOf(photo()).toImmutableList(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithContentDescription("Сообщение").assertExists()
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertIsDisplayed()

        rule.onNodeWithTag("composerCapsule").performTextInput("Ужин")

        rule.onNodeWithContentDescription("Сообщение").assertExists()
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertDoesNotExist()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `an unsent draft survives state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                isRunning = false,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("composerCapsule").performTextInput("Remember the oats")
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("composerCapsule").assertTextContains("Remember the oats")
    }

    @Test
    fun `empty composer shows a hint that typing hides`() {
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { true },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("composerCapsule").performTextInput("Dinner")
        rule.onNodeWithTag("composerHint", useUnmergedTree = true).assertDoesNotExist()
        // The name survives the hint: TalkBack keeps identifying the field.
        rule.onNodeWithContentDescription("Message").assertExists()
    }

    @Test
    fun `rejected send keeps the draft`() {
        var sent: String? = null
        rule.setContent {
            ChatComposer(
                photos = persistentListOf(),
                onSend = { sent = it; false },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithTag("composerCapsule").performTextInput("Dinner")
        rule.onNodeWithTag("sendButton").performClick()
        assertEquals("Dinner", sent)
        rule.onNodeWithTag("composerCapsule").assertTextContains("Dinner")
    }

    @Test
    fun `pending photo shows encoding with a live region`() {
        rule.setContent {
            ChatComposer(
                photos = listOf(
                    PhotoAttachment(uri = "content://x", dataUrl = null),
                ).toImmutableList(),
                onSend = { false },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithTag("sendButtonEncoding").assertIsDisplayed()
        rule.onNodeWithTag("sendButton").assertDoesNotExist()
        rule.onNodeWithTag("stopButton").assertDoesNotExist()
        rule.onNodeWithTag("sendButtonEncoding").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.LiveRegion,
                LiveRegionMode.Polite,
            ),
        )
    }

    @Test
    fun `photo chips name their position for removal`() {
        rule.setContent {
            ChatComposer(
                photos = listOf(
                    PhotoAttachment(uri = "content://x"),
                    PhotoAttachment(uri = "content://y"),
                ).toImmutableList(),
                onSend = { false },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.onNodeWithContentDescription("Remove attachment 1 of 2").assertExists()
        rule.onNodeWithContentDescription("Remove attachment 2 of 2").assertExists()
    }

    @Test
    fun `rtl places attach and trailing on opposite edges`() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ChatComposer(
                    photos = persistentListOf(),
                    onSend = { false },
                    onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                    voiceInputEnabled = false,
                )
            }
        }
        val attach = rule.onNodeWithTag("attachButton").fetchSemanticsNode().boundsInRoot
        val send = rule.onNodeWithTag("sendButton").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "attach must sit on the right in RTL (attach=${attach.center.x}, send=${send.center.x})",
            attach.center.x > send.center.x,
        )
        val hint = rule.onNodeWithTag("composerHint", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val capsule = rule.onNodeWithTag("composerCapsule").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "hint must align to the right in RTL (hint=${hint.center.x}, capsule=${capsule.center.x})",
            hint.center.x > capsule.center.x,
        )
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `an open attachment preview survives state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            ChatComposer(
                photos = listOf(photo().copy(dataUrl = png1x1)).toImmutableList(),
                onSend = { false },
                onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("photoThumb", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("photoThumb", useUnmergedTree = true).performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.OnClick,
        )
        rule.waitForIdle()
        rule.onNodeWithTag("attachmentLightbox", useUnmergedTree = true).assertExists()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("attachmentLightbox", useUnmergedTree = true).assertExists()
    }
}
