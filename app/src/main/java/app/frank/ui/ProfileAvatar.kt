package app.frank.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.frank.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.min

/** Deterministic 5x5 GitHub-style identicon inputs derived from a profile name. */
internal data class IdenticonSpec(
    val hueDegrees: Float,
    /** 15 bits for the left half plus center column, row-major: row * 3 + column. */
    val cells: BooleanArray,
)

internal fun identiconSpec(name: String): IdenticonSpec {
    val normalized = name.trim().lowercase(Locale.ROOT)
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("frank-identicon:$normalized".toByteArray(Charsets.UTF_8))
    val hue = ((digest[0].toInt() and 0xFF) * 256 + (digest[1].toInt() and 0xFF)) % 360f
    val cells = BooleanArray(15) { index ->
        val byte = digest[2 + index / 8].toInt() and 0xFF
        (byte shr (index % 8)) and 1 == 1
    }
    // Never render a completely blank identicon for a non-blank name.
    if (cells.none { it }) cells[7] = true
    return IdenticonSpec(hueDegrees = hue, cells = cells)
}

/**
 * The profile avatar used on the Health hub and profile editor: a user-chosen local
 * photo when present, otherwise a generated GitHub-style identicon from the profile
 * name, otherwise the generic person glyph. Decorative: the tile/row labels already
 * name the destination or profile.
 */
@Composable
fun ProfileAvatar(
    name: String,
    imageBase64: String?,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.avatarRow,
) {
    val decoded by produceState<ImageBitmap?>(
        initialValue = null,
        imageBase64,
    ) {
        value = if (imageBase64.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = Base64.decode(imageBase64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val trimmedName = name.trim()
    val hasPhoto = !imageBase64.isNullOrBlank()
    Box(
        modifier = modifier
            .size(size)
            .clearAndSetSemantics { }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        when {
            // A custom photo's decode is async: keep the neutral plate (no identicon
            // flash) until the bitmap is ready.
            hasPhoto -> if (decoded != null) {
                Image(
                    bitmap = decoded!!,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            trimmedName.isNotEmpty() -> {
                val spec = remember(trimmedName) { identiconSpec(trimmedName) }
                val foreground = remember(spec.hueDegrees) {
                    Color.hsl(spec.hueDegrees, 0.52f, 0.48f)
                }
                Canvas(Modifier.fillMaxSize()) {
                    val side = min(this.size.width, this.size.height)
                    val padding = side * 0.14f
                    val cell = (side - padding * 2f) / 5f
                    for (row in 0 until 5) {
                        for (col in 0 until 3) {
                            if (!spec.cells[row * 3 + col]) continue
                            val top = padding + row * cell
                            drawRect(
                                color = foreground,
                                topLeft = Offset(padding + col * cell, top),
                                size = Size(cell + 0.5f, cell + 0.5f),
                            )
                            if (col != 2) {
                                drawRect(
                                    color = foreground,
                                    topLeft = Offset(padding + (4 - col) * cell, top),
                                    size = Size(cell + 0.5f, cell + 0.5f),
                                )
                            }
                        }
                    }
                }
            }

            else -> Icon(
                ImageVector.vectorResource(R.drawable.person),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Dimens.iconMedium),
            )
        }
    }
}
