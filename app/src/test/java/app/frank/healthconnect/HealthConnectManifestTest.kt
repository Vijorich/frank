package app.frank.healthconnect

import android.content.pm.PackageManager
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.MetricKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Guards the permission-request flow twice over: the strings produced at runtime by
 * [HealthPermission] must be declared in the manifest (otherwise the Health Connect
 * permission sheet silently grants nothing), and the literals in
 * [HealthConnectTypes] must match those runtime strings (otherwise the sync filters
 * against permissions it never declared).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HealthConnectManifestTest {

    private fun declaredPermissions(): Set<String> {
        val app = RuntimeEnvironment.getApplication()
        return app.packageManager
            .getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            ?.toSet()
            ?: emptySet()
    }

    @Test
    fun `runtime read permissions are declared in the manifest`() {
        val missing = HealthConnectTypes.allRead.filterNot { it in declaredPermissions() }
        assertTrue("Manifest is missing Health Connect permissions: $missing", missing.isEmpty())
    }

    @Test
    fun `runtime write permissions are declared in the manifest`() {
        val missing = HealthConnectTypes.write.filterNot { it in declaredPermissions() }
        assertTrue(
            "Manifest is missing Health Connect write permissions: $missing",
            missing.isEmpty()
        )
    }

    @Test
    fun `the opt-in history permission is declared in the manifest`() {
        assertTrue(
            "Without the manifest declaration the history permission sheet " +
                "silently grants nothing",
            HealthConnectTypes.HISTORY_READ in declaredPermissions(),
        )
    }

    @Test
    fun `type literals match the SDK permission strings`() {
        val expected = mapOf(
            "android.permission.health.READ_STEPS" to HealthPermission.getReadPermission(StepsRecord::class),
            "android.permission.health.READ_SLEEP" to HealthPermission.getReadPermission(
                SleepSessionRecord::class
            ),
            "android.permission.health.READ_EXERCISE" to HealthPermission.getReadPermission(
                ExerciseSessionRecord::class
            ),
            "android.permission.health.READ_ACTIVE_CALORIES_BURNED" to
                HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            "android.permission.health.READ_RESTING_HEART_RATE" to
                HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            "android.permission.health.READ_WEIGHT" to HealthPermission.getReadPermission(
                WeightRecord::class
            ),
            "android.permission.health.READ_BODY_FAT" to HealthPermission.getReadPermission(
                BodyFatRecord::class
            ),
            "android.permission.health.READ_HEIGHT" to HealthPermission.getReadPermission(
                HeightRecord::class
            ),
            "android.permission.health.READ_TOTAL_CALORIES_BURNED" to
                HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
            "android.permission.health.READ_VO2_MAX" to
                HealthPermission.getReadPermission(Vo2MaxRecord::class),
            "android.permission.health.READ_HEART_RATE_VARIABILITY" to
                HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
            "android.permission.health.READ_HYDRATION" to
                HealthPermission.getReadPermission(HydrationRecord::class),
            "android.permission.health.READ_MENSTRUATION" to
                HealthPermission.getReadPermission(MenstruationPeriodRecord::class),
            "android.permission.health.READ_BLOOD_GLUCOSE" to
                HealthPermission.getReadPermission(BloodGlucoseRecord::class),
            "android.permission.health.READ_BLOOD_PRESSURE" to
                HealthPermission.getReadPermission(BloodPressureRecord::class),
            "android.permission.health.READ_OXYGEN_SATURATION" to
                HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            "android.permission.health.READ_RESPIRATORY_RATE" to
                HealthPermission.getReadPermission(RespiratoryRateRecord::class),
            "android.permission.health.READ_BODY_TEMPERATURE" to
                HealthPermission.getReadPermission(BodyTemperatureRecord::class),
            "android.permission.health.READ_BASAL_METABOLIC_RATE" to
                HealthPermission.getReadPermission(BasalMetabolicRateRecord::class),
            "android.permission.health.READ_DISTANCE" to
                HealthPermission.getReadPermission(DistanceRecord::class),
            "android.permission.health.READ_FLOORS_CLIMBED" to
                HealthPermission.getReadPermission(FloorsClimbedRecord::class),
            "android.permission.health.READ_HEART_RATE" to
                HealthPermission.getReadPermission(HeartRateRecord::class),
            // The history-depth permission is a platform constant with no
            // record-class mapping in connect-client 1.1.0, so it is pinned
            // as the literal the platform defines.
            "android.permission.health.READ_HEALTH_DATA_HISTORY" to
                "android.permission.health.READ_HEALTH_DATA_HISTORY",
            "android.permission.health.WRITE_WEIGHT" to HealthPermission.getWritePermission(
                WeightRecord::class
            ),
            "android.permission.health.WRITE_HYDRATION" to HealthPermission.getWritePermission(
                HydrationRecord::class
            ),
            "android.permission.health.WRITE_NUTRITION" to HealthPermission.getWritePermission(
                NutritionRecord::class
            ),
            "android.permission.health.WRITE_BODY_FAT" to HealthPermission.getWritePermission(
                BodyFatRecord::class
            ),
        )
        val literals = HealthConnectTypes.day.values + HealthConnectTypes.samples.values +
            HealthConnectTypes.HEIGHT + HealthConnectTypes.HYDRATION_READ +
            HealthConnectTypes.MENSTRUATION_READ + HealthConnectTypes.HISTORY_READ +
            HealthConnectTypes.write
        assertEquals(expected.keys, literals.toSet())
        expected.forEach { (literal, sdk) ->
            assertEquals("SDK string drifted for $literal", sdk, literal)
        }
    }

    @Test
    fun `every day metric maps to a permission`() {
        assertEquals(
            setOf(
                MetricKind.STEPS, MetricKind.SLEEP_MINUTES, MetricKind.ACTIVE_MINUTES,
                MetricKind.ACTIVE_CALORIES, MetricKind.RESTING_HR,
                MetricKind.STRENGTH_MINUTES, MetricKind.TOTAL_CALORIES,
                MetricKind.VO2_MAX, MetricKind.HRV_RMSSD,
                MetricKind.BASAL_METABOLIC_RATE, MetricKind.DISTANCE,
                MetricKind.FLOORS_CLIMBED, MetricKind.HEART_RATE_AVG,
                MetricKind.HEART_RATE_MAX, MetricKind.HEART_RATE_MIN,
            ),
            HealthConnectTypes.day.keys,
        )
    }
}
