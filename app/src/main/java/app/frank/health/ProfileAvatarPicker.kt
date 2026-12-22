package app.frank.health

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.capture.ImageEncoder
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.MenuAction
import app.frank.ui.ProfileAvatar
import app.frank.ui.RowMenuState
import app.frank.ui.pressPosition
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val AVATAR_MAX_SIDE_PX = 256
internal const val AVATAR_JPEG_QUALITY = 80

/** Encodes the picked gallery image into the local JPEG base64 avatar string. */
internal suspend fun encodeAvatarJpegBase64(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        ImageEncoder.encodeWithBytes(
            ctx = context,
            uri = uri,
            maxLongSide = AVATAR_MAX_SIDE_PX,
            quality = AVATAR_JPEG_QUALITY,
        ).getOrNull()?.jpegBytes?.let { bytes ->
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        }
    }

/**
 * One avatar-picker implementation shared by Profile detail and onboarding's You
 * page: launches the visual-media picker, encodes off the main thread and reports
 * either the local base64 avatar or a failure.
 */
@Composable
internal fun rememberAvatarPicker(
    onPicked: (String) -> Unit,
    onError: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val encoded = encodeAvatarJpegBase64(context, uri)
            if (encoded != null) onPicked(encoded) else onError()
        }
    }
    return remember(launcher) {
        {
            launcher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }
}

/**
 * Avatar header row with the local photo/identicon and the overflow menu holding
 * the photo actions. The profile screen also passes [onEditName] for its overflow
 * name dialog; onboarding edits the name inline and hides that menu item.
 */
@Composable
internal fun ProfileAvatarSection(
    name: String,
    imageBase64: String?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    avatarSize: Dp = 64.dp,
    onEditName: (() -> Unit)? = null,
) {
    val hasCustomPhoto = !imageBase64.isNullOrBlank()
    val trimmedName = name.trim()
    val menuState = remember { RowMenuState() }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileAvatar(
            name = name,
            imageBase64 = imageBase64,
            size = avatarSize,
            modifier = Modifier.testTag("profileAvatar"),
        )
        Spacer(Modifier.width(Dimens.space16))
        Text(
            text = trimmedName.ifEmpty { stringResource(R.string.profile_not_set) },
            style = if (trimmedName.isNotEmpty()) {
                MaterialTheme.typography.titleLargeEmphasized
            } else {
                MaterialTheme.typography.bodyLarge
            },
            color = if (trimmedName.isNotEmpty()) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .testTag("profileAvatarName"),
        )
        val optionsLabel = stringResource(R.string.profile_avatar_options)
        Box {
            AppIconButton(
                onClick = { menuState.openAtLastPress() },
                modifier = Modifier
                    .pressPosition(menuState)
                    .testTag("profileAvatarMenu"),
                tooltip = optionsLabel,
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.more_vert),
                    contentDescription = optionsLabel,
                )
            }
            AppActionsMenu(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                offset = menuState.offset,
                dragState = menuState,
                actions = buildList {
                    if (onEditName != null) {
                        add(
                            MenuAction(
                                stringResource(R.string.profile_name_edit),
                                tag = "profileAvatarEditName",
                            ) {
                                menuState.close()
                                onEditName()
                            }
                        )
                    }
                    add(
                        MenuAction(
                            stringResource(
                                if (hasCustomPhoto) R.string.profile_avatar_change
                                else R.string.profile_avatar_choose
                            ),
                            tag = "profileAvatarPick",
                        ) {
                            menuState.close()
                            onPick()
                        }
                    )
                    if (hasCustomPhoto) {
                        add(
                            MenuAction(
                                stringResource(R.string.profile_avatar_remove),
                                tag = "profileAvatarRemove",
                            ) {
                                menuState.close()
                                onRemove()
                            }
                        )
                    }
                }.toImmutableList(),
            )
        }
    }
}
