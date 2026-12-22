package app.frank.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The body-value warnings: the pure decision is pinned so both behaviours
 *  survive UI reworks. */
@RunWith(RobolectricTestRunner::class)
class BodyWarningsTest {

    private fun profile(
        heightCm: Float? = 175f,
        direction: GoalDirection? = null,
    ): HealthProfile = HealthProfile(
        birthDateIso = "1990-01-01",
        sex = Sex.MALE,
        heightCm = heightCm,
        goalDirection = direction,
    )

    @Test
    fun `lose goal on an underweight bmi warns`() {
        // 45 kg at 175 cm is BMI ~14.7 — underweight.
        val w = bodyWarnings(profile(direction = GoalDirection.LOSE), currentWeightKg = 45f)
        assertTrue(BodyWarning.UNDERWEIGHT_LOSE_GOAL in w)
    }

    @Test
    fun `lose goal on a healthy bmi does not warn`() {
        val w = bodyWarnings(profile(direction = GoalDirection.LOSE), currentWeightKg = 80f)
        assertTrue(BodyWarning.UNDERWEIGHT_LOSE_GOAL !in w)
    }

    @Test
    fun `maintain goal on an underweight bmi does not warn`() {
        val w = bodyWarnings(profile(direction = GoalDirection.MAINTAIN), currentWeightKg = 45f)
        assertTrue(BodyWarning.UNDERWEIGHT_LOSE_GOAL !in w)
    }

    @Test
    fun `implausible height warns`() {
        val w = bodyWarnings(profile(heightCm = 300f), currentWeightKg = 80f)
        assertTrue(BodyWarning.IMPLAUSIBLE in w)
    }

    @Test
    fun `implausible weight warns`() {
        val w = bodyWarnings(profile(), currentWeightKg = 5f)
        assertTrue(BodyWarning.IMPLAUSIBLE in w)
    }

    @Test
    fun `plausible values without a goal warn nothing`() {
        assertEquals(emptySet<BodyWarning>(), bodyWarnings(profile(), currentWeightKg = 80f))
    }
}
