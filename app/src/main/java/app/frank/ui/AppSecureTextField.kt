package app.frank.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType

/** Secure keyboard defaults (no autocorrect/suggestions, password type) mirrored from M3. */
private val SecureKeyboardOptions = KeyboardOptions(
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
)

internal fun secureKeyboardOptions(obfuscated: Boolean, base: KeyboardOptions): KeyboardOptions =
    base.copy(
        keyboardType = if (obfuscated) KeyboardType.Password else KeyboardType.PasswordVisible,
    )

/**
 * Material secure text field for secrets (API keys): the platform marks it as a password
 * field and obfuscates the glyphs. [obfuscated] is the caller's show/hide toggle — hidden
 * and visible states are explicit so the system "show passwords" setting cannot flip a
 * field the user chose to hide.
 *
 * Carries the same validation slots as [AppTextField] (DESIGN.md §5.5): a secret field's
 * error is an explanatory [supportingText], never a bare red outline.
 */
@Composable
fun AppSecureTextField(
    state: TextFieldState,
    obfuscated: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supportingText: String? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = SecureKeyboardOptions,
    /** Enter on the secret's last field: wire it to the dialog's submit so the
     *  keyboard's own affordance commits. Null leaves the platform default. */
    onKeyboardAction: KeyboardActionHandler? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val empty by remember(state) { computedStateOf { state.text.isEmpty() } }
    // The label float and the indicator-thickness animation run on the
    // re-tokenized spec (DESIGN.md §3.5 "Text-field label"); the field's
    // opacity and colour animations keep the ambient scheme.
    FieldLabelMotion {
        SecureTextField(
            state = state,
            modifier =
                modifier
                    .semantics { if (isError && supportingText != null) error(supportingText) }
                    .heightIn(min = AppTextFieldSize.Standard.minHeight)
                    .stableHeightWhileLabelAnimates(labelMinimized = focused || !empty),
            enabled = enabled,
            label = { PinnedLineHeightText(label) },
            // Same validation swap as AppTextField (DESIGN.md §3.5 "Icon action slots").
            trailingIcon = {
                val transform = iconContentTransform()
                AnimatedContent(
                    targetState = isError,
                    transitionSpec = { transform },
                    contentAlignment = Alignment.CenterEnd,
                    label = "secureFieldTrailingAction",
                ) { error ->
                    if (error) FieldTrailingContent(trailingIcon) else trailingIcon?.invoke()
                }
            },
            supportingText = supportingText?.let { text ->
                { Text(text, modifier = if (isError) Modifier.clearAndSetSemantics {} else Modifier) }
            },
            isError = isError,
            textObfuscationMode = if (obfuscated) TextObfuscationMode.Hidden else TextObfuscationMode.Visible,
            keyboardOptions = secureKeyboardOptions(obfuscated, keyboardOptions),
            onKeyboardAction = onKeyboardAction,
            shape = TextFieldDefaults.roundedShape,
            colors = TextFieldDefaults.tonalColors(),
            interactionSource = interactionSource,
        )
    }
}
