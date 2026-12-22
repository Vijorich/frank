package app.frank.chat

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import app.frank.chatvm.ChatViewModel
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The chat shows only the setup state while it cannot run a turn: no suggestions,
 * no transcript and no composer; picking a provider/model is the one action.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatSetupStateUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    private fun host(
        seedProvider: suspend ChatVmDepsHarness.() -> Unit,
        openedProviders: MutableList<Boolean> = mutableListOf(),
        openedModels: MutableList<Boolean> = mutableListOf(),
        withHistory: Boolean = false,
    ) {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "chatsetup_${System.nanoTime()}",
        ).apply { mkdirs() }
        val store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        val chat = store.create()
        if (withHistory) {
            store.appendMessage(chat.id, StoredMessage(role = "user", text = "hi"))
        }
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        runBlocking {
            harness.modelSelection.set(null)
            harness.seedProvider()
        }
        val runtime = harness.runtime()
        fun newManager() = harness.manager(
            store,
            CoroutineScope(Dispatchers.Main),
            runtimeOverride = runtime,
        )
        rule.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                ChatScreen(
                    chatId = chat.id,
                    vm = remember(chat.id) {
                        ChatViewModel(chat.id, store, newManager(), runtime)
                    },
                    deps = remember(chat.id) {
                        testChatScreenDeps(
                            store = store,
                            runtime = runtime,
                            vmFactory = { id -> ChatViewModel(id, store, newManager(), runtime) },
                        )
                    },
                    onOpenProviders = { openedProviders += true },
                    onOpenModels = { openedModels += true },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `no provider shows only status and connections action`() {
        val opened = mutableListOf<Boolean>()
        host(seedProvider = {}, openedProviders = opened)
        rule.onNodeWithText(ctx.getString(R.string.chat_no_provider_msg)).assertExists()
        rule.onNodeWithTag("chatNoProvider").assertExists()
        rule.onNodeWithTag("composerCapsule").assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.chat_empty_title)).assertDoesNotExist()
        rule.onNodeWithTag("suggestionButton0").assertDoesNotExist()
        rule.onNodeWithTag("chatNoProviderAction").performClick()
        assertTrue(opened.isNotEmpty())
    }

    @Test
    fun `connected provider without a model shows model status and model action`() {
        val opened = mutableListOf<Boolean>()
        host(
            seedProvider = { seedConnectedProvider("Fake", modelId = null) },
            openedModels = opened,
        )
        rule.onNodeWithText(ctx.getString(R.string.chat_no_model_msg)).assertExists()
        rule.onNodeWithTag("chatNoModel").assertExists()
        rule.onNodeWithTag("composerCapsule").assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.chat_empty_title)).assertDoesNotExist()
        rule.onNodeWithTag("chatNoModelAction").performClick()
        assertTrue(opened.isNotEmpty())
    }

    @Test
    fun `ready chat keeps suggestions and composer and hides setup state`() {
        host(seedProvider = { seedConnectedProvider("Fake", modelId = "gpt") })
        rule.onNodeWithTag("chatNoProvider").assertDoesNotExist()
        rule.onNodeWithTag("chatNoModel").assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.chat_empty_title)).assertExists()
        rule.onNodeWithTag("suggestionButton0").assertExists()
        rule.onNodeWithTag("composerCapsule").assertExists()
    }

    @Test
    fun `no provider keeps an existing transcript readable and only hides the composer`() {
        host(seedProvider = {}, withHistory = true)
        rule.onNodeWithText("hi").assertExists()
        rule.onNodeWithTag("chatNoProvider").assertDoesNotExist()
        rule.onNodeWithTag("chatNoProviderBanner").assertExists()
        rule.onNodeWithTag("composerCapsule").assertDoesNotExist()
        rule.onNodeWithTag("suggestionButton0").assertDoesNotExist()
    }
}
