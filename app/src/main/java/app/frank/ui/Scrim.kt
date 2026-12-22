package app.frank.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal const val ScrimContainerOpacity = 0.32f

@Composable
fun appScrimColor(): Color = MaterialTheme.colorScheme.scrim.copy(alpha = ScrimContainerOpacity)
