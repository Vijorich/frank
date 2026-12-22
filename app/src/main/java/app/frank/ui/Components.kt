@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.frank.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import app.frank.R
import app.frank.nutrition.UNSET_WEIGHT_GRIP_G
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.toGrams
import app.frank.progressphotos.ProgressPhotoStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun StatusDot(
    color: Color,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val dotModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }
    Box(
        dotModifier
            .size(Dimens.statusDotSize)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun TonalAvatar(
    size: Dp,
    shape: RoundedPolygon,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier
                .size(size)
                .clip(shape.toShape())
                .background(containerColor),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private val PersonaAvatarMorph: Morph by lazy {
    Morph(MaterialShapes.Circle, MaterialShapes.Flower)
}

/**
 * The persona identity avatar: selected/active personas carry the Flower shape,
 * unselected rows morph from Circle to Flower on selection (DESIGN.md §3.5
 * "Persona avatar morph"). The morph is drawn in the draw phase from a fixed
 * transform so the silhouette grows from its centre instead of wobbling with
 * the frame's loose bounds; reduced motion snaps.
 */
@Composable
fun PersonaAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    selected: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    content: @Composable () -> Unit,
) {
    val progress = materialShapeMorphProgress(selected)
    val path = remember { Path() }
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier
                .size(size)
                .drawWithCache {
                    val morph = PersonaAvatarMorph
                    val bounds = morph.calculateMaxBounds()
                    val fixedCenterX = (bounds[0] + bounds[2]) / 2f
                    val fixedCenterY = (bounds[1] + bounds[3]) / 2f
                    val width = this.size.width
                    val height = this.size.height
                    val center = this.size.center
                    val matrix = Matrix().apply { scale(x = width, y = height) }
                    val dx = center.x - fixedCenterX * width
                    val dy = center.y - fixedCenterY * height
                    onDrawWithContent {
                        morph.toPath(progress.value, path)
                        path.transform(matrix)
                        path.translate(Offset(dx, dy))
                        drawPath(path, containerColor)
                        clipPath(path) { this@onDrawWithContent.drawContent() }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private val EmptyStatePlateShape = RoundedCornerShape(Dimens.radiusPlate)

/** Presentation size of an [EmptyState]: a whole screen, a section, or a small slot. */
enum class EmptyStateSize { FULL, SECTION, COMPACT }

@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    description: String? = null,
    size: EmptyStateSize = EmptyStateSize.FULL,
    action: (@Composable () -> Unit)? = null,
) {
    val padding = when (size) {
        EmptyStateSize.FULL -> Dimens.space64
        EmptyStateSize.SECTION -> Dimens.space32
        EmptyStateSize.COMPACT -> Dimens.space8
    }
    val titleStyle = when (size) {
        EmptyStateSize.FULL -> MaterialTheme.typography.titleLarge
        EmptyStateSize.SECTION -> MaterialTheme.typography.titleMediumEmphasized
        EmptyStateSize.COMPACT -> MaterialTheme.typography.bodyMedium
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = padding),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null && size != EmptyStateSize.COMPACT) {
                // One plate geometry across empty-state variants: the fixed 24dp
                // radius only reads as the same rounded square at one plate size.
                Box(
                    Modifier
                        .size(Dimens.emptyStatePlateSize)
                        .clip(EmptyStatePlateShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .testTag("emptyStatePlate"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Dimens.emptyStateIconSize),
                    )
                }
                Spacer(Modifier.height(Dimens.space16))
            }
            Text(
                title,
                style = titleStyle,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = Dimens.space16),
            )
            if (description != null) {
                Spacer(Modifier.height(Dimens.space4))
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = Dimens.space16),
                )
            }
            if (action != null) {
                Spacer(Modifier.height(Dimens.space8))
                action()
            }
        }
    }
}

@ReadOnlyComposable
@Composable
fun requiredLabel(labelRes: Int): String =
    stringResource(labelRes) + stringResource(R.string.field_required)

@Composable
fun ConfirmDialog(
    title: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    text: String? = null,
    confirmLabel: String = stringResource(R.string.action_delete),
    dismissLabel: String = stringResource(R.string.action_cancel),
    confirmTag: String? = null,
    destructive: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = if (text != null) {
            // Scrollable: a long body (the restore blast-radius list) must stay
            // fully readable at large font scales instead of clipping the tail.
            { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) }
        } else null,
        confirmButton = {
            AppButton(
                onClick = onConfirm,
                destructive = destructive,
                modifier = if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier,
            ) { Text(confirmLabel) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}

@Composable
fun InputDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    label: String,
    placeholder: String? = null,
    confirmLabel: String = stringResource(R.string.action_save),
    /** Caps what can be typed (with the M3 counter); null leaves the field unbounded. */
    maxLength: Int? = null,
) {
    val state = rememberSaveable(initial, saver = TextFieldState.Saver) { TextFieldState(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            AppTextField(
                state = state,
                label = label,
                placeholder = placeholder,
                singleLine = true,
                inputTransformation = maxLength?.let { InputTransformation.maxLengthTrim(it) },
                characterLimit = maxLength,
                // The dialog's one field: Done dismisses the keyboard so the user
                // can review before tapping Save.
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AppButton(
                onClick = { onConfirm(state.text.toString().trim()) },
                enabled = state.text.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun InfoDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    confirmLabel: String = stringResource(R.string.action_close),
) {
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = if (text != null) {
            // Scrollable: a long body (the restore blast-radius list) must stay
            // fully readable at large font scales instead of clipping the tail.
            { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) }
        } else null,
        confirmButton = {
            AppTextButton(onClick = onDismiss) { Text(confirmLabel) }
        },
    )
}

@Composable
fun ErrorInline(
    message: String,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(Dimens.radiusCallout),
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(Dimens.space20),
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.fillMaxWidth(),
        )
        if (retryLabel != null && onRetry != null) {
            Spacer(Modifier.height(Dimens.space4))
            // Message + action is the multi-element case: the action spans the
            // notice instead of sitting as a loose chip under the text (§5.3).
            AppTextButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(retryLabel, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** Shared notice on all seven call sites: it unfolds on the disclosure motion
 *  (DESIGN.md §3.5 "Disclosures") instead of popping into the layout. The
 *  message is static, so the exit retains the real notice while it shrinks.
 *  The separating gap below the banner rides inside the clipped disclosure
 *  content ([trailingGap]), for hosts whose column no longer arranges its own
 *  gaps (phantom-padding fix, DESIGN.md §3.5 "Disclosures", user decision
 *  2026-12-07). */
@Composable
fun WriteFailureBanner(
    failed: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    trailingGap: Dp = 0.dp,
) {
    VerticalDisclosure(visible = failed, trailingGap = trailingGap) {
        ErrorInline(
            message = stringResource(R.string.write_failed_text),
            retryLabel = stringResource(R.string.action_retry),
            onRetry = onRetry,
            modifier = modifier.testTag("settings-write-failed"),
        )
    }
}

/** Marks a text as a heading so TalkBack users can navigate between sections.
 *  `this.heading()` pins the call to the SemanticsPropertyReceiver extension —
 *  an unqualified `heading()` would resolve by implicit-receiver precedence and
 *  could silently flip to this Modifier extension (infinite recursion). */
fun Modifier.heading(): Modifier = semantics { this.heading() }

/** Floating section title for content sections and collections of independent cards.
 *  For a merged settings/hub stack use [ExpressiveGroupHeader] through
 *  `ExpressiveStackedList(title = ...)`: the title then belongs to the card.
 *  The 24dp/8dp rhythm keeps it visibly clear of the collection below. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    contentGap: Dp = Dimens.sectionHeaderGap,
    topSpacing: Dp = Dimens.sectionHeaderTop,
    titleStyle: TextStyle = MaterialTheme.typography.titleMediumEmphasized,
    textAlign: TextAlign? = null,
    /** The responsive outer gutter. Pass 0 when the host column already owns it. */
    horizontalPadding: Dp = screenGutter(),
) {
    Column {
        Spacer(Modifier.height(topSpacing))
        Text(
            title,
            style = titleStyle,
            color = titleColor,
            textAlign = textAlign,
            modifier = modifier
                .fillMaxWidth()
                .heading()
                .padding(horizontal = horizontalPadding),
        )
        Spacer(Modifier.height(contentGap))
    }
}

@Composable
internal fun WeightEditDialog(
    entry: WeightEntry?,
    initialUnit: String,
    initialGrams: Double?,
    precision: Double,
    zone: ZoneId,
    dateFormat: String?,
    locale: java.util.Locale,
    onDismiss: () -> Unit,
    photos: List<ProgressPhotoStore.ProgressPhoto> = emptyList(),
    onAddPhoto: () -> Unit = {},
    onRemovePhoto: (String) -> Unit = {},
    onSave: (grams: Double, iso: String) -> Unit,
) {
    val initialLocal = entry?.let { parseInstantOrNull(it.loggedAtIso) }?.atZone(zone)
    val now = remember(zone) { LocalDateTime.now(zone) }

    // Saveable draft: rotation keeps the dialled value/date/time. LocalDate saves
    // as its ISO string (the autoSaver takes only bundle types); hour/minute ints
    // as-is. The dial seeds from the edited entry, else the latest record, else
    // the typical-adult grip — a preview only, nothing is written until Save,
    // and the readout itself is tap-to-type for an exact value.
    val initialDisplay = snappedWeightDisplay(
        entry?.weightG ?: initialGrams ?: UNSET_WEIGHT_GRIP_G,
        initialUnit,
        precision,
    )
    var value by rememberSaveable { mutableStateOf(initialDisplay) }
    var dateIso by rememberSaveable {
        mutableStateOf((initialLocal?.toLocalDate() ?: now.toLocalDate()).toString())
    }
    var hour by rememberSaveable { mutableIntStateOf(initialLocal?.hour ?: now.hour) }
    var minute by rememberSaveable { mutableIntStateOf(initialLocal?.minute ?: now.minute) }
    val date = LocalDate.parse(dateIso)

    AppValueDialog(
        onDismissRequest = onDismiss,
        title = stringResource(if (entry == null) R.string.weight_add else R.string.weight_edit),
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = {
            val iso = LocalDateTime.of(date, LocalTime.of(hour, minute))
                .atZone(zone)
                .toInstant()
                .toString()
            onSave(toGrams(value, initialUnit), iso)
        },
    ) {
        DateTimeFields(
            date = date,
            hour = hour,
            minute = minute,
            onDateChange = { dateIso = it.toString() },
            onTimeChange = { h, m ->
                hour = h
                minute = m
            },
            dateFormat = dateFormat,
            locale = locale,
            // A weigh-in is always a past-or-present event: the picker must not
            // offer tomorrow (a future-dated first entry breaks analytics windows).
            maxDate = now.toLocalDate(),
        )
        Spacer(Modifier.height(Dimens.space8))
        WeightUnitRuler(
            value = value,
            onValueChange = { value = it },
            unitChoice = initialUnit,
            precision = precision,
            tagPrefix = "weight-ruler",
            contentDescription = stringResource(R.string.weight_edit),
        )
        Spacer(Modifier.height(Dimens.space16))
        WeightPhotosSection(
            photos = photos,
            onAdd = onAddPhoto,
            onRemove = onRemovePhoto,
        )
    }
}

@Composable
fun DataPanel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Dimens.radiusSurface)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = screenGutter())
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(
                if (onClick != null) {
                    Modifier
                        .clickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClickLabel = onClickLabel,
                            onClick = onClick,
                        )
                        .semantics(mergeDescendants = true) {}
                } else {
                    Modifier
                },
            )
            .padding(Dimens.space24),
        content = content,
    )
}

/** Width a [DataPanel]'s content has inside a card of [cardWidth]: the panel's own
 *  24dp inset and the screen gutter it applies. Kept beside [DataPanel] so a panel
 *  padding change cannot drift from the width a host measures against. */
@Composable
fun dataPanelContentWidth(cardWidth: Dp): Dp =
    (cardWidth - screenGutter() * 2 - Dimens.space24 * 2).coerceAtLeast(0.dp)

/** Informational sibling of [ErrorInline], with Frank's 24dp callout shape for
 *  standalone notices that need containment.
 *
 *  Action convention (§5.3): a notice that pairs its message with an action puts
 *  that action in [content] at full width — the multi-element case. Bare action
 *  rows (dialogs, sheets) stay end-aligned with the filled confirm last. */
@Composable
fun CalloutInline(
    message: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    leading: (@Composable () -> Unit)? = null,
    shape: Shape = RoundedCornerShape(Dimens.radiusCallout),
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(container)
            .padding(Dimens.space20),
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.height(Dimens.space8))
        }
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
            modifier = Modifier.fillMaxWidth(),
        )
        if (content != null) {
            Spacer(Modifier.height(Dimens.space8))
            content()
        }
    }
}

/** The sheet's label/value row: label left, value right, one line each, on the
 *  sheet's 24dp gutter. The one implementation for every sheet that shows
 *  label/value pairs (chat context, coach knowledge), so the value colours and
 *  the tabular treatment of dynamic values cannot drift apart per sheet. */
@Composable
fun LabelValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    valueMaxLines: Int = 1,
    valueTag: String? = null,
    horizontalPadding: Dp = Dimens.space24,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = Dimens.space4),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = labelColor,
        )
        Text(
            value,
            style = FrankTextStyles.tabular(MaterialTheme.typography.bodySmall),
            color = valueColor,
            maxLines = valueMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
        )
    }
}

/** Summary panel header for top-of-list heroes: a [DataPanel] with the shared
 *  identity [ExpressiveLeadingPlate] and a text column. Callers own the text
 *  styles and any testTags on their own texts; the panel tag rides on [modifier]. */
@Composable
fun HeroPanel(
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    iconContentDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    DataPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveLeadingPlate(
                icon = leadingIcon,
                contentDescription = iconContentDescription,
            )
            Spacer(Modifier.width(Dimens.space16))
            Column(content = content)
        }
    }
}
