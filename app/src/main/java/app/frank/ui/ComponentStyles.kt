@file:OptIn(ExperimentalFoundationStyleApi::class)

package app.frank.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.style.ExperimentalFoundationStyleApi
import androidx.compose.foundation.style.Style
import androidx.compose.foundation.style.contentPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** M3's disabled content/icon opacity (component-tokens.md: 0.38f), shared by button
 *  content, list-row icons and the persona emoji picker. Disabled *container* alphas stay
 *  per component family: 0.12f for elevated containers, 0.04f for filled fields. */
internal const val DisabledContentAlpha = 0.38f

object FrankStyles {

    val widgetCardShape: RoundedCornerShape = RoundedCornerShape(Dimens.radiusSurface)

    @Composable
    fun widgetCard(): Style = run {
        val colors = MaterialTheme.colorScheme
        remember(colors) {
            Style {
                shape(widgetCardShape)
                background(colors.surfaceContainerLow)
            }
        }
    }

    @Composable
    fun assistantErrorCard(): Style = run {
        val colors = MaterialTheme.colorScheme
        remember(colors) {
            Style {
                shape(RoundedCornerShape(Dimens.radiusCallout))
                background(colors.errorContainer)
                contentPadding(Dimens.space20)
            }
        }
    }
}
