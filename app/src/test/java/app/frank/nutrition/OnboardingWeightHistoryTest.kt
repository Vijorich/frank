package app.frank.nutrition

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnboardingWeightHistoryTest {

    @Test
    fun `wizard edits replace only the onboarding draft on an empty history`() {
        val repo = TestRepos.nutrition()
        runBlocking {
            repo.logOnboardingWeight(80_000.0, "2026-06-01T08:00:00Z")
            repo.logOnboardingWeight(79_500.0, "2026-06-01T09:00:00Z")
            val list = repo.weight.value
            assertEquals(1, list.size)
            assertEquals(79_500.0, list.single().weightG, 0.0)
            assertTrue(list.single().idempotencyKey.startsWith("onboarding:"))
        }
    }

    @Test
    fun `a restored history survives the wizard intact`() {
        val repo = TestRepos.nutrition()
        runBlocking {
            repo.logWeight(80_000.0, "2026-06-01T08:00:00Z", "k1")
            repo.logWeight(81_000.0, "2026-06-02T08:00:00Z", "k2")
            // A restore lands (fresh install flow) and the wizard then runs:
            repo.logOnboardingWeight(79_000.0, "2026-06-03T08:00:00Z")
            // The wizard's second edit replaces only its own draft:
            repo.logOnboardingWeight(78_500.0, "2026-06-03T09:00:00Z")

            val list = repo.weight.value
            assertEquals(3, list.size)
            val restored = list.filter { !it.idempotencyKey.startsWith("onboarding:") }
            assertEquals(listOf(80_000.0, 81_000.0), restored.map { it.weightG })
            val draft = list.single { it.idempotencyKey.startsWith("onboarding:") }
            assertEquals(78_500.0, draft.weightG, 0.0)
        }
    }
}
