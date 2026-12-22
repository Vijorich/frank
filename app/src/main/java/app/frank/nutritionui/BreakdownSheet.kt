@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.nutrition.formatQuantity
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.heading
import app.frank.ui.uiLocale

data class BreakdownSpec(
    val title: String,
    val unitTemplate: Int,
    val rows: List<Pair<String, Double>>,
    /** Fraction digits every row and the total read at: the sheet's true precision
     *  (1 for grams, 0 for milligrams). The diary ladder row above the sheet shows a
     *  whole figure instead; this sheet is where the unrounded nutrient lives. */
    val decimals: Int = 1,
    val accent: Color = Color.Unspecified, // nutrient accent colour used by the design binding
)

@Composable
internal fun BreakdownSheet(
    spec: BreakdownSpec,
    onDismiss: () -> Unit,
) {
    val unit = stringResource(spec.unitTemplate)
    val locale = uiLocale()
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("breakdown-sheet")
                .padding(bottom = Dimens.space16),
        ) {
            Row(
                Modifier.padding(horizontal = Dimens.space24),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (spec.accent != Color.Unspecified) {
                    Box(
                        Modifier
                            .size(Dimens.space8)
                            .clip(CircleShape)
                            .background(spec.accent),
                    )
                    Spacer(Modifier.width(Dimens.space8))
                }
                Text(
                    stringResource(R.string.nutrition_breakdown_title_format, spec.title),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .heading(),
                )
            }
            Spacer(Modifier.height(Dimens.space4))
            if (spec.rows.isEmpty()) {
                Text(
                    stringResource(R.string.nutrition_breakdown_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.space24),
                )
            } else {
                // The sheet is the informational view: unlike the ladder row it
                // opened from, it keeps the nutrient's true precision, and states
                // the true day total above the per-meal contributions.
                val total = spec.rows.sumOf { it.second }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space24, vertical = Dimens.space4),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.nutrition_breakdown_total),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Dimens.space8))
                    Text(
                        unit.format(formatQuantity(total, locale, spec.decimals)),
                        style = FrankTextStyles.rowValue(MaterialTheme.typography),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(Dimens.space4))
                spec.rows.forEach { (name, value) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.space24, vertical = Dimens.space4),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(Dimens.space8))
                        Text(
                            unit.format(formatQuantity(value, locale, spec.decimals)),
                            style = FrankTextStyles.rowValue(MaterialTheme.typography),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
