package app.frank.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.frank.ui.Dimens
import app.frank.ui.RowIndicationShape

/**
 * The one interaction surface for technical chat rows: process summary, tool
 * result and reasoning. Geometry matches the diary date and macro cells: the
 * surface starts 8dp inside the 16dp transcript gutter, the 8dp content inset
 * puts the leading icon on the content line, and the 48dp target keeps the tap
 * comfortable. Do not hand-roll a fourth variant.
 *
 * [stateDescription] is the expand/collapse state ("Expanded"/"Collapsed").
 * The [onClickLabel] names the action; together they let a screen reader say
 * both what the row is and what the tap will do.
 */
@Composable
internal fun ProcessRow(
    onClick: (() -> Unit)?,
    onClickLabel: String?,
    modifier: Modifier = Modifier,
    stateDescription: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    // The caller's modifier (testTag, mostly) covers the full interactive surface,
    // including the 48dp minimum target the row's own padding does not fill.
    Box(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space8)
                .minimumInteractiveComponentSize()
                .clip(RowIndicationShape)
                .semantics {
                    if (stateDescription != null) this.stateDescription = stateDescription
                }
                .then(
                    if (onClick == null) {
                        Modifier
                    } else {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClickLabel = onClickLabel,
                            onClick = onClick,
                        )
                    }
                )
                .padding(Dimens.space8),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
            content = content,
        )
    }
}
