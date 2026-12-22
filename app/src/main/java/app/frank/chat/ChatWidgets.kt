package app.frank.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.style.rememberUpdatedStyleState
import androidx.compose.foundation.style.styleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.App
import app.frank.R
import app.frank.chatwidgets.BundledWidget
import app.frank.chatwidgets.BundledWidgetRegistry
import app.frank.chatwidgets.LiveNutrition
import app.frank.chatwidgets.LiveShopping
import app.frank.chatwidgets.WidgetNav
import app.frank.chatwidgets.isBundledWidget
import app.frank.chatwidgets.rememberLiveNutrition
import app.frank.chatwidgets.rememberLiveShopping
import app.frank.settings.UiPrefs
import app.frank.ui.Dimens
import app.frank.ui.FrankStyles
import app.frank.ui.uiLocale

fun liveWidgetIds(msgs: List<StoredMessage>, expanded: Set<String>, cap: Int = 2): Set<String> {
    // Allocation-free: ChatContent recomputes this on every streaming-token
    // emission (its remember is keyed on the re-emitted message list), so the
    // newest `cap` widget ids are collected straight into the result set instead
    // of a filter/map/takeLast/plus chain.
    val live = LinkedHashSet<String>(expanded.size + cap)
    var remaining = cap
    for (i in msgs.indices.reversed()) {
        val m = msgs[i]
        if (m.role == StoredMessage.ROLE_TOOL && m.widgetUri != null) {
            live.add(m.id)
            if (--remaining == 0) break
        }
    }
    live.addAll(expanded)
    return live
}

@Composable
fun WidgetNote(
    text: String,
    modifier: Modifier = Modifier,
    tag: String? = null,
    onExpand: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val styleState = rememberUpdatedStyleState(interactionSource)
    Box(
        modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .fillMaxWidth()
            .clip(FrankStyles.widgetCardShape)
            // Surface first, clickable next so the ripple paints on top, then
            // the 24dp content inset: the whole card is tappable. The fallback
            // notes (disabled/unavailable) keep the same card anatomy even
            // without a click target, never a bare sentence.
            .styleable(styleState, FrankStyles.widgetCard())
            .then(
                if (onExpand != null) {
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = onExpand,
                        )
                } else {
                    Modifier
                }
            )
            .padding(Dimens.space24)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun WidgetSlot(
    msg: StoredMessage,
    uri: String,
    nav: WidgetNav = WidgetNav.NoOp,
    /** Transcript-resolved width class for widgets whose layout splits on it; the
     *  decision is made once above the lazy list, never measured per item. */
    wide: Boolean = false,
    /** Widget-visibility pref. The transcript host resolves it once and passes the
     *  Boolean; a standalone composition (tests) leaves it null and the slot reads
     *  the pref itself. */
    widgetsEnabled: Boolean? = null,
    /** Live store values, collected once above the transcript: per-row collection
     *  multiplied one subscription per visible widget card. Null falls back to a
     *  per-slot collection for standalone composition. */
    liveNutrition: LiveNutrition? = null,
    liveShopping: LiveShopping? = null,
) {
    // Standalone composition (tests) has no transcript host to resolve the pref, so
    // this one helper owns the per-slot subscription; the transcript passes the
    // Boolean down and no row ever collects the flow.
    val enabled = if (widgetsEnabled != null) widgetsEnabled else rememberWidgetsEnabledLocally()
    if (!enabled) {
        WidgetNote(
            text = stringResource(R.string.widget_disabled_hint, widgetDisplayName(uri)),
            tag = "widgetDisabled",
        )
        return
    }
    if (isBundledWidget(uri)) {
        val live = liveNutrition
            ?: if (uri.needsLiveNutrition()) rememberLiveNutrition() else null
        val liveShoppingValue = liveShopping
            ?: if (uri.needsLiveShopping()) rememberLiveShopping() else null
        BundledWidget(
            uri,
            msg.structuredContent.ifBlank { msg.text },
            nav,
            wide,
            live,
            liveShoppingValue,
        )
        return
    }
    WidgetNote(text = stringResource(R.string.widget_unavailable), tag = "widgetUnavailable")
}

/** Human-readable widget name for notes and hints — never the raw ui:// URI. */
@Composable
internal fun widgetDisplayName(uri: String): String {
    val spec = BundledWidgetRegistry.spec(uri)
    if (spec != null) return stringResource(spec.titleRes)
    // A legacy/unknown bundled URI still gets a readable name, never the raw URI.
    // The real widget surface is fully localized in BundledWidgetRegistry; this is
    // only a fallback.
    return uri.substringAfterLast('/').replace('-', ' ')
        .replaceFirstChar { it.uppercase(uiLocale()) }
}

/** Whether the bundled card at [this] URI renders live store state; the meal-logged,
 *  share and shopping-list cards are payload-only. Unknown URIs keep the historical
 *  default (WidgetSlot only asks after isBundledWidget gated them out). */
private fun String.needsLiveNutrition(): Boolean =
    BundledWidgetRegistry.spec(this)?.liveNutrition ?: true

/** Whether the bundled card at [this] URI follows the household Shopping list; only
 *  the shopping-list card does. */
private fun String.needsLiveShopping(): Boolean =
    BundledWidgetRegistry.spec(this)?.liveShopping == true

/** Transcript-level gates for the hoisted live collections: the transcript is
 *  append-only, so this is evaluated once per list shape, not per widget row. */
internal fun List<StoredMessage>.wantsLiveNutrition(): Boolean =
    any { it.widgetUri?.needsLiveNutrition() == true }

internal fun List<StoredMessage>.wantsLiveShopping(): Boolean =
    any { it.widgetUri?.needsLiveShopping() == true }

/** The transcript's prop for a standalone [WidgetSlot]. */
@Composable
private fun rememberWidgetsEnabledLocally(): Boolean {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { runCatching { App.graph.uiPrefs }.getOrElse { UiPrefs.get(ctx) } }
    return prefs.widgetsEnabled.collectAsStateWithLifecycle().value
}
