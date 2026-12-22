package app.frank.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import app.frank.R
import app.frank.progressphotos.MAX_PHOTOS_PER_WEIGHT
import app.frank.progressphotos.ProgressPhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** Optional photo strip inside the weight editor: one tile per attached photo
 *  plus an add tile. Photos are saved with the weight entry's `photoIds`. */
@Composable
internal fun WeightPhotosSection(
    photos: List<ProgressPhotoStore.ProgressPhoto>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .testTag("weight-photos"),
    ) {
        Text(
            stringResource(R.string.weight_photos_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space4))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("weight-photo-strip"),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            photos.forEachIndexed { index, photo ->
                WeightPhotoTile(
                    photo = photo,
                    index = index,
                    onRemove = { onRemove(photo.id) },
                )
            }
            if (photos.size < MAX_PHOTOS_PER_WEIGHT) {
                Box(
                    Modifier
                        .size(Dimens.photoThumbSize)
                        .clip(RoundedCornerShape(Dimens.radiusPanelContent))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(role = Role.Button, onClick = onAdd)
                        .testTag("weight-photo-add"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.add),
                        contentDescription = stringResource(R.string.measurements_photos_add),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Dimens.iconMedium),
                    )
                }
            }
        }
    }
}

@Composable
private fun WeightPhotoTile(
    photo: ProgressPhotoStore.ProgressPhoto,
    index: Int,
    onRemove: () -> Unit,
) {
    val bitmap = rememberPhotoThumb(photo.file)
    Box(Modifier.size(Dimens.photoThumbSize)) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(Dimens.radiusPanelContent))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = stringResource(R.string.weight_photo_content_desc),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("weight-photo-thumb-${photo.id}"),
                )
            } else {
                Icon(
                    ImageVector.vectorResource(R.drawable.photo_library),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        }
        AppIconButton(
            onClick = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .testTag("weight-photo-remove-${photo.id}"),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.close),
                    contentDescription = stringResource(R.string.weight_photo_remove, index + 1),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(Dimens.iconSmall),
                )
            }
        }
    }
}

@Composable
private fun rememberPhotoThumb(file: File): ImageBitmap? {
    val key = remember(file) { imageCacheKey(file.absolutePath) }
    return produceState<ImageBitmap?>(imageCacheGet(key), file) {
        if (value == null) {
            val decoded = withContext(Dispatchers.IO) { decodePhotoThumb(file) }
            if (decoded != null) imageCachePut(key, decoded)
            value = decoded
        }
    }.value
}

private fun decodePhotoThumb(file: File): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val longest = max(bounds.outWidth, bounds.outHeight)
    val opts = BitmapFactory.Options().apply {
        inSampleSize = max(1, longest / 300)
    }
    BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
}.getOrNull()
