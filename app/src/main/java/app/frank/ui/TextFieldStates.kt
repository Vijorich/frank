package app.frank.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop

/**
 * A [TextFieldState] kept in sync with a one-way, externally owned value. Use it when the
 * value is computed by the caller and the field is display-only.
 */
@Composable
fun rememberSyncedTextFieldState(value: String): TextFieldState =
    run {
        val state = rememberTextFieldState(value)
        LaunchedEffect(value) {
            if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        }
        state
    }

/**
 * A [TextFieldState] for a draft string that also lives outside the field (a ViewModel or a
 * list item): user edits flow up through [onValueChange], external changes flow back into the
 * field. This is the documented way to keep value-based architecture on top of state-based
 * text fields; prefer passing a hoisted [TextFieldState] where the caller owns no string.
 *
 * A programmatic external change is echoed back through [onValueChange] once, so the callback
 * must accept being called with the value it already holds.
 */
@Composable
fun rememberDraftTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
): TextFieldState =
    run {
        val state = rememberSyncedTextFieldState(value)
        val currentOnChange by rememberUpdatedState(onValueChange)
        LaunchedEffect(state) {
            snapshotFlow { state.text.toString() }
                .drop(1) // snapshotFlow emits the current value on collection start; the draft has it
                .collect { currentOnChange(it) }
        }
        state
    }
