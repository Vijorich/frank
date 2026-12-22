package app.frank.onboarding

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.SettingsDataStore
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.health.ActivityLevel
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.llm.LlmModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OnboardingGateTest {

    private fun conn(modelId: String?) = ProviderConnection(
        kind = ProviderKind.OPENAI_COMPAT,
        displayName = "Test provider",
        modelId = modelId,
    )

    private val connected = ConnectionStatus.Connected(models = listOf(LlmModel("m1")))

    @Test
    fun `next enabled requires connected and model chosen when AI is on`() {
        assertTrue(providerStepNextEnabled(true, listOf(conn("m1") to connected)))
    }

    @Test
    fun `opting out of AI opens the provider gate without a connection`() {
        assertTrue(providerStepNextEnabled(false, emptyList()))
    }

    @Test
    fun `connected without model keeps gate closed`() {
        assertFalse(providerStepNextEnabled(true, listOf(conn(null) to connected)))
    }

    @Test
    fun `model chosen but not connected keeps gate closed`() {
        assertFalse(
            providerStepNextEnabled(
                true,
                listOf(conn("m1") to ConnectionStatus.Disconnected)
            )
        )
        assertFalse(
            providerStepNextEnabled(
                true,
                listOf(conn("m1") to ConnectionStatus.Validating)
            )
        )
        assertFalse(
            providerStepNextEnabled(
                true,
                listOf(
                    conn("m1") to ConnectionStatus.HttpError(
                        401,
                        "bad key"
                    )
                )
            )
        )
        assertFalse(
            providerStepNextEnabled(
                true,
                listOf(conn("m1") to ConnectionStatus.NetworkError("offline"))
            )
        )
    }

    @Test
    fun `any qualifying connection opens the gate`() {
        val rows = listOf(
            conn(null) to connected,
            conn("m1") to ConnectionStatus.Disconnected,
            conn("m2") to connected,
        )
        assertTrue(providerStepNextEnabled(true, rows))
    }

    @Test
    fun `empty connection list keeps gate closed`() {
        assertFalse(providerStepNextEnabled(true, emptyList()))
    }

    @Test
    fun `connected rows without a model are not surfaced by the gate`() {
        assertFalse(providerStepNextEnabled(true, listOf(conn(null) to connected)))
    }

    @Test
    fun `you gate requires a name, a birth date and an explicit sex`() {
        val dob = "1990-01-01"
        assertFalse(youStepNextEnabled(HealthProfile()))
        assertFalse(youStepNextEnabled(HealthProfile(name = "Alex")))
        assertFalse(youStepNextEnabled(HealthProfile(name = " ", birthDateIso = dob, sex = Sex.MALE)))
        assertFalse(youStepNextEnabled(HealthProfile(name = "Alex", birthDateIso = dob)))
        assertFalse(
            youStepNextEnabled(
                HealthProfile(name = "Alex", birthDateIso = dob, sex = Sex.UNSPECIFIED)
            )
        )
        assertFalse(
            youStepNextEnabled(HealthProfile(name = "Alex", birthDateIso = "not-a-date", sex = Sex.MALE))
        )
        assertTrue(youStepNextEnabled(HealthProfile(name = "Alex", birthDateIso = dob, sex = Sex.MALE)))
        assertTrue(youStepNextEnabled(HealthProfile(name = "Alex", birthDateIso = dob, sex = Sex.FEMALE)))
    }

    @Test
    fun `body gate requires height weight and activity`() {
        val complete = HealthProfile(heightCm = 175f, activityLevel = ActivityLevel.SEDENTARY)
        assertFalse(bodyStepNextEnabled(HealthProfile(), hasWeight = true))
        assertFalse(bodyStepNextEnabled(complete, hasWeight = false))
        assertFalse(bodyStepNextEnabled(complete.copy(heightCm = null), hasWeight = true))
        assertFalse(bodyStepNextEnabled(complete.copy(activityLevel = null), hasWeight = true))
        assertTrue(bodyStepNextEnabled(complete, hasWeight = true))
    }

    @Test
    fun `bmi categories map to goal directions`() {
        assertEquals(
            app.frank.health.GoalDirection.GAIN,
            goalDirectionForBmiCategory(app.frank.nutrition.WeightStats.BmiCategory.UNDER),
        )
        assertEquals(
            app.frank.health.GoalDirection.MAINTAIN,
            goalDirectionForBmiCategory(app.frank.nutrition.WeightStats.BmiCategory.NORMAL),
        )
        assertEquals(
            app.frank.health.GoalDirection.LOSE,
            goalDirectionForBmiCategory(app.frank.nutrition.WeightStats.BmiCategory.OVER),
        )
        assertEquals(
            app.frank.health.GoalDirection.LOSE,
            goalDirectionForBmiCategory(app.frank.nutrition.WeightStats.BmiCategory.OBESE),
        )
    }

    @Test
    fun `first run page list has seven pages`() {
        assertEquals(
            listOf(
                OnboardingPage.YOU,
                OnboardingPage.BODY,
                OnboardingPage.FOOD,
                OnboardingPage.GOALS,
                OnboardingPage.PROVIDER,
                OnboardingPage.APPEARANCE,
                OnboardingPage.WELCOME,
            ),
            onboardingPages(),
        )
        assertEquals(7, onboardingPages().size)
    }

    @Test
    fun `first page helper follows the active page list`() {
        val pages = onboardingPages()
        assertTrue(onboardingIsFirstPage(pages.first(), pages))
        assertNull(onboardingPreviousPage(pages.first(), pages))
        assertNull(onboardingNextPage(pages.last(), pages))
        assertEquals(pages[1], onboardingNextPage(pages[0], pages))
        assertEquals(pages[0], onboardingPreviousPage(pages[1], pages))
    }

    @Test
    fun `ordinals and progress use the active page list length`() {
        val pages = onboardingPages()
        assertEquals(1, onboardingStepOrdinal(OnboardingPage.YOU, pages))
        assertEquals(4, onboardingStepOrdinal(OnboardingPage.GOALS, pages))
        assertEquals(7, onboardingStepOrdinal(OnboardingPage.WELCOME, pages))
        assertEquals(1f / 7f, onboardingProgressFraction(OnboardingPage.YOU, pages), 1e-6f)
        assertEquals(4f / 7f, onboardingProgressFraction(OnboardingPage.GOALS, pages), 1e-6f)
        assertEquals(1.0f, onboardingProgressFraction(OnboardingPage.WELCOME, pages), 1e-6f)
    }

    @Test
    fun `progress never goes backwards`() {
        val pages = onboardingPages()
        var last = 0f
        for (page in pages) {
            val fraction = onboardingProgressFraction(page, pages)
            assertTrue("progress regressed at $page", fraction > last)
            last = fraction
        }
        assertEquals(1.0f, last, 1e-6f)
    }

    @Test
    fun `only goals and provider keep skip`() {
        val firstRun = onboardingPages()
        assertEquals(
            OnboardingPage.PROVIDER,
            onboardingSkipTarget(OnboardingPage.GOALS, firstRun),
        )
        assertEquals(
            OnboardingPage.APPEARANCE,
            onboardingSkipTarget(OnboardingPage.PROVIDER, firstRun),
        )
        for (page in firstRun - setOf(OnboardingPage.GOALS, OnboardingPage.PROVIDER)) {
            assertNull("unexpected skip on $page", onboardingSkipTarget(page, firstRun))
        }
    }

    @Test
    fun `finishing marks onboarding done in prefs`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        runBlocking {
            SettingsDataStore.of(ctx, OnboardingPrefs.FILE_NAME)
                .editNow { it.remove(OnboardingPrefs.keyDone) }
        }
        // The StateFlow mirror is seeded once per JVM and other test classes in the
        // same sandbox call setDone, so the not-done precondition is asserted on disk.
        assertFalse(
            SettingsDataStore.of(ctx, OnboardingPrefs.FILE_NAME)
                .readBlocking()[OnboardingPrefs.keyDone] ?: false,
        )

        OnboardingPrefs.setDone(ctx)

        assertTrue(OnboardingPrefs.isDone.value)
    }
}
