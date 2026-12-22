package app.frank.onboarding

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.ui.Dimens
import app.frank.ui.heading

/** Onboarding's final page: a quiet welcome, with the Start action in the footer. */
@Composable
internal fun WelcomeStep() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16),
    ) {
        Text(
            stringResource(R.string.onb_welcome_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .heading()
                .testTag("wizard-welcome"),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_welcome_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
