package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.collections.immutable.ImmutableList

class ConnectedField(
    val visible: Boolean,
    val content: @Composable (shape: Shape) -> Unit,
)

@Composable
fun ConnectedFieldGroup(
    fields: ImmutableList<ConnectedField>,
    modifier: Modifier = Modifier,
    base: Shape = TextFieldDefaults.roundedShape,
    inner: Shape = MaterialTheme.shapes.extraSmall,
) {
    val count = fields.count { it.visible }
    Column(modifier) {
        var visibleIndex = 0
        fields.forEach { field ->
            val index = if (field.visible) visibleIndex++ else -1
            if (field.visible) {
                Column {
                    if (index > 0) Spacer(Modifier.height(Dimens.stackedListGap))
                    field.content(rememberConnectedFieldShape(index, count, base, inner))
                }
            }
        }
    }
}

fun connectedFieldShape(
    index: Int,
    count: Int,
    base: Shape,
    inner: Shape,
): Shape {
    val b = base as? RoundedCornerShape ?: return base
    val i = inner as? RoundedCornerShape ?: return base
    if (index < 0 || index >= count) return base
    val isFirst = index == 0
    val isLast = index == count - 1
    return RoundedCornerShape(
        topStart = if (isFirst) b.topStart else i.topStart,
        topEnd = if (isFirst) b.topEnd else i.topEnd,
        bottomEnd = if (isLast) b.bottomEnd else i.bottomEnd,
        bottomStart = if (isLast) b.bottomStart else i.bottomStart,
    )
}

@Composable
fun rememberConnectedFieldShape(
    index: Int,
    count: Int,
    base: Shape = TextFieldDefaults.roundedShape,
    inner: Shape = MaterialTheme.shapes.extraSmall,
): Shape {
    // Remembered so the shape keeps one identity across recompositions: a fresh
    // instance per pass would defeat skipping of the field it parameterizes
    // (StaticCornersShape has no equals, so it compares by reference).
    return remember(index, count, base, inner) {
        val target = connectedFieldShape(index, count, base, inner)
        val t = target as? RoundedCornerShape ?: return@remember target
        StaticCornersShape(
            topStart = t.topStart,
            topEnd = t.topEnd,
            bottomEnd = t.bottomEnd,
            bottomStart = t.bottomStart,
        )
    }
}

/**
 * A [RoundedCornerShape] built from already-resolved corner sizes. The density the
 * consumer passes to [createOutline] does the px conversion; nothing about the shape
 * depends on composition state.
 */
internal class StaticCornersShape(
    private val topStart: CornerSize,
    private val topEnd: CornerSize,
    private val bottomEnd: CornerSize,
    private val bottomStart: CornerSize,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        RoundedCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart,
        ).createOutline(size, layoutDirection, density)
}
