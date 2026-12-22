package app.frank.ui

import androidx.compose.runtime.Composable
import app.frank.settings.KeepScreenOnMode
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.MutableStateFlow

object ChatKeepAwake {
    val chatVisible = MutableStateFlow(false)
}

@Composable
fun KeepScreenOnEffect(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
}

fun KeepScreenOnMode.isActive(chatVisible: Boolean, turnRunning: Boolean): Boolean = when (this) {
    KeepScreenOnMode.OFF -> false
    KeepScreenOnMode.WHILE_RUN -> turnRunning
    KeepScreenOnMode.ON_CHAT -> chatVisible
    KeepScreenOnMode.ALWAYS -> true
}
