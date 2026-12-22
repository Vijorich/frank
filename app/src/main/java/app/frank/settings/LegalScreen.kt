package app.frank.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.ui.Dimens
import app.frank.ui.RoutedScreen
import app.frank.ui.screenGutter
import app.frank.ui.SettingsContentColumn

/** The legal documents shipped with the app. Both are plain in-app text: the app
 *  has no website to link to, and a placeholder URL would be worse than a readable
 *  page. */
enum class LegalDocument(
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
) {
    PRIVACY(R.string.legal_privacy_title, R.string.legal_privacy_body),
    TERMS(R.string.legal_terms_title, R.string.legal_terms_body),
}

@Composable
fun LegalScreen(
    document: LegalDocument,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    RoutedScreen(
        title = stringResource(document.titleRes),
        modifier = modifier,
        onBack = onBack,
    ) { padding ->
        SettingsContentColumn(
            padding = padding,
            modifier = Modifier
                // 16dp top breath; the 24dp bottom scroll tail keeps the last
                // line clear of the bottom edge.
                .padding(horizontal = screenGutter())
                .padding(top = Dimens.space16, bottom = Dimens.space24),
        ) {
            SelectionContainer {
                Text(
                    stringResource(document.bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("legalBody"),
                )
            }
        }
    }
}
