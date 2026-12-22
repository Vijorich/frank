@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.MetricSpec
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.heading

/** The sleep screen's extended reference: the 7–9 h norm, why regularity and
 * short sleep matter for a nutrition goal, evidence-based evening-routine
 * advice and the see-a-doctor red flags. Sleep is the one metric where a
 * one-line "normal range" is not enough — the advice changes with which side
 * of the band the user is on — so it gets a dedicated sheet instead of the
 * generic four-section MeasurementInfoSheet. */
@Composable
internal fun SleepInfoSheet(
    spec: MetricSpec,
    onDismiss: () -> Unit,
) {
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("sleep-info-sheet"),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            Text(
                stringResource(spec.labelRes),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24)
                    .heading(),
            )

            SleepSection(R.string.info_section_what, stringResource(spec.infoWhatRes))
            SleepSection(R.string.info_section_norm, stringResource(R.string.sleep_info_norm))
            SleepSection(
                R.string.sleep_info_regularity_title,
                stringResource(R.string.sleep_info_regularity)
            )
            SleepSection(
                R.string.sleep_info_appetite_title,
                stringResource(R.string.sleep_info_appetite)
            )

            SleepSectionTitle(R.string.sleep_info_advice_title)
            SleepBullet(stringResource(R.string.sleep_info_advice_caffeine))
            SleepBullet(stringResource(R.string.sleep_info_advice_alcohol))
            SleepBullet(stringResource(R.string.sleep_info_advice_light))
            SleepBullet(stringResource(R.string.sleep_info_advice_bedroom))
            SleepBullet(stringResource(R.string.sleep_info_advice_stimulus))
            SleepBullet(stringResource(R.string.sleep_info_advice_nap))
            SleepBullet(stringResource(R.string.sleep_info_advice_training))

            SleepSectionTitle(R.string.sleep_info_warnings_title)
            SleepBody(R.string.sleep_info_warning_apnea)
            SleepBody(R.string.sleep_info_warning_long)
            SleepBody(R.string.sleep_info_warning_insomnia)

            InfoSheetFooter(stringResource(R.string.sleep_info_source))
        }
    }
}

@Composable
private fun SleepSection(titleRes: Int, body: String) {
    Column(Modifier.padding(horizontal = Dimens.space24)) {
        Text(
            stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.heading(),
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SleepSectionTitle(titleRes: Int) {
    Text(
        stringResource(titleRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.heading().padding(horizontal = Dimens.space24),
    )
}

@Composable
private fun SleepBody(bodyRes: Int) {
    Text(
        stringResource(bodyRes),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = Dimens.space24),
    )
}

@Composable
private fun SleepBullet(body: String) {
    Row(Modifier.padding(horizontal = Dimens.space24)) {
        Text(
            stringResource(R.string.sleep_info_bullet),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.width(Dimens.space8))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
