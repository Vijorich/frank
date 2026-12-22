package app.frank.chatvm

import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The group rules the request builder and the context sheet share. */
class ToolGroupsTest {

    private fun def(name: String) = ToolDef(
        function = ToolFunctionDef(
            name = name,
            description = name,
            parameters = buildJsonObject {},
        ),
    )

    private val all = listOf(
        def("log_meal"),
        def("bulk_import_meals"),
        def("export_all_data"),
        def("get_activity_summary"),
        def("get_energy_expenditure"),
        def("get_current_time"),
    )

    private fun kept(importExport: Boolean, healthReads: Boolean) =
        ToolGroups.filter(all, importExport = importExport, healthReads = healthReads)
            .map { it.function.name }

    @Test
    fun `both groups off leaves only the everyday tools`() {
        assertEquals(
            listOf("log_meal", "get_current_time"),
            kept(importExport = false, healthReads = false),
        )
    }

    @Test
    fun `each toggle admits exactly its own group`() {
        assertEquals(
            listOf("log_meal", "bulk_import_meals", "export_all_data", "get_current_time"),
            kept(importExport = true, healthReads = false),
        )
        assertEquals(
            listOf("log_meal", "get_activity_summary", "get_energy_expenditure", "get_current_time"),
            kept(importExport = false, healthReads = true),
        )
        assertEquals(all.map { it.function.name }, kept(importExport = true, healthReads = true))
    }

    @Test
    fun `hidden and always-visible names never overlap`() {
        val hideable = ToolGroups.IMPORT_EXPORT + ToolGroups.HEALTH_READS
        assertTrue(
            "a toggle must never hide a tool other descriptions point at",
            hideable.intersect(ToolGroups.ALWAYS_VISIBLE).isEmpty(),
        )
        assertTrue(ToolGroups.IMPORT_EXPORT.intersect(ToolGroups.HEALTH_READS).isEmpty())
        ToolGroups.ALWAYS_VISIBLE.forEach { name ->
            assertFalse(name, ToolGroups.isHidden(name, importExport = false, healthReads = false))
        }
    }

    @Test
    fun `the request assembler adds the kitchen group only when its toggle is on`() {
        var read = false
        val household = {
            read = true
            listOf(def("get_shopping_list"))
        }
        val off = ToolGroups.defsFor(
            all,
            householdDefs = household,
            importExport = false,
            healthReads = false,
            householdEnabled = false,
        )
        assertEquals(listOf("log_meal", "get_current_time"), off.map { it.function.name })
        assertFalse("a disabled kitchen group must not be enumerated", read)

        val on = ToolGroups.defsFor(
            all,
            householdDefs = household,
            importExport = false,
            healthReads = false,
            householdEnabled = true,
        )
        assertEquals(
            listOf("log_meal", "get_current_time", "get_shopping_list"),
            on.map { it.function.name },
        )
        assertTrue(read)
    }

    @Test
    fun `the memory toggle hides every memory tool and refuses execution names`() {
        val memory = listOf(
            def("remember_fact"),
            def("update_fact"),
            def("forget_fact"),
            def("list_memories"),
        )
        val kept = ToolGroups.filter(memory, importExport = true, healthReads = true, memoryEnabled = false)
        assertTrue(kept.isEmpty())
        assertEquals(
            memory.map { it.function.name },
            ToolGroups.filter(memory, importExport = true, healthReads = true, memoryEnabled = true)
                .map { it.function.name },
        )
        memory.forEach { d ->
            assertTrue(ToolGroups.isHidden(d.function.name, true, true, memoryEnabled = false))
            assertFalse(ToolGroups.isHidden(d.function.name, true, true, memoryEnabled = true))
        }
        val defs = ToolGroups.defsFor(
            all + memory,
            householdDefs = { emptyList() },
            importExport = true,
            healthReads = true,
            householdEnabled = false,
            memoryEnabled = false,
        ).map { it.function.name }
        assertTrue(defs.none { it in ToolGroups.MEMORY })
        assertTrue(defs.contains("log_meal"))
    }

    @Test
    fun `the request assembler filters the nutrition subgroups itself`() {
        val names = ToolGroups.defsFor(
            all,
            householdDefs = { emptyList() },
            importExport = true,
            healthReads = false,
            householdEnabled = false,
        ).map { it.function.name }
        assertTrue("bulk_import_meals", "bulk_import_meals" in names)
        assertFalse("get_activity_summary", "get_activity_summary" in names)
    }
}
