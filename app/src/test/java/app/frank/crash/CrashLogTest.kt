package app.frank.crash

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.frank.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashLogTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val crashDir = File(ctx.filesDir, "crash-logs")

    private var delegated: Throwable? = null
    private lateinit var previous: Thread.UncaughtExceptionHandler
    private var original: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        CrashLog.resetForTest()
        crashDir.deleteRecursively()
        original = Thread.getDefaultUncaughtExceptionHandler()
        delegated = null
        previous = Thread.UncaughtExceptionHandler { _, throwable -> delegated = throwable }
        Thread.setDefaultUncaughtExceptionHandler(previous)
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(original)
        CrashLog.resetForTest()
        crashDir.deleteRecursively()
    }

    @Test
    fun `uncaught exception writes a record and delegates to the previous handler`() {
        CrashLog.install(ctx)
        val boom = IllegalStateException("boom")

        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(
            Thread.currentThread(),
            boom,
        )

        assertSame(boom, delegated)
        val latest = CrashLog.latest(ctx)
        assertNotNull(latest)
        val text = latest!!.readText()
        assertTrue(text.startsWith("time: "))
        assertTrue(text.contains("version: ${BuildConfig.VERSION_NAME}"))
        assertTrue(text.contains("versionCode: ${BuildConfig.VERSION_CODE}"))
        assertTrue(text.contains("build: ${BuildConfig.BUILD_TYPE}"))
        assertTrue(text.contains("sdk: ${Build.VERSION.SDK_INT}"))
        assertTrue(text.contains("device: ${Build.MANUFACTURER} ${Build.MODEL}"))
        assertTrue(text.contains("thread: ${Thread.currentThread().name}"))
        assertTrue(text.contains("IllegalStateException: boom"))
    }

    @Test
    fun `latest is null before any record exists`() {
        assertNull(CrashLog.latest(ctx))
    }

    @Test
    fun `retention keeps the five newest records`() {
        crashDir.mkdirs()
        val base = System.currentTimeMillis() - 100_000
        (1..6).forEach { index ->
            File(crashDir, "crash-$index.txt").apply {
                writeText("old")
                setLastModified(base + index * 1_000L)
            }
        }

        CrashLog.install(ctx)
        CrashLog.recordNonFatal(IllegalStateException("background"))

        val remaining = crashDir.listFiles()!!.sortedBy { it.name }
        assertEquals(5, remaining.size)
        // crash-1 and crash-2 are the two oldest and fall out of the five-file window.
        assertEquals(
            listOf("crash-3.txt", "crash-4.txt", "crash-5.txt", "crash-6.txt"),
            remaining.map { it.name }.filter { it != CrashLog.latest(ctx)!!.name },
        )
    }
}
