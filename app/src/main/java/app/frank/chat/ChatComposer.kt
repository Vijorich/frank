package app.frank.chat

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.capture.PhotoAttachment
import app.frank.capture.VoiceInputError
import app.frank.capture.VoiceInputListener
import app.frank.capture.VoiceRecognition
import app.frank.capture.awaitingEncode
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.LocalReducedMotion
import app.frank.ui.emphasizedTweenSpec
import app.frank.ui.iconContentTransform
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.roundToInt

internal const val COMPOSER_MAX_VISIBLE_LINES = 5.5f

private object ComposerTokens {
    val Slot = Dimens.touchTarget

    val Padding = Dimens.space8

    val IconInner = (Slot - Dimens.iconMedium) / 2

    val CapsuleMinHeight = Slot + Padding * 2
}

@Composable
fun ChatComposer(
    photos: ImmutableList<PhotoAttachment>,
    /** Returns false when the send was rejected (e.g. no provider) — the composer then
     *  keeps the draft instead of destroying it. */
    onSend: (String) -> Boolean,
    onAttachGallery: () -> Unit,
    onAttachCamera: () -> Unit,
    onRemovePhoto: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isRunning: Boolean = false,
    onCancel: () -> Unit = {},
    quoteToInsert: String? = null,
    onQuoteInserted: () -> Unit = {},
    suggestionToInsert: String? = null,
    onSuggestionInserted: () -> Unit = {},
    /** Mic-to-type voice input availability (a speech service on the device). */
    voiceInputEnabled: Boolean = false,
    /** Session failures surface where the shell can show them (snackbars). */
    onVoiceError: (VoiceInputError) -> Unit = {},
) {
    // Saveable like the photo attachments (PendingPhotosSaver) and the edit-draft:
    // an unsent message survives an activity recreation. Per-chat scoping comes from
    // the NavEntry-scoped saveable registry, not from this state holder.
    val textState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    // Voice input (tap-toggle): partials replace the recognized segment on top of the
    // draft captured at listen start, so the live text in the field IS the feedback.
    val context = LocalContext.current
    val voiceLanguageTag = uiLocale().toLanguageTag()
    // Keyed: a locale change must build a recognizer for the new language, not keep
    // the first tag for the composer's lifetime.
    val voiceRecognition = remember(context, voiceLanguageTag) {
        VoiceRecognition(context, voiceLanguageTag)
    }
    DisposableEffect(voiceRecognition) {
        onDispose { voiceRecognition.destroy() }
    }
    var listening by remember { mutableStateOf(false) }
    var voiceBase by remember { mutableStateOf("") }
    // A rebuilt recognizer is idle again: do not leave the trailing slot showing a
    // listening state for a session the old instance took with it.
    LaunchedEffect(voiceRecognition) {
        listening = false
        voiceBase = ""
    }
    fun appendVoiceText(received: String) {
        val joined = if (voiceBase.isBlank()) received else "$voiceBase $received"
        textState.setTextAndPlaceCursorAtEnd(joined)
    }
    fun startVoice() {
        if (!voiceRecognition.isAvailable) {
            onVoiceError(VoiceInputError.UNAVAILABLE)
            return
        }
        voiceBase = textState.text.toString().trim()
        listening = true
        voiceRecognition.start(object : VoiceInputListener {
            override fun onPartial(text: String) = appendVoiceText(text)
            override fun onFinal(text: String) {
                listening = false
                appendVoiceText(text)
            }

            override fun onError(error: VoiceInputError) {
                listening = false
                onVoiceError(error)
            }
        })
    }
    fun stopVoice() {
        listening = false
        voiceRecognition.stop()
    }
    val micVisible = voiceInputEnabled
    val voicePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) startVoice() else onVoiceError(VoiceInputError.PERMISSION) }
    // The mic's two taps are separate callbacks, so the trailing slot can swap
    // the glyph without re-deciding what a tap means: the slot's state already
    // says whether the mic is listening.
    val onVoiceStart: () -> Unit = {
        voicePermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val onVoiceStop: () -> Unit = { stopVoice() }
    LaunchedEffect(suggestionToInsert) {
        val suggestion = suggestionToInsert ?: return@LaunchedEffect
        // A suggestion replaces whatever the composer holds: tapping two
        // suggestions in a row picks the second, never concatenates both.
        textState.setTextAndPlaceCursorAtEnd(suggestion)
        onSuggestionInserted()
    }
    LaunchedEffect(quoteToInsert) {
        val quote = quoteToInsert ?: return@LaunchedEffect
        val quotedBlock = quote.lines().joinToString("\n") { "> $it" }
        val current = textState.text.toString()
        textState.setTextAndPlaceCursorAtEnd(
            if (current.isBlank()) {
                "$quotedBlock\n\n"
            } else {
                "$quotedBlock\n\n$current"
            },
        )
        onQuoteInserted()
    }
    // Saveable: an open attachment preview is dialog visibility and must survive
    // recreation (DESIGN.md §5.5). The index is tolerant of a restored photo list
    // that lost the row.
    var previewIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    fun trySend() {
        val current = textState.text.toString()
        if (current.isBlank() && photos.isEmpty()) return
        if (isRunning) return
        // Clear only on acceptance: a rejected send (no provider) must keep the draft.
        if (onSend(current.trim())) textState.clearText()
    }

    Column(
        modifier
            .fillMaxWidth(),
    ) {
        if (photos.isNotEmpty()) {
            ComposerPhotoRow(
                photos = photos,
                onRemovePhoto = onRemovePhoto,
                onPreview = { previewIndex = it },
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
            verticalAlignment = Alignment.Bottom,
        ) {
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val textStyle = MaterialTheme.typography.bodyLarge
                .copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                )
            val lineHeightPx = with(density) {
                val lh = textStyle.lineHeight
                (if (lh == TextUnit.Unspecified) textStyle.fontSize * 1.4f else lh).toPx()
            }
            val maxFieldHeightPx = (lineHeightPx * COMPOSER_MAX_VISIBLE_LINES).roundToInt()
            val placeholder = stringResource(R.string.composer_message)
            BasicTextField(
                state = textState,
                textStyle = textStyle,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                // A message starts with a capital: the keyboard mirrors what
                // the composed text will look like.
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Default,
                ),
                // The visible cap is the capsule's maxFieldHeightPx (5.5 lines).
                // This inner limit only bounds the field's own scroll for a
                // pathological draft; it never decides the visible height.
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 20),
                modifier = Modifier
                    .weight(1f)
                    .testTag("composerCapsule")
                    .semantics { contentDescription = placeholder },
                decorator = TextFieldDecorator { inner ->
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        // Deferred read: only this decorator needs the draft, so a
                        // keystroke recomposes the capsule subcomposition instead of
                        // the whole composer (photos, menu and voice wiring included).
                        val text = textState.text.toString()
                        // Messenger rule: the trailing slot is the voice button while
                        // the draft is empty, and swaps to send as soon as there is
                        // text or a photo. Listening keeps the mic (its stop state).
                        val voiceMode = micVisible && !isRunning &&
                            (listening || (text.isBlank() && photos.isEmpty()))
                        val compactTextWidthDp =
                            ((constraints.maxWidth.toFloat() / density.density).dp -
                                ComposerTokens.Slot * 2 -
                                ComposerTokens.Padding * 4).coerceAtLeast(
                                ComposerTokens.Slot
                            )
                        val compactTextWidthPx = with(density) { compactTextWidthDp.roundToPx() }
                        // Measure the draft synchronously instead of probing with a hidden
                        // Text node: writing that probe's size back from onGloballyPositioned
                        // was a layout→composition backwards write (a second pass and a
                        // one-frame-late capsule), and the probe node rode every frame.
                        val overflow = remember(text, compactTextWidthPx, textStyle) {
                            textMeasurer.measure(
                                text = text.ifEmpty { " " },
                                style = textStyle,
                                softWrap = true,
                                // Only the one-line/multi-line decision is needed; a
                                // long draft must not be laid out in full per key.
                                maxLines = 2,
                                constraints = Constraints(maxWidth = compactTextWidthPx),
                            ).size.height > lineHeightPx + 1f
                        }
                        ComposerCapsule(
                            expanded = overflow,
                            lineHeightPx = lineHeightPx.roundToInt(),
                            maxFieldHeightPx = maxFieldHeightPx,
                            attach = {
                                ComposerAttachMenu(
                                    onAttachGallery = onAttachGallery,
                                    onAttachCamera = onAttachCamera,
                                )
                            },
                            textSlot = {
                                Box(
                                    // Fill the measured text slot so the hint and the
                                    // field align to the direction's start edge: a
                                    // wrapping Box sits at textX (the left edge even in
                                    // RTL) and would left-align the RTL hint.
                                    Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    // Visible hint, the AppSearchBar pattern: drawn only
                                    // while the draft is empty, under the editable field
                                    // (so the cursor paints above it), and hidden from
                                    // the accessibility tree because the field already
                                    // carries the same text as its persistent name. The
                                    // wrapper keeps a test anchor for the visual/gesture
                                    // tests without re-exposing the hint to TalkBack.
                                    if (text.isEmpty()) {
                                        Box(Modifier.testTag("composerHint")) {
                                            Text(
                                                placeholder,
                                                style = textStyle.copy(
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.clearAndSetSemantics {},
                                            )
                                        }
                                    }
                                    inner()
                                }
                            },
                            trailing = {
                                // One trailing action at a time (DESIGN.md §3.5
                                // "Icon action slots"): the slot crossfades and
                                // scales 0.8 -> 1.0 on the fast spatial token.
                                // AnimatedContent owns the slot's size, and the
                                // capsule's own layout keeps the draft where it is.
                                val action = when {
                                    voiceMode -> if (listening) {
                                        ComposerTrailingAction.MIC_LISTENING
                                    } else {
                                        ComposerTrailingAction.MIC
                                    }

                                    isRunning -> ComposerTrailingAction.STOP
                                    photos.awaitingEncode -> ComposerTrailingAction.ENCODING
                                    else -> ComposerTrailingAction.SEND
                                }
                                val actionTransform = iconContentTransform()
                                AnimatedContent(
                                    targetState = action,
                                    transitionSpec = { actionTransform },
                                    // Both glyphs keep the slot's trailing edge and
                                    // stay centred while they cross over.
                                    contentAlignment = Alignment.CenterEnd,
                                    label = "composerTrailingAction",
                                ) { current ->
                                    when (current) {
                                        ComposerTrailingAction.MIC -> ComposerMicButton(
                                            listening = false,
                                            onToggle = onVoiceStart,
                                        )

                                        ComposerTrailingAction.MIC_LISTENING -> ComposerMicButton(
                                            listening = true,
                                            onToggle = onVoiceStop,
                                        )

                                        ComposerTrailingAction.STOP -> ComposerStopButton(
                                            onCancel = onCancel,
                                        )

                                        ComposerTrailingAction.ENCODING -> ComposerEncodingButton()

                                        ComposerTrailingAction.SEND -> ComposerSendButton(
                                            // The live draft is read here, not from a
                                            // captured value: the swap keeps the
                                            // content of the state it was built with,
                                            // so the button must not answer from a
                                            // stale draft.
                                            enabled = textState.text.toString().isNotBlank() ||
                                                photos.isNotEmpty(),
                                            onSend = { trySend() },
                                        )
                                    }
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    previewIndex?.let { idx ->
        photos.getOrNull(idx)?.let { p ->
            AttachmentLightbox(p, onDismiss = { previewIndex = null })
        }
    }
}

@Composable
private fun ComposerMicButton(
    listening: Boolean,
    onToggle: () -> Unit,
) {
    AppIconButton(
        onClick = onToggle,
        modifier = Modifier.testTag(if (listening) "voiceStopButton" else "voiceButton"),
    ) {
        Icon(
            ImageVector.vectorResource(if (listening) R.drawable.stop else R.drawable.mic),
            contentDescription = stringResource(
                if (listening) R.string.cd_voice_stop else R.string.cd_voice_input
            ),
            // Tertiary is the "active without failure" attention tone (DESIGN.md §3.1);
            // a recording state is exactly that, never an error.
            tint = if (listening) MaterialTheme.colorScheme.tertiary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ComposerCapsule(
    expanded: Boolean,
    lineHeightPx: Int,
    maxFieldHeightPx: Int,
    attach: @Composable () -> Unit,
    textSlot: @Composable () -> Unit,
    /** One trailing action: the mic while the draft is empty, send once it is not. */
    trailing: @Composable () -> Unit,
) {
    // Capsule height and corner radius animate on the non-overshooting emphasized
    // tween (DESIGN.md §3.5 "Chat composer height"): the plate grows/shrinks
    // around its bottom edge while the content stays bottom-aligned, so the
    // caret and newest line remain visible and the top lines reveal/clip as the
    // capsule settles. The field is still measured at its target height every
    // frame, so typing/caret tracking stays exact; reduced motion snaps.
    val density = LocalDensity.current
    val padH = with(density) { ComposerTokens.Padding.roundToPx() }
    val padV = with(density) { ComposerTokens.Padding.roundToPx() }
    val slotGap = with(density) { ComposerTokens.Padding.roundToPx() }
    val iconInnerPx = with(density) { ComposerTokens.IconInner.roundToPx() }
    val expandedTextInset = padH + iconInnerPx
    val minHeightPx = with(density) { ComposerTokens.CapsuleMinHeight.roundToPx() }
    val capsuleColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val reducedMotion = LocalReducedMotion.current
    var targetHeightPx by remember { mutableStateOf<Int?>(null) }
    val animatedHeight = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(targetHeightPx, reducedMotion) {
        val target = targetHeightPx ?: return@LaunchedEffect
        if (!initialized) {
            animatedHeight.snapTo(target.toFloat())
            initialized = true
        } else if (reducedMotion) {
            animatedHeight.snapTo(target.toFloat())
        } else {
            animatedHeight.animateTo(target.toFloat(), emphasizedTweenSpec())
        }
    }
    val cornerTarget = if (expanded) {
        Dimens.radiusComposer
    } else {
        val height = targetHeightPx ?: minHeightPx
        with(density) { height.toDp() / 2 }
    }
    val corner = if (reducedMotion) {
        cornerTarget
    } else {
        animateDpAsState(
            targetValue = cornerTarget,
            animationSpec = emphasizedTweenSpec(),
            label = "composerCorner",
        ).value
    }
    val shape = RoundedCornerShape(corner)
    Layout(
        content = {
            Layout(
                content = {
                    attach()
                    textSlot()
                    trailing()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { targetHeightPx = it.height },
            ) { measurables, constraints ->
                val attachPlaceable = measurables[0].measure(Constraints())
                val trailingPlaceable = measurables[2].measure(Constraints())
                val fullWidth = constraints.maxWidth
                val rtl = layoutDirection == LayoutDirection.Rtl

                // Attach sits on the leading edge, the trailing action on the other; the
                // draft measures against exactly the width left between them.
                val attachW = attachPlaceable.width
                val trailingW = trailingPlaceable.width
                val attachX = if (rtl) fullWidth - padH - attachW else padH
                val trailingX = if (rtl) padH else fullWidth - padH - trailingW
                val textWidth = when {
                    expanded -> fullWidth - expandedTextInset * 2
                    rtl -> attachX - slotGap - (trailingX + trailingW + slotGap)
                    else -> trailingX - slotGap - (attachX + attachW + slotGap)
                }.coerceIn(0, fullWidth)
                val textX = when {
                    expanded -> if (rtl) fullWidth - expandedTextInset - textWidth else expandedTextInset
                    rtl -> attachX - slotGap - textWidth
                    else -> attachX + attachW + slotGap
                }
                val textPlaceable = measurables[1].measure(
                    Constraints(
                        minWidth = 0,
                        maxWidth = textWidth,
                        minHeight = 0,
                        maxHeight = maxFieldHeightPx
                    ),
                )
                val buttonsHeight = maxOf(attachPlaceable.height, trailingPlaceable.height)
                val compactHeight = maxOf(lineHeightPx, buttonsHeight) + padV * 2
                val expandedHeight =
                    expandedTextInset * 2 + textPlaceable.height +
                        (if (buttonsHeight > 0) padV + buttonsHeight - iconInnerPx else 0)
                val height = maxOf(
                    minHeightPx,
                    if (expanded) expandedHeight else compactHeight,
                )
                layout(fullWidth, height) {
                    val textY =
                        if (expanded) expandedTextInset else ((height - textPlaceable.height) / 2f).roundToInt()
                    textPlaceable.place(textX, textY)
                    attachPlaceable.place(attachX, height - padV - attachPlaceable.height)
                    trailingPlaceable.place(trailingX, height - padV - trailingPlaceable.height)
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(capsuleColor, shape)
            .testTag("composerCapsuleBox"),
    ) { measurables, constraints ->
        val inner = measurables.single()
        val placeable = inner.measure(
            Constraints(
                minWidth = 0,
                maxWidth = constraints.maxWidth,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            ),
        )
        val height = if (initialized) {
            animatedHeight.value.roundToInt().coerceAtLeast(0)
        } else {
            placeable.height
        }
        layout(constraints.maxWidth, height) {
            // Bottom-aligned: the composer is anchored to the bottom of the input
            // area, so growth reveals the newest line and clips the oldest.
            placeable.place(0, height - placeable.height)
        }
    }
}
