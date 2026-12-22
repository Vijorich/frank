package app.frank.context

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContextSettingsTest {

    private fun ctx(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `flags default to documented values`() {
        val s = ContextSettings(ctx())
        assertTrue(s.profileContextEnabled.value)
        assertTrue(s.memoryContextEnabled.value)
        assertTrue(s.systemDataContextEnabled.value)
        assertTrue(s.weeklyContextEnabled.value)
    }

    @Test
    fun `templates default to ContextTemplates`() {
        val s = ContextSettings(ctx())
        assertEquals(ContextTemplates.SYSTEM_DATA, s.systemDataTemplate.value)
        assertEquals(ContextTemplates.PROFILE, s.profileTemplate.value)
        assertEquals(ContextTemplates.MEMORY, s.memoryTemplate.value)
        assertEquals(ContextTemplates.WEEKLY, s.weeklyTemplate.value)
    }

    @Test
    fun `setters persist across instances`() {
        val first = ContextSettings(ctx())
        first.setProfileContextEnabled(true)
        first.setMemoryContextEnabled(false)
        first.setSystemDataContextEnabled(false)
        first.setWeeklyContextEnabled(false)
        first.setSystemDataTemplate("S {{DATE}}")
        first.setProfileTemplate("P {{USERNAME}}")
        first.setMemoryTemplate("M {{MEMORY}}")
        first.setWeeklyTemplate("W {{WEEKLY_SNAPSHOT}}")

        val second = ContextSettings(ctx())
        assertTrue(second.profileContextEnabled.value)
        assertFalse(second.memoryContextEnabled.value)
        assertFalse(second.systemDataContextEnabled.value)
        assertFalse(second.weeklyContextEnabled.value)
        assertEquals("S {{DATE}}", second.systemDataTemplate.value)
        assertEquals("P {{USERNAME}}", second.profileTemplate.value)
        assertEquals("M {{MEMORY}}", second.memoryTemplate.value)
        assertEquals("W {{WEEKLY_SNAPSHOT}}", second.weeklyTemplate.value)
    }

    @Test
    fun `template writes are capped at the shared maximum and restores keep stored data`() {
        val s = ContextSettings(ctx())
        val tooLong = "x".repeat(ContextTemplates.MAX_TEMPLATE_LENGTH + 250)
        s.setProfileTemplate(tooLong)
        assertEquals(ContextTemplates.MAX_TEMPLATE_LENGTH, s.profileTemplate.value.length)
        // A backup restore must not silently truncate user-authored text; the editor
        // counter surfaces the cap on the next user edit.
        s.replaceAll(ContextSettingsSnapshot(systemDataTemplate = tooLong))
        assertEquals(tooLong, s.systemDataTemplate.value)
        assertEquals(tooLong, ContextSettings(ctx()).systemDataTemplate.value)
    }

    @Test
    fun `replaceAll restores flags and templates`() {
        val s = ContextSettings(ctx())
        s.setProfileContextEnabled(true)
        s.setMemoryContextEnabled(false)
        s.setSystemDataContextEnabled(false)
        s.setWeeklyContextEnabled(false)
        s.setProfileTemplate("custom")
        s.setSystemDataTemplate("custom")
        s.setMemoryTemplate("custom")
        s.setWeeklyTemplate("custom")

        s.replaceAll(ContextSettingsSnapshot())

        assertTrue(s.profileContextEnabled.value)
        assertTrue(s.memoryContextEnabled.value)
        assertTrue(s.systemDataContextEnabled.value)
        assertTrue(s.weeklyContextEnabled.value)
        assertEquals(ContextTemplates.SYSTEM_DATA, s.systemDataTemplate.value)
        assertEquals(ContextTemplates.PROFILE, s.profileTemplate.value)
        assertEquals(ContextTemplates.MEMORY, s.memoryTemplate.value)
        assertEquals(ContextTemplates.WEEKLY, s.weeklyTemplate.value)
    }
}
