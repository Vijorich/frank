package app.frank.chatvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * A user-toggled tool group gates the EXECUTOR, not just its definitions: with the
 * group off, a hallucinated call for one of its tools has to land on the unknown-tool
 * error instead of executing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KitchenToggleDispatchTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun call(name: String, args: String) =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    private fun addItem(name: String) = call(
        "add_shopping_item",
        buildJsonObject {
            putJsonArray("items") {
                add(
                    buildJsonObject {
                        put("name", name)
                        put("quantity", 1.0)
                    },
                )
            }
            put("reason", "kitchen toggle test")
        }.toString(),
    )

    @Test
    fun `a household call is refused while the kitchen toggle is off and routed once it is on`() =
        runTest {
            val dir = Files.createTempDirectory("kitchen-toggle").toFile()
            val chatStore = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
            val settings = ChatSettings(context).apply { setHouseholdTools(false) }
            val harness = ChatVmDepsHarness(chatVmOkEngine())
            val manager = harness.manager(
                store = chatStore,
                scope = this,
                runtimeOverride = harness.runtime(chatSettingsOverride = settings),
            )
            val session = manager.session("chat-1")

            val refused = session.tools.tools.execute(addItem("Milk"))
            assertTrue(refused.isError)
            assertEquals(ToolResultText.unknownTool("add_shopping_item"), refused.contentText)

            // Same session, toggle flipped on: the executor resolves the toggle per
            // call, so the very next call routes (a captured toggle would stay stale).
            settings.setHouseholdTools(true)
            val accepted = session.tools.tools.execute(addItem("Bread"))
            assertFalse(accepted.isError)

            val list = session.tools.tools.execute(call("get_shopping_list", "{}"))
            assertFalse(list.isError)
            assertTrue(list.contentText.contains("Bread"))
            // The refused call never executed: it left nothing in the repository.
            assertFalse(list.contentText.contains("Milk"))
        }

    @Test
    fun `import-export and health-read groups default on and gate defs and dispatch when off`() =
        runTest {
            val dir = Files.createTempDirectory("tool-groups").toFile()
            val chatStore = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
            val settings = ChatSettings(context)
            val harness = ChatVmDepsHarness(chatVmOkEngine())
            val manager = harness.manager(
                store = chatStore,
                scope = this,
                runtimeOverride = harness.runtime(chatSettingsOverride = settings),
            )
            val session = manager.session("chat-1")

            val defaults = session.tools.toolDefs().map { it.function.name }
            assertTrue(defaults.contains("bulk_import_meals"))
            assertTrue(defaults.contains("export_all_data"))
            assertTrue(defaults.contains("get_activity_summary"))
            assertTrue(defaults.contains("get_energy_expenditure"))

            // Once switched off, the names are absent from the request ...
            settings.setImportExportTools(false)
            settings.setHealthReads(false)
            val off = session.tools.toolDefs().map { it.function.name }
            assertFalse(off.contains("bulk_import_meals"))
            assertFalse(off.contains("export_all_data"))
            assertFalse(off.contains("get_activity_summary"))
            assertFalse(off.contains("get_energy_expenditure"))
            // ... while the tools other descriptions point at stay.
            assertTrue(off.contains("get_current_time"))
            assertTrue(off.contains("set_timezone"))

            // ... and a hallucinated call for a hidden name never reaches the tool.
            val refused = session.tools.tools.execute(call("export_all_data", "{}"))
            assertTrue(refused.isError)
            assertEquals(ToolResultText.unknownTool("export_all_data"), refused.contentText)

            // Flipping the toggles back on mid-session reaches the very next request and dispatch:
            // the executor resolves them per call, not once at session start.
            settings.setImportExportTools(true)
            settings.setHealthReads(true)
            val on = session.tools.toolDefs().map { it.function.name }
            assertTrue(on.contains("bulk_import_meals"))
            assertTrue(on.contains("export_all_data"))
            assertTrue(on.contains("get_activity_summary"))
            assertTrue(on.contains("get_energy_expenditure"))

            val reached = session.tools.tools.execute(call("get_energy_expenditure", "{}"))
            // Whatever the read reports about missing history, it is no longer the
            // unknown-tool gate: the call reached the tool.
            assertNotEquals(
                ToolResultText.unknownTool("get_energy_expenditure"),
                reached.contentText,
            )
        }
}
