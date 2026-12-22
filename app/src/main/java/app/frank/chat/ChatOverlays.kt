package app.frank.chat

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.ui.AppMenuActionRow
import app.frank.ui.AppMenuPlate
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.InputDialog

@Composable
internal fun RenameChatDialog(
    initialTitle: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    InputDialog(
        title = stringResource(R.string.chats_rename_title),
        initial = initialTitle,
        label = stringResource(R.string.chats_rename_label),
        onConfirm = { title ->
            onSave(title)
            onDismiss()
        },
        onDismiss = onDismiss,
        maxLength = MAX_CHAT_TITLE_CHARS,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionSheet(
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        AppMenuPlate(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space24)
        ) {
            AppMenuActionRow(
                index = 0,
                count = 3,
                label = stringResource(R.string.action_copy),
                leadingIcon = ImageVector.vectorResource(R.drawable.content_copy),
                onClick = onCopy,
                modifier = Modifier.testTag("msgActionCopy"),
            )
            AppMenuActionRow(
                index = 1,
                count = 3,
                label = stringResource(R.string.action_edit),
                leadingIcon = ImageVector.vectorResource(R.drawable.edit),
                onClick = onEdit,
                modifier = Modifier.testTag("msgActionEdit"),
            )
            AppMenuActionRow(
                index = 2,
                count = 3,
                label = stringResource(R.string.action_delete),
                leadingIcon = ImageVector.vectorResource(R.drawable.delete),
                onClick = onDelete,
                destructive = true,
                modifier = Modifier.testTag("msgActionDelete"),
            )
        }
    }
}
