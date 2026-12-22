package app.frank.chatwidgets

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.ui.Dimens
import app.frank.widgetpayload.ShoppingListPayload

/** Compact Shopping-list card; the full screen stays one tap away. */
@Composable
internal fun ShoppingListWidget(
    dataJson: String,
    nav: WidgetNav = WidgetNav.NoOp,
    live: LiveShopping? = null,
) {
    val parsed = remember(dataJson) { parseWidgetPayload<ShoppingListPayload>(dataJson) }
    // Count and names follow the current list; the payload snapshot stays the
    // fallback (previews, tests, no graph).
    val payload = remember(parsed, live?.items, live?.products) { live?.payload() ?: parsed }
    if (payload == null) {
        WidgetEmpty(
            tag = "shoppingListWidget",
            text = stringResource(R.string.widget_payload_invalid),
            icon = ImageVector.vectorResource(R.drawable.shopping_cart),
        )
        return
    }
    val activeCount = payload.activeCount
    val names = payload.names
    val openLabel = stringResource(R.string.widget_shopping_open)

    WidgetPanel(
        tag = "shoppingListWidget",
        onClick = nav.openShoppingList,
        onClickLabel = openLabel,
    ) {
        WidgetHeader(
            title = stringResource(R.string.shopping_list_title),
            // A qualified count, not a bare digit: the only unqualified meta line
            // among the widget cards was unreadable without context.
            meta = pluralStringResource(R.plurals.widget_shopping_meta, activeCount, activeCount),
        )
        Spacer(Modifier.height(Dimens.space8))
        val hidden = activeCount - names.size
        Text(
            if (activeCount == 0 || names.isEmpty()) {
                stringResource(R.string.shopping_empty)
            } else {
                names.joinToString(", ") +
                    if (hidden > 0) {
                        " " + pluralStringResource(R.plurals.widget_shopping_more, hidden, hidden)
                    } else {
                        ""
                    }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // No duplicated "Open" button: the whole panel is the navigation target, the
        // same single-affordance contract as every sibling card (§6.7).
    }
}
