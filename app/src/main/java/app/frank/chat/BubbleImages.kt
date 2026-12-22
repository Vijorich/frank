package app.frank.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.HorizontalCenteredHeroCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.frank.R
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.appScrimColor
import app.frank.ui.SystemBarIconAppearance
import app.frank.ui.EffectsCrossfade
import kotlinx.collections.immutable.ImmutableList

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoCarousel(
    images: ImmutableList<String>,
    modifier: Modifier = Modifier,
    /** Corner of the photo tiles. Both chat bubbles pass [Dimens.radiusMedia] so
     *  the same attachment keeps one corner whether sent or received. A caller
     *  whose own shaped container clips the carousel may pass 0.dp instead. */
    imageRadius: Dp = Dimens.radiusMedia,
) {
    if (images.isEmpty()) return
    val carouselState = rememberCarouselState { images.size }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // Decode targets in px: the tiles and the lightbox ask the decoder for their
    // display size instead of the camera original (see rememberStoredImage).
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val tileTarget = with(density) {
        IntSize(config.screenWidthDp.dp.roundToPx(), Dimens.photoCarouselMaxHeight.roundToPx())
    }
    val fullTarget = with(density) {
        IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx())
    }

    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.space8)
    ) {
        HorizontalCenteredHeroCarousel(
            state = carouselState,
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.photoCarouselMaxHeight)
                .testTag("photoPager"),
            itemSpacing = Dimens.space8,
        ) { page ->
            val bitmap = rememberStoredImage(images[page], tileTarget.width, tileTarget.height)
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(imageRadius))
            ) {
                // The loader seeds its state from the cache, so a hit is already
                // decoded on first composition and never animates; only a real
                // miss trades the fixed-size plate for the pixels. A failed decode
                // leaves the plate in place.
                EffectsCrossfade(targetState = bitmap != null, label = "chatPhotoTile") { loaded ->
                    if (loaded && bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = stringResource(
                                R.string.cd_photo_position,
                                page + 1,
                                images.size
                            ),
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(role = Role.Button) { previewIndex = page }
                                .testTag("photoImage"),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                    }
                }
            }
        }
        if (images.size > 1) {
            val current = carouselState.currentItem.coerceIn(0, images.size - 1)
            val showAllLabel = stringResource(R.string.cd_show_all_photos)
            // One control, not two: the counter and the library glyph were two chips
            // doing the same job, so they merged into a single "3/8" pill that opens
            // the grid.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Dimens.space8)
                    // Plain-Surface clickable gets no 48dp floor from the library;
                    // reserve the touch area before the visual clip keeps it.
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = showAllLabel,
                        onClick = { showAll = true },
                    )
                    .testTag("photoShowAll"),
            ) {
                Row(
                    Modifier.padding(horizontal = Dimens.space8, vertical = Dimens.space4),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space4),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.photo_library),
                        contentDescription = showAllLabel,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(Dimens.iconSmall),
                    )
                    Text(
                        stringResource(R.string.chat_photo_counter, current + 1, images.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("photoCountBadge"),
                    )
                }
            }
        }
    }
    if (showAll) {
        PhotoGridOverlay(
            images = images,
            onDismiss = { showAll = false },
        )
    }
    previewIndex?.let { idx ->
        val bmp = rememberStoredImage(images[idx], fullTarget.width, fullTarget.height)
        ImageLightbox(
            bitmap = bmp,
            contentDescription = stringResource(R.string.cd_attached_photo),
            onDismiss = { previewIndex = null },
        )
    }
}

@Composable
private fun PhotoGridOverlay(
    images: ImmutableList<String>,
    onDismiss: () -> Unit,
) {
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    // Two fixed columns with 16dp outer padding and 8dp spacing; the lightbox is
    // full-screen. Both in px (see rememberStoredImage).
    val cellSide = with(density) {
        ((config.screenWidthDp.dp - Dimens.space16 * 2 - Dimens.space8) / 2).roundToPx()
    }
    val cellTarget = IntSize(cellSide, cellSide)
    val fullTarget = with(density) {
        IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx())
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(appScrimColor())
                .systemBarsPadding()
                .testTag("photoGridOverlay"),
        ) {
            // The overlay is a lightbox scrim (dark in both themes), so the status
            // icons stay light instead of following the app theme.
            SystemBarIconAppearance(lightIcons = true)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("photoGrid"),
                contentPadding = PaddingValues(
                    top = Dimens.space64,
                    start = Dimens.space16,
                    end = Dimens.space16,
                    bottom = Dimens.space16
                ),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                // Message photos carry unique refs (the composer's duplicate-URI guard),
                // so the ref itself is the stable key, not the list position.
                itemsIndexed(images, key = { _, ref -> ref }, contentType = { _, _ -> "photo" }) { index, ref ->
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(Dimens.radiusMedia))
                            .clickable(role = Role.Button) { previewIndex = index }
                            .testTag("photoGridItem-$index"),
                    ) {
                        val bitmap = rememberStoredImage(ref, cellTarget.width, cellTarget.height)
                        // Same cache-seeded loader as the bubble tile: a hit starts
                        // on the image side, a miss fades the plate out, a failure
                        // keeps it. The cell's aspect ratio fixes the plate's size.
                        EffectsCrossfade(targetState = bitmap != null, label = "chatPhotoGrid") { loaded ->
                            if (loaded && bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = stringResource(
                                        R.string.cd_photo_position,
                                        index + 1,
                                        images.size
                                    ),
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                )
                            }
                        }
                    }
                }
            }
            AppIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Dimens.space16)
                    .testTag("photoGridClose"),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.close),
                        contentDescription = stringResource(R.string.cd_close_preview),
                        modifier = Modifier
                            .size(Dimens.iconLarge)
                            .padding(Dimens.space8),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
    previewIndex?.let { idx ->
        val bmp = rememberStoredImage(images[idx], fullTarget.width, fullTarget.height)
        ImageLightbox(
            bitmap = bmp,
            contentDescription = stringResource(R.string.cd_attached_photo),
            onDismiss = { previewIndex = null },
        )
    }
}

@Composable
fun ImageLightbox(
    bitmap: ImageBitmap?,
    contentDescription: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    lightboxTag: String = "imageLightbox",
    closeTag: String = "imageLightboxClose",
) {
    val closeLabel = stringResource(R.string.cd_close)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier
                .fillMaxSize()
                .background(appScrimColor())
        ) {
            // The lightbox scrim is dark in both themes; keep the icons light.
            SystemBarIconAppearance(lightIcons = true)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(lightboxTag)
                    .clickable(role = Role.Button, onClickLabel = closeLabel, onClick = onDismiss)
                    .systemBarsPadding(),
            ) {
                bitmap?.let {
                    Image(
                        bitmap = it,
                        contentDescription = contentDescription,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(Dimens.space16),
                        contentScale = ContentScale.Fit,
                    )
                }
                AppIconButton(
                    onClick = onDismiss,
                    tooltip = closeLabel,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Dimens.space8)
                        .testTag(closeTag),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.close),
                            contentDescription = stringResource(R.string.cd_close_preview),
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
}
