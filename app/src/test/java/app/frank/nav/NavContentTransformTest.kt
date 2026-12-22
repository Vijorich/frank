package app.frank.nav

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavContentTransformTest {

    @get:Rule
    val rule = createComposeRule()

    private val motion = NavMotion(reducedMotion = false)
    private val initial = scene("initial")
    private val target = scene("target")

    @Test
    fun `tab switch moves both scenes on opposite sides instead of cross fading in place`() {
        val health = ownedScene("health", HealthRoute)
        val chats = ownedScene("chats", ChatListRoute)
        var current by mutableStateOf(health)
        rule.setContent {
            AnimatedContent(
                targetState = current,
                modifier = Modifier.size(120.dp).testTag("scene"),
                transitionSpec = { topLevelTransform(motion) },
            ) { scene ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (scene == health) Color.Red else Color.Green)
                        .testTag(if (scene == health) "outgoing" else "incoming")
                )
            }
        }

        val settledX = rule.onNodeWithTag("outgoing").fetchSemanticsNode().positionInRoot.x
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { current = chats }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(50)

            val outgoingX = rule.onNodeWithTag("outgoing").fetchSemanticsNode().positionInRoot.x
            val incomingX = rule.onNodeWithTag("incoming").fetchSemanticsNode().positionInRoot.x
            assertTrue(
                "the outgoing tab must leave toward the end (settled=$settledX outgoing=$outgoingX)",
                outgoingX > settledX,
            )
            assertTrue(
                "the incoming tab must enter from the start (incoming=$incomingX)",
                incomingX < settledX,
            )

            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
            assertEquals(0, rule.onAllNodesWithTag("outgoing").fetchSemanticsNodes().size)
            assertEquals(
                settledX,
                rule.onNodeWithTag("incoming").fetchSemanticsNode().positionInRoot.x,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `push and pop move the new screen twice as far as the parent`() {
        var forward by mutableStateOf(true)
        var current by mutableStateOf(initial)
        rule.setContent {
            AnimatedContent(
                targetState = current,
                modifier = Modifier.size(120.dp).testTag("scene"),
                transitionSpec = {
                    if (forward) forwardTransform(motion) else backwardTransform(motion)
                },
            ) { scene ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (scene == initial) Color.Red else Color.Green)
                        .testTag(if (scene == initial) "root" else "detail")
                )
            }
        }

        val settledX = rule.onNodeWithTag("root").fetchSemanticsNode().positionInRoot.x
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { current = target }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(50)
            val rootOutX = rule.onNodeWithTag("root").fetchSemanticsNode().positionInRoot.x
            val detailInX = rule.onNodeWithTag("detail").fetchSemanticsNode().positionInRoot.x
            assertTrue("the parent must move toward the start (x=$rootOutX)", rootOutX < settledX)
            assertTrue("the detail must enter from the end (x=$detailInX)", detailInX > settledX)
            assertTrue(
                "the incoming screen must travel farther than the parent " +
                    "(parent=${settledX - rootOutX} detail=${detailInX - settledX})",
                (detailInX - settledX) > (settledX - rootOutX),
            )

            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
            rule.runOnIdle {
                forward = false
                current = initial
            }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(50)
            val rootInX = rule.onNodeWithTag("root").fetchSemanticsNode().positionInRoot.x
            val detailOutX = rule.onNodeWithTag("detail").fetchSemanticsNode().positionInRoot.x
            assertTrue("the parent must return from the start (x=$rootInX)", rootInX < settledX)
            assertTrue("the detail must leave toward the end (x=$detailOutX)", detailOutX > settledX)

            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
            assertEquals(0, rule.onAllNodesWithTag("detail").fetchSemanticsNodes().size)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `forward hierarchy mirrors under RTL`() {
        var current by mutableStateOf(initial)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AnimatedContent(
                    targetState = current,
                    modifier = Modifier.size(120.dp).testTag("scene"),
                    transitionSpec = { forwardTransform(motion) },
                ) { scene ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(if (scene == initial) Color.Red else Color.Green)
                            .testTag(if (scene == initial) "root" else "detail")
                    )
                }
            }
        }

        val settledX = rule.onNodeWithTag("root").fetchSemanticsNode().positionInRoot.x
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { current = target }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(50)
            val rootOutX = rule.onNodeWithTag("root").fetchSemanticsNode().positionInRoot.x
            val detailInX = rule.onNodeWithTag("detail").fetchSemanticsNode().positionInRoot.x
            assertTrue("RTL parent must move toward the end (x=$rootOutX)", rootOutX > settledX)
            assertTrue("RTL detail must enter from the start (x=$detailInX)", detailInX < settledX)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `predictive pop previews the timed backward slide instead of fading through`() {
        // NavDisplay shares one pop lambda between the timed pop and the predictive
        // gesture (user decision 2026-12-04): the preview must show the same travel
        // the back button runs, not a fade-and-scale.
        val seekable = SeekableTransitionState<Scene<NavKey>>(initial)
        lateinit var scope: CoroutineScope
        rule.setContent {
            val transition = rememberTransition(seekable, label = "predictiveBack")
            scope = rememberCoroutineScope()
            transition.AnimatedContent(
                modifier = Modifier.size(120.dp).background(Color.Blue).testTag("scene"),
                // NavDisplay gives the exiting scene the top z-index during a pop.
                transitionSpec = {
                    backwardTransform(motion).apply { targetContentZIndex = -1f }
                },
            ) { scene ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (scene == initial) Color.Red else Color.Green)
                        .testTag(if (scene == initial) "current" else "destination")
                )
            }
        }

        fun seek(fraction: Float) {
            rule.runOnIdle { scope.launch { seekable.seekTo(fraction, target) } }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
        }

        rule.mainClock.autoAdvance = false
        try {
            seek(0.5f)
            val currentX = rule.onNodeWithTag("current").fetchSemanticsNode().positionInRoot.x
            val destinationX =
                rule.onNodeWithTag("destination").fetchSemanticsNode().positionInRoot.x
            assertTrue(
                "the current scene must leave toward the end (x=$currentX)",
                currentX > 0f,
            )
            assertTrue(
                "the destination must enter from the start (x=$destinationX)",
                destinationX < 0f,
            )

            seek(0f)
            val restored = rule.onNodeWithTag("current").fetchSemanticsNode().positionInRoot.x
            assertEquals(
                "seeking back to zero restores the current scene",
                0f,
                restored,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `the energy hero pair holds both scenes in place while the carry morphs`() {
        // The container pair: no scene travels — the shared element owns the motion —
        // so mid-transition both scenes stay centred on the settled position while
        // the fades and the centred zoom run (user decision 2026-12-04, zoom
        // 2026-12-08).
        var current by mutableStateOf(initial)
        rule.setContent {
            AnimatedContent(
                targetState = current,
                modifier = Modifier.size(120.dp).testTag("scene"),
                transitionSpec = { energyHeroTransform(motion) },
            ) { scene ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (scene == initial) Color.Red else Color.Green)
                        .testTag(if (scene == initial) "hub" else "diary")
                )
            }
        }

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { current = target }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(50)
            // The zoom pivots at each scene's centre, so the transformed top-left
            // shifts by up to half the scale delta; the centre is the invariant —
            // it can only move if a scene slides (a slide moves it by half a width).
            val sceneCenterX = rule.onNodeWithTag("scene")
                .fetchSemanticsNode().boundsInRoot.center.x
            assertEquals(
                "the hub must not slide out",
                sceneCenterX,
                rule.onNodeWithTag("hub").fetchSemanticsNode().boundsInRoot.center.x,
                0.5f,
            )
            assertEquals(
                "the diary must not slide in",
                sceneCenterX,
                rule.onNodeWithTag("diary").fetchSemanticsNode().boundsInRoot.center.x,
                0.5f,
            )

            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
            assertEquals(0, rule.onAllNodesWithTag("hub").fetchSemanticsNodes().size)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun scene(key: String): Scene<NavKey> = object : Scene<NavKey> {
        override val key: Any = key
        override val entries: List<NavEntry<NavKey>> = emptyList()
        override val previousEntries: List<NavEntry<NavKey>> = emptyList()
        override val content: @Composable () -> Unit get() = {}
    }

    private fun ownedScene(key: String, owner: NavKey): Scene<NavKey> = object : Scene<NavKey> {
        override val key: Any = key
        override val entries: List<NavEntry<NavKey>> = listOf(
            NavEntry(
                key = owner,
                contentKey = owner,
                metadata = mapOf(TAB_OWNER_METADATA_KEY to owner),
            ) { }
        )
        override val previousEntries: List<NavEntry<NavKey>> = emptyList()
        override val content: @Composable () -> Unit get() = {}
    }
}
