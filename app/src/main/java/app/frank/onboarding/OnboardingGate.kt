package app.frank.onboarding

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.health.birthDate
import app.frank.nutrition.WeightStats

/** The provider step advances automatically when the user opts out of AI; with AI
 *  on, it waits for a connected provider with a chosen default model. */
fun providerStepNextEnabled(
    aiEnabled: Boolean,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): Boolean =
    !aiEnabled || connections.any { (c, s) ->
        s is ConnectionStatus.Connected && c.modelId != null
    }

/** Onboarding's identity gate: name, birth date and an explicit sex are required
 *  before the wizard leaves the You page. A stored "Prefer not to say" value does not
 *  pass because onboarding offers only male/female. */
fun youStepNextEnabled(profile: HealthProfile): Boolean =
    profile.name.isNotBlank() &&
        birthDate(profile.birthDateIso) != null &&
        (profile.sex == Sex.MALE || profile.sex == Sex.FEMALE)

/** Onboarding's body gate: height, current weight and activity level are required
 *  before the wizard leaves the Body page. */
fun bodyStepNextEnabled(profile: HealthProfile, hasWeight: Boolean): Boolean =
    profile.heightCm != null && profile.activityLevel != null && hasWeight

/** Goals-step preselect: the WHO weight category of the user's BMI maps straight
 *  to a goal direction (underweight gains, normal maintains, overweight and
 *  obesity lose). Only seeds the blank "Not set"; the user retunes after. */
fun goalDirectionForBmiCategory(category: WeightStats.BmiCategory): GoalDirection =
    when (category) {
        WeightStats.BmiCategory.UNDER -> GoalDirection.GAIN
        WeightStats.BmiCategory.NORMAL -> GoalDirection.MAINTAIN
        WeightStats.BmiCategory.OVER, WeightStats.BmiCategory.OBESE -> GoalDirection.LOSE
    }

enum class OnboardingPage {
    YOU,
    BODY,
    FOOD,
    GOALS,
    PROVIDER,
    APPEARANCE,
    WELCOME,
}

fun onboardingPages(): List<OnboardingPage> = listOf(
    OnboardingPage.YOU,
    OnboardingPage.BODY,
    OnboardingPage.FOOD,
    OnboardingPage.GOALS,
    OnboardingPage.PROVIDER,
    OnboardingPage.APPEARANCE,
    OnboardingPage.WELCOME,
)

/** Only the two pages with a real gate keep an explicit Skip: invalid Goals and an
 *  unconnected Provider. Every other page advances with an always-enabled Next. */
fun onboardingSkipTarget(page: OnboardingPage, pages: List<OnboardingPage>): OnboardingPage? {
    if (page != OnboardingPage.GOALS && page != OnboardingPage.PROVIDER) return null
    val index = pages.indexOf(page)
    if (index < 0) return null
    return pages.getOrNull(index + 1)
}

fun onboardingNextPage(page: OnboardingPage, pages: List<OnboardingPage>): OnboardingPage? {
    val index = pages.indexOf(page)
    if (index < 0) return null
    return pages.getOrNull(index + 1)
}

fun onboardingPreviousPage(page: OnboardingPage, pages: List<OnboardingPage>): OnboardingPage? {
    val index = pages.indexOf(page)
    if (index <= 0) return null
    return pages.getOrNull(index - 1)
}

fun onboardingIsFirstPage(page: OnboardingPage, pages: List<OnboardingPage>): Boolean =
    pages.firstOrNull() == page

/** 1-based human ordinal for TalkBack ("Step X of N"), monotonic with the fraction. */
fun onboardingStepOrdinal(page: OnboardingPage, pages: List<OnboardingPage>): Int {
    val index = pages.indexOf(page)
    return if (index < 0) 1 else index + 1
}

/** Progress fraction aligned with [onboardingStepOrdinal]: the bar and the TalkBack
 *  ordinal ("Step X of N") must tell the same story — the first page shows 1/N, not an
 *  empty bar, and the last page reads 1.0. */
fun onboardingProgressFraction(page: OnboardingPage, pages: List<OnboardingPage>): Float =
    onboardingStepOrdinal(page, pages) / pages.size.toFloat()
