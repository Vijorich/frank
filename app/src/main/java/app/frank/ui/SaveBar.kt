package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.frank.R

/**
 * Sticky save action for an editor with unsaved changes. Entering and leaving are
 * bottom-anchored so the bar rises from the edge instead of appearing under the
 * thumb (§3.5, [SaveBarDisclosure]); a host that scrolls its content under the bar
 * reserves the matching tail through [dirtySaveBarClearance].
 */
@Composable
fun DirtySaveBar(
    visible: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = stringResource(R.string.action_save),
    /** False when the host already applies the bottom safe-drawing inset
     *  (AppFullscreenDialog): the bar must not add a second one. */
    applyBottomInset: Boolean = true,
) {
    SaveBarDisclosure(visible = visible, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dirtySaveBarContainer")
                .semantics { liveRegion = LiveRegionMode.Polite }
                .then(
                    if (applyBottomInset) {
                        Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(Dimens.space16),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppButton(
                onClick = onSave,
                enabled = enabled,
                size = AppButtonSize.M,
                modifier = Modifier
                    .widthIn(max = Dimens.formContentMaxWidth)
                    .fillMaxWidth()
                    .testTag("dirtySaveBar"),
            ) { Text(label) }
        }
    }
}
