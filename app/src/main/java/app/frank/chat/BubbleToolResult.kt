package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.ui.Dimens

@Composable
fun ToolRow(msg: StoredMessage, modifier: Modifier = Modifier) {
    val expandable = msg.text.isNotBlank()
    val tint =
        if (msg.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .fillMaxWidth(),
    ) {
        ExpandableMessageBlock(
            id = msg.id,
            icon = ImageVector.vectorResource(R.drawable.build),
            // The raw tool name is model-facing plumbing ("log_meals", "get_goal_progress");
            // the transcript says what happened, and the payload stays behind Details.
            title = stringResource(
                if (msg.isError) R.string.chat_tool_failed else R.string.chat_tool_activity,
            ),
            tint = tint,
            expandContentDescription = R.string.cd_expand_tool_output,
            collapseContentDescription = R.string.cd_collapse_tool_output,
            enabled = expandable,
            trailingWhenCollapsed = if (msg.isError) {
                {
                    Icon(
                        ImageVector.vectorResource(R.drawable.error),
                        contentDescription = stringResource(R.string.bubble_error),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(Dimens.iconRow),
                    )
                }
            } else {
                null
            },
            content = {
                SelectionContainer {
                    Text(
                        msg.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = Dimens.space4),
                    )
                }
            },
        )
    }
}
