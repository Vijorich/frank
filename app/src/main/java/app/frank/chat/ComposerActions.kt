package app.frank.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import app.frank.R
import app.frank.capture.PhotoAttachment
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.pressPosition
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun ComposerAttachMenu(
    onAttachGallery: () -> Unit,
    onAttachCamera: () -> Unit,
) {
    val menuState = remember { RowMenuState() }
    Box {
        AppIconButton(
            onClick = { menuState.openAtLastPress() },
            modifier = Modifier
                .testTag("attachButton")
                .pressPosition(menuState),
        ) {
            Icon(
                ImageVector.vectorResource(R.drawable.add),
                contentDescription = stringResource(R.string.cd_attach_photo)
            )
        }
        AppActionsMenu(
            expanded = menuState.expanded,
            onDismissRequest = { menuState.close() },
            offset = menuState.offset,
            dragState = menuState,
            vibrant = true,
            actions = listOf(
                MenuAction(
                    stringResource(R.string.attach_gallery),
                    leadingIcon = ImageVector.vectorResource(R.drawable.photo_library)
                ) { onAttachGallery() },
                MenuAction(
                    stringResource(R.string.attach_camera),
                    leadingIcon = ImageVector.vectorResource(R.drawable.photo_camera)
                ) { onAttachCamera() },
            ).toImmutableList(),
        )
    }
}

@Composable
internal fun ComposerPhotoRow(
    photos: ImmutableList<PhotoAttachment>,
    onRemovePhoto: (Int) -> Unit,
    onPreview: (Int) -> Unit,
) {
    LazyRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        itemsIndexed(photos, key = { _, p -> p.uri }, contentType = { _, _ -> "photo" }) { i, p ->
            PhotoChip(
                p,
                // Position in the row, so several thumbnails are not all "Remove".
                removeDescription = stringResource(
                    R.string.cd_remove_attachment,
                    i + 1,
                    photos.size,
                ),
                onRemove = { onRemovePhoto(i) },
                onPreview = { onPreview(i) },
                // An added or removed thumbnail fades and its siblings settle
                // (DESIGN.md §3.5 "Keyed list rows").
                modifier = animatedListItem(),
            )
        }
    }
}

@Composable
private fun PhotoChip(
    p: PhotoAttachment,
    removeDescription: String,
    onRemove: () -> Unit,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chipPx = with(LocalDensity.current) { Dimens.photoThumbSize.roundToPx() }
    val bitmap = p.dataUrl?.let { rememberDataUrlBitmap(it, chipPx, chipPx) }
    // Chat media uses the shared 16dp media corner; the composer chip must not
    // be the one 24dp thumbnail in the app.
    val chipShape = RoundedCornerShape(Dimens.radiusMedia)
    Surface(shape = chipShape, modifier = modifier) {
        Box(Modifier.size(Dimens.photoThumbSize)) {
            // A cached data URL decodes before first composition, so this only
            // animates a real miss: the spinner and the photo share the 64dp
            // slot and a failed decode keeps the spinner (and its size).
            EffectsCrossfade(targetState = bitmap != null, label = "composerPhoto") { loaded ->
                if (loaded && bitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.cd_attachment),
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(chipShape)
                            .clickable(
                                onClickLabel = stringResource(R.string.cd_attachment_preview),
                                role = Role.Button,
                                onClick = onPreview
                            )
                            .testTag("photoThumb"),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    // Keep the 64dp slot while the data URL decodes: the remove
                    // button alone used to shrink the chip to 48x48 and jump when
                    // the bitmap landed.
                    AppLoadingIndicator(
                        Modifier
                            .fillMaxSize()
                            .padding(Dimens.space8)
                    )
                }
            }
            if (p.barcode != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(Dimens.space4)
                        .testTag("photoBarcode"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = Dimens.space8,
                            vertical = Dimens.space4
                        ),
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.barcode),
                            contentDescription = stringResource(
                                R.string.cd_photo_barcode,
                                p.barcode
                            ),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(Dimens.iconSmall),
                        )
                    }
                }
            }
            AppIconButton(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.close),
                        contentDescription = removeDescription,
                        modifier = Modifier
                            .size(Dimens.iconLarge)
                            .padding(Dimens.space8),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AttachmentLightbox(p: PhotoAttachment, onDismiss: () -> Unit) {
    val target = lightboxTargetPx()
    val bmp = p.dataUrl?.let { rememberDataUrlBitmap(it, target.width, target.height) }
    ImageLightbox(
        bitmap = bmp,
        contentDescription = stringResource(R.string.cd_attachment_preview),
        onDismiss = onDismiss,
        lightboxTag = "attachmentLightbox",
        closeTag = "lightboxClose",
    )
}
