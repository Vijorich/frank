package app.frank.nav

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.MainActivity
import app.frank.providers.ConnectionsSection
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityAppDeepLinkTest {

    private fun deepLinkIntent(uri: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            .setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java)

    @Test
    fun `onNewIntent with settings path emits Settings target`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(MainActivity::class.java)
                .create()
                .newIntent(deepLinkIntent("frank://app/settings"))

            assertEquals(AppDeepLinks.Target.Settings, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `every allowed section emits its target`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(
                MainActivity::class.java,
                deepLinkIntent("frank://app/personas")
            )
                .create()
            Robolectric.buildActivity(
                MainActivity::class.java,
                deepLinkIntent("frank://app/providers")
            )
                .create()
            Robolectric.buildActivity(
                MainActivity::class.java,
                deepLinkIntent("frank://app/health")
            )
                .create()

            assertEquals(AppDeepLinks.Target.Personas, awaitItem())
            assertEquals(
                AppDeepLinks.Target.Connections(ConnectionsSection.PROVIDERS),
                awaitItem(),
            )
            assertEquals(AppDeepLinks.Target.Health, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onNewIntent with weight path emits Weight target`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(MainActivity::class.java)
                .create()
                .newIntent(deepLinkIntent("frank://app/weight"))

            assertEquals(AppDeepLinks.Target.Weight, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reminder action targets emit Water, Meal and ChatList`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(MainActivity::class.java)
                .create()
                .newIntent(deepLinkIntent("frank://app/water"))
            Robolectric.buildActivity(MainActivity::class.java)
                .create()
                .newIntent(deepLinkIntent("frank://app/meal"))
            Robolectric.buildActivity(MainActivity::class.java)
                .create()
                .newIntent(deepLinkIntent("frank://app/chats"))

            assertEquals(AppDeepLinks.Target.Water, awaitItem())
            assertEquals(AppDeepLinks.Target.Meal, awaitItem())
            assertEquals(AppDeepLinks.Target.ChatList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cold start with weight deep link stashes the target for the nav collector`() {
        AppDeepLinks.consumePending()
        Robolectric.buildActivity(MainActivity::class.java, deepLinkIntent("frank://app/weight"))
            .create()
        assertEquals(AppDeepLinks.Target.Weight, AppDeepLinks.consumePending())
        assertEquals(null, AppDeepLinks.consumePending())
    }

    @Test
    fun `wrong scheme is ignored`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(
                MainActivity::class.java,
                deepLinkIntent("https://app/settings")
            )
                .create()
                .newIntent(deepLinkIntent("https://app/settings"))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `wrong host is ignored`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(
                MainActivity::class.java,
                deepLinkIntent("frank://elsewhere/app/settings")
            )
                .create()
                .newIntent(deepLinkIntent("frank://evil/settings"))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `unknown or nested path is ignored`() = runTest {
        AppDeepLinks.requests.test {
            Robolectric.buildActivity(MainActivity::class.java, deepLinkIntent("frank://app/hack"))
                .create()
                .newIntent(deepLinkIntent("frank://app/settings/extra"))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }
}
