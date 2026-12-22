@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.heading

@Composable
internal fun CoachKnowledgeSheet(
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenContextInfo: () -> Unit,
    deps: ContextInfoSheetDeps = ContextInfoSheetDeps.fromGraph(),
) {
    val runtime = deps.runtime

    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("knowledgeSheet"),
        ) {
            Text(
                stringResource(R.string.knowledge_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24, vertical = Dimens.space8)
                    .heading(),
            )

            CoachKnowledgeContent(
                runtime = runtime,
                chatPersonaId = deps.chatPersonaId,
                horizontalPadding = Dimens.space24,
                onOpenProfile = onOpenProfile,
                onOpenGoals = onOpenGoals,
                onOpenMemory = onOpenMemory,
                onOpenContextInfo = onOpenContextInfo,
            )

            Spacer(Modifier.height(Dimens.space24))
        }
    }
}
