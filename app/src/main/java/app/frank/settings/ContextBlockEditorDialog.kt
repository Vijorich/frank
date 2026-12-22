@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.context.ContextBlock
import app.frank.context.ContextTemplates
import app.frank.context.PromptVariables
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFullscreenDialog
import app.frank.ui.AppIconButton
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.FullscreenDialogBody
import app.frank.ui.RowIndicationShape
import app.frank.ui.heading

private val SYSTEM_DATA_VARIABLES = listOf("DATE", "TIMEZONE", "LOCALE", "WIDGETS_STATUS")
private val PROFILE_VARIABLES = listOf(
    "USERNAME",
    "AGE",
    "HEIGHT_CM",
    "WEIGHT_KG",
    "BMI",
    "SEX",
    "ACTIVITY_LEVEL",
    "GOAL",
    "TARGET_WEIGHT_KG",
    "ALLERGIES",
    "HEALTH_CONDITIONS",
    "LIKED_FOODS",
    "DISLIKED_FOODS",
)
private val MEMORY_VARIABLES = listOf("MEMORY")
private val WEEKLY_VARIABLES = listOf("WEEKLY_SNAPSHOT")

internal fun blockVariables(block: ContextBlock): Map<String, String> {
    val allowed = when (block) {
        ContextBlock.SYSTEM_DATA -> SYSTEM_DATA_VARIABLES
        ContextBlock.PROFILE -> PROFILE_VARIABLES
        ContextBlock.MEMORY -> MEMORY_VARIABLES
        ContextBlock.WEEKLY -> WEEKLY_VARIABLES
    }.toSet()
    return PromptVariables.catalog().filterKeys { it.removeSurrounding("{{", "}}") in allowed }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextBlockEditorDialog(
    block: ContextBlock,
    enabled: Boolean,
    template: String,
    vars: PromptVariables,
    defaultTemplate: String,
    onSave: (template: String, enabled: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var previewMode by rememberSaveable { mutableStateOf(false) }
    var enabledDraft by rememberSaveable(block, enabled) { mutableStateOf(enabled) }
    val field = rememberSaveable(block, template, saver = TextFieldState.Saver) {
        TextFieldState(template)
    }
    var showVariables by rememberSaveable { mutableStateOf(false) }

    // Dirty = template or include toggle drifted from the values the dialog opened
    // with. Both commit together on Save; closing discards both. The Dialog routes
    // system back and outside taps into onDismissRequest, so this one gate covers the
    // close button too; Save bypasses it. Derived, because the field reads its own
    // text: a keystroke flips this gate instead of rebuilding the dialog.
    var discardOpen by rememberSaveable { mutableStateOf(false) }
    val dirty by remember(template, enabled) {
        computedStateOf {
            field.text.toString() != template || enabledDraft != enabled
        }
    }
    val requestDismiss: () -> Unit = { if (dirty) discardOpen = true else onDismiss() }

    fun insertVariable(name: String) {
        val token = "{{$name}}"
        field.edit {
            val start = selection.min
            val end = selection.max
            replace(start, end, token)
            selection = TextRange(start + token.length)
        }
    }

    AppFullscreenDialog(
        onDismissRequest = requestDismiss,
        title = blockTitle(block),
        modifier = modifier.testTag("contextBlockEditor"),
        // The editor field takes the height under the header, so the body fills the
        // window instead of scrolling: the primitive owns the window, header, close
        // action and system-bar tint.
        body = FullscreenDialogBody.FILLING,
        actions = {
            AppIconButton(
                onClick = { previewMode = !previewMode },
                modifier = Modifier.testTag("contextBlockEye"),
            ) {
                Icon(
                    if (previewMode) ImageVector.vectorResource(R.drawable.edit) else ImageVector.vectorResource(
                        R.drawable.description
                    ),
                    contentDescription = stringResource(
                        if (previewMode) R.string.context_editor_show_template else R.string.context_editor_show_preview,
                    ),
                )
            }
            // Mode is visible, not icon-only: the glyph swap alone left the
            // current view ambiguous.
            Text(
                stringResource(
                    if (previewMode) R.string.context_editor_mode_preview else R.string.context_editor_mode_template,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = Dimens.space8),
            )
        },
    ) {
        Spacer(Modifier.height(Dimens.space8))
        ExpressiveToggleItem(
            title = stringResource(R.string.context_editor_enabled),
            checked = enabledDraft,
            onCheckedChange = { enabledDraft = it },
            modifier = Modifier
                .padding(horizontal = Dimens.space16)
                .testTag("contextBlockToggle"),
        )
        Spacer(Modifier.height(Dimens.space8))

        if (previewMode) {
            // The resolved copy is only shown here, so the template is read here too:
            // typing in template mode must not recompose the dialog.
            val previewText = field.text.toString()
            val resolved = remember(previewText, vars) {
                ContextTemplates.cleanResolved(
                    previewText,
                    PromptVariables.resolve(previewText, vars),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .testTag("contextBlockPreview"),
            ) {
                Text(
                    stringResource(R.string.context_editor_preview),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.space16),
                )
                Spacer(Modifier.height(Dimens.space4))
                SelectionContainer {
                    Text(
                        resolved,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = Dimens.space16),
                    )
                }
            }
        } else {
            AppTextField(
                state = field,
                label = stringResource(R.string.context_editor_template),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Default
                ),
                inputTransformation = InputTransformation.maxLengthTrim(
                    ContextTemplates.MAX_TEMPLATE_LENGTH
                ),
                characterLimit = ContextTemplates.MAX_TEMPLATE_LENGTH,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = Dimens.space16)
                    .testTag("contextBlockField"),
            )
        }

        if (!previewMode) {
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.space16),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                verticalArrangement = Arrangement.spacedBy(Dimens.space4),
            ) {
                AppTextButton(
                    onClick = { showVariables = true },
                    modifier = Modifier.testTag("contextBlockVariables"),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.help),
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconRow),
                    )
                    Spacer(Modifier.width(Dimens.space4))
                    Text(stringResource(R.string.context_editor_variables))
                }
                AppTextButton(
                    onClick = { field.setTextAndPlaceCursorAtEnd(defaultTemplate) },
                    modifier = Modifier.testTag("contextBlockReset"),
                ) {
                    Text(stringResource(R.string.context_editor_reset))
                }
            }
        }
        Spacer(Modifier.height(Dimens.space8))
        AppButton(
            onClick = {
                onSave(field.text.toString(), enabledDraft)
                onDismiss()
            },
            // A no-op save would write the unchanged template; the
            // button stays visible but only arms on a real edit (§5.3).
            enabled = dirty,
            size = AppButtonSize.M,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space16)
                .testTag("contextBlockSave"),
        ) { Text(stringResource(R.string.action_save)) }
        Spacer(Modifier.height(Dimens.space16))
    }

    if (discardOpen) {
        ConfirmDialog(
            title = stringResource(R.string.goals_discard_title),
            text = stringResource(R.string.context_editor_discard_text),
            confirmLabel = stringResource(R.string.action_discard),
            confirmTag = "contextDiscardConfirm",
            destructive = true,
            onConfirm = onDismiss,
            onDismiss = { discardOpen = false },
        )
    }

    if (showVariables) {
        AppAdaptiveSheet(onDismissRequest = { showVariables = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    stringResource(R.string.context_editor_variables_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(horizontal = Dimens.space24)
                        .heading(),
                )
                Spacer(Modifier.height(Dimens.space8))
                Text(
                    stringResource(R.string.context_editor_variables_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.space24),
                )
                blockVariables(block).forEach { (name, description) ->
                    val key = name.removeSurrounding("{{", "}}")
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            // A bare sheet row: clip its indication to the shared
                            // row shape so the ripple/hover matches the app's list
                            // rows instead of a bare rectangle.
                            .clip(RowIndicationShape)
                            .clickable(
                                // The row's whole job is inserting at the cursor: announce
                                // it as a button with that intent, not as unlabeled text.
                                onClickLabel = stringResource(R.string.context_editor_variables_hint),
                                role = Role.Button,
                            ) {
                                insertVariable(key)
                                showVariables = false
                            }
                            .testTag("varInsert_$key")
                            .padding(horizontal = Dimens.space24, vertical = Dimens.space12),
                    ) {
                        Column {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Dimens.space16))
            }
        }
    }
}

@Composable
private fun blockTitle(block: ContextBlock): String = stringResource(
    when (block) {
        ContextBlock.SYSTEM_DATA -> R.string.settings_system_data_context
        ContextBlock.PROFILE -> R.string.settings_profile_context
        ContextBlock.MEMORY -> R.string.settings_memory_context
        ContextBlock.WEEKLY -> R.string.settings_weekly_context
    },
)
