package app.frank.backup

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.StringsResolver
import app.frank.nutrition.NutritionBackup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BackupReadmeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val backup = FullBackup(
        exportedAtIso = "2026-01-01T00:00:00Z",
        nutrition = NutritionBackup(),
    )

    private fun readme(context: Context): String {
        val build = localizedFullBackupReadme(
            StringsResolver { resId, args -> context.getString(resId, *args) }
        )
        return build(backup, 2, 1)
    }

    @Test
    fun `english readme describes the archive without shouting`() {
        val text = readme(context)
        assertTrue(text.contains("Complete snapshot"))
        assertFalse(text.contains("THE COMPLETE SNAPSHOT"))
        assertTrue(text.contains("chat photo files: 2"))
        assertTrue(text.contains("progress photo files: 1"))
    }

    @Test
    fun `readme follows the app locale`() {
        val ruContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag("ru"))
            }
        )
        val text = readme(ruContext)
        assertTrue(text.contains("Полный снимок"))
        assertTrue(text.contains("Настройки"))
        assertTrue(text.contains("файлы фото чатов: 2"))
        assertTrue(text.contains("файлы фото прогресса: 1"))
    }
}
