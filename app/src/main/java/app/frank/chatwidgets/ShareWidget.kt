@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.core.content.FileProvider
import app.frank.R
import app.frank.ui.AppButton
import app.frank.ui.Dimens
import app.frank.widgetpayload.SharePayload
import java.io.File

/**
 * Share intent for a locally written backup file — the same ACTION_SEND + FileProvider
 * shape BackupScreen uses. The path comes from the tool payload; FileProvider itself
 * refuses anything outside the exposed cache paths.
 */
internal fun shareBackupIntent(ctx: Context, file: File): Intent {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** Share card for an export_all_data result: file name plus a working Share button. */
@Composable
internal fun ShareWidget(dataJson: String) {
    val data = remember(dataJson) { parseWidgetPayload<SharePayload>(dataJson) }
    if (data == null || data.path.isBlank()) {
        WidgetEmpty(
            "widget-share",
            stringResource(R.string.widget_payload_invalid),
            icon = ImageVector.vectorResource(R.drawable.cloud)
        )
        return
    }
    val ctx = LocalContext.current
    val file = File(data.path)
    // Composition-time check paints the "file gone" note; the tap re-checks because
    // the export can be purged while the card sits in the transcript.
    var exists by remember(file) { mutableStateOf(file.exists()) }
    val shareLabel = stringResource(R.string.export_share)
    WidgetPanel("widget-share") {
        WidgetHeader(
            title = stringResource(R.string.widget_share_title),
            sub = data.name,
        )
        Spacer(Modifier.height(Dimens.space8))
        if (!exists) {
            Text(
                stringResource(R.string.widget_share_file_gone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("widgetShareFileGone"),
            )
            Spacer(Modifier.height(Dimens.space8))
        }
        AppButton(
            onClick = {
                if (file.exists()) {
                    runCatching {
                        ctx.startActivity(
                            Intent.createChooser(
                                shareBackupIntent(ctx, file),
                                shareLabel
                            )
                        )
                    }
                } else {
                    exists = false
                }
            },
            enabled = exists,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("widgetShareButton"),
        ) {
            Text(shareLabel)
        }
    }
}
