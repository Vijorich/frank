package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderStore
import app.frank.health.Sex
import app.frank.models.ModelSelection
import app.frank.onboarding.OnboardingScreen
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Onboarding first page (You) at the review default size; the walked flow
 * through every page is [FlowsVisualReview].
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class OnboardingVisualReview {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `onboarding`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.logWeight(80_000.0, Instant.now().toString())
        profiles.update { it.copy(name = "Alex", heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        val registry = ConnectionRegistry(
            ProviderStore(reviewContext(), fileName = "visual_review_onboarding_${System.nanoTime()}"),
            ObfuscatedKeyVault(reviewContext()),
            ConnectionValidator(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        val deps = onboardingScreenDeps(
            repo = repo,
            profiles = profiles,
            registry = registry,
            modelSelection = ModelSelection(reviewContext()),
        )
        rule.setContent {
            ReviewChrome { OnboardingScreen(onDone = {}, deps = deps) }
        }
        rule.snap("onboarding")
    }
}
