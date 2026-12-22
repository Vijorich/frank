package app.frank.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.core.content.FileProvider
import app.frank.BuildConfig
import app.frank.R
import app.frank.crash.CrashLog
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItemModel
import app.frank.ui.ExpressiveStackedList
import app.frank.ui.RoutedScreen
import app.frank.ui.screenGutter
import app.frank.ui.SettingsContentColumn
import kotlinx.collections.immutable.toImmutableList
import timber.log.Timber
import java.io.File

@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenTerms: () -> Unit = {},
) {
    val context = LocalContext.current
    // The row exists only while a record exists. This screen has no ViewModel or
    // deps on purpose: the check is a cheap directory listing, remembered per
    // composition.
    val crashLog = remember(context) { runCatching { CrashLog.latest(context) }.getOrNull() }
    RoutedScreen(
        title = stringResource(R.string.setting_about),
        modifier = modifier,
        onBack = onBack,
    ) { padding ->
        SettingsContentColumn(padding) {
            ExpressiveStackedList(
                items = buildList {
                    add(
                        ExpressiveListItemModel(
                            headline = stringResource(R.string.setting_privacy_policy),
                            leadingIcon = ImageVector.vectorResource(R.drawable.shield),
                            trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                            onClick = onOpenPrivacy,
                            testTag = "aboutPrivacyRow",
                        )
                    )
                    add(
                        ExpressiveListItemModel(
                            headline = stringResource(R.string.setting_terms),
                            leadingIcon = ImageVector.vectorResource(R.drawable.description),
                            trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                            onClick = onOpenTerms,
                            testTag = "aboutTermsRow",
                        )
                    )
                    add(
                        ExpressiveListItemModel(
                            headline = stringResource(R.string.setting_off_data),
                            supportingText = stringResource(R.string.setting_off_data_sub),
                            leadingIcon = ImageVector.vectorResource(R.drawable.search),
                            trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                            onClick = {
                                val url = "https://world.openfoodfacts.org/terms-of-use"
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }.onFailure { Timber.w(it, "Open Food Facts terms unreachable") }
                            },
                            testTag = "aboutOffDataRow",
                        )
                    )
                    if (crashLog != null) {
                        add(
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.about_crash_log_row),
                                leadingIcon = ImageVector.vectorResource(R.drawable.ic_share),
                                onClick = { shareCrashLog(context, crashLog) },
                                testTag = "aboutCrashLogRow",
                            )
                        )
                    }
                    // Version + build live inline in the row; the tap hands the
                    // app's page in system settings, where its permissions,
                    // notifications and storage live.
                    add(
                        ExpressiveListItemModel(
                            headline = stringResource(R.string.setting_version),
                            supportingText = "${BuildConfig.VERSION_NAME} · " +
                                stringResource(
                                    R.string.setting_version_build,
                                    BuildConfig.VERSION_CODE
                                ),
                            leadingIcon = ImageVector.vectorResource(R.drawable.info),
                            trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                                runCatching { context.startActivity(intent) }
                                    .onFailure { Timber.w(it, "app details settings unreachable") }
                            },
                            testTag = "aboutVersionRow",
                        )
                    )
                }.toImmutableList(),
                modifier = Modifier.padding(
                    top = Dimens.space16,
                    start = screenGutter(),
                    end = screenGutter(),
                ),
            )
            // Scroll tail: the last row must not land on the bottom edge.
            Spacer(Modifier.height(Dimens.space24))
        }
    }
}

/** Share intent for the newest local crash record: ACTION_SEND over a FileProvider
 *  URI (same shape as the backup and PDF shares). */
internal fun crashLogShareIntent(context: Context, file: File): Intent {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun shareCrashLog(context: Context, file: File) {
    context.startActivity(
        Intent.createChooser(
            crashLogShareIntent(context, file),
            context.getString(R.string.crash_log_share_title),
        )
    )
}
