package app.frank.householdui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import app.frank.R
import app.frank.chat.ImageLightbox
import app.frank.chat.lightboxTargetPx
import app.frank.chat.rememberDataUrlBitmap
import app.frank.ui.Dimens
import app.frank.ui.EffectsCrossfade
import kotlinx.collections.immutable.ImmutableList

@Composable
fun RecipeImages(
    images: ImmutableList<String>,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    // Tile-sized decode: an 88dp gallery tile must not hold a lightbox bitmap.
    val tilePx = with(LocalDensity.current) { Dimens.recipeImageSize.roundToPx() }
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("recipeImages"),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        contentPadding = PaddingValues(horizontal = Dimens.space16),
    ) {
        itemsIndexed(images, key = { _, dataUrl -> dataUrl }, contentType = { _, _ -> "photo" }) { index, dataUrl ->
            val bmp = rememberDataUrlBitmap(dataUrl, tilePx, tilePx)
            Box(
                Modifier
                    .size(Dimens.recipeImageSize)
                    // The media radius (16dp), not the 24dp callout role: gallery
                    // tiles share the photo-corner family with the editor tiles.
                    .clip(RoundedCornerShape(Dimens.radiusMedia))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    // Decode and failure are indistinguishable in the loader, so
                    // the tile opens the lightbox only once real pixels exist —
                    // a failed file shows the plate and never an empty viewer.
                    .then(
                        if (bmp != null) {
                            Modifier.clickable(role = Role.Button) { previewIndex = index }
                        } else {
                            Modifier
                        },
                    )
                    .testTag("recipeImage-$index"),
            ) {
                val bitmap = bmp
                // Data URLs seed the cache synchronously, so a hit composes
                // straight onto the image; only a miss swaps the plate glyph
                // out. A failure keeps the glyph on the fixed-size tile.
                EffectsCrossfade(targetState = bitmap != null, label = "recipeGalleryTile") { loaded ->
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
                        // Crossfade lays its children out top-start: the swap's
                        // centre belongs to this inner box, not the tile's box.
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.photo_library),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(Dimens.iconMedium),
                            )
                        }
                    }
                }
            }
        }
    }
    previewIndex?.let { index ->
        val target = lightboxTargetPx()
        val bmp = rememberDataUrlBitmap(images[index], target.width, target.height)
        ImageLightbox(
            bitmap = bmp,
            contentDescription = stringResource(R.string.recipe_photo_content_desc),
            onDismiss = { previewIndex = null },
            lightboxTag = "recipeImageLightbox",
        )
    }
}
