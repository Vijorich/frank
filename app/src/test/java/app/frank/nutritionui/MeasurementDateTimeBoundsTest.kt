package app.frank.nutritionui

import androidx.compose.material3.DatePickerDefaults
import app.frank.ui.datePickerSelectableDates
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The date pickers' selectable-day math: both bounds are inclusive (the bound day
 * itself, usually "today", stays pickable) and a max bound refuses every later day,
 * so a weight or measurement entry can never be stamped in the future.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MeasurementDateTimeBoundsTest {

    private val today = LocalDate.of(2026, 1, 15)

    private fun utcMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun `a max bound keeps today selectable and refuses tomorrow`() {
        val dates = datePickerSelectableDates(maxDate = today)
        assertTrue(dates.isSelectableDate(utcMillis(today)))
        assertFalse(dates.isSelectableDate(utcMillis(today.plusDays(1))))
    }

    @Test
    fun `a min bound keeps today selectable and refuses yesterday`() {
        val dates = datePickerSelectableDates(minDate = today)
        assertTrue(dates.isSelectableDate(utcMillis(today)))
        assertFalse(dates.isSelectableDate(utcMillis(today.minusDays(1))))
    }

    @Test
    fun `without bounds every date stays selectable`() {
        assertSame(DatePickerDefaults.AllDates, datePickerSelectableDates())
    }
}
