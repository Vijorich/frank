package app.frank.householdui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.household.ActiveShoppingOrder
import app.frank.household.HouseholdActor
import app.frank.household.Product
import app.frank.household.ShoppingItem
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** An item being edited together with its resolved product (null if deleted). */
@Immutable
data class ShoppingItemEdit(val item: ShoppingItem, val product: Product?)

@Immutable
data class ShoppingListUiState(
    val active: List<ShoppingItem> = emptyList(),
    val purchased: List<ShoppingItem> = emptyList(),
    val products: List<Product> = emptyList(),
    val adding: Boolean = false,
    val editing: ShoppingItemEdit? = null,
    val mergeHint: MergeHint? = null,
)

/**
 * Shopping-list data and dialog state. The drag-reorder gesture state is
 * deliberately left in the composition: it is pixel-level interaction state
 * tied to the list layout, not app state.
 */
/** One-shot undo payloads; the screen hosts the undo snackbars. */
sealed interface ShoppingEffect

/** The bulk clear: the journal window to invert plus the removed count (the
 *  snackbar message needs it). */
data class ClearedPurchased(val marks: JournalMarks, val removed: Int) : ShoppingEffect

/** A single item was removed (§5.7 undo-first); the journal window inverts it. */
data class ItemRemoved(val marks: JournalMarks) : ShoppingEffect

class ShoppingListViewModel(private val deps: ShoppingListScreenDeps) : ViewModel() {

    private val repo = deps.householdRepo

    private val dialogs = MutableStateFlow(ShoppingDialogs())

    // BUFFERED: a rendezvous channel drops trySend while no collector is attached.
    private val _effects = Channel<ShoppingEffect>(Channel.BUFFERED)

    /** One-shot events; the screen hosts the undo snackbar. */
    val effects: Flow<ShoppingEffect> = _effects.receiveAsFlow()

    /** The destructive bulk action goes through the VM like every other mutation
     *  in this pane; the UI only renders the undo affordance it emits. */
    fun clearPurchased() {
        val mark = journalMark(repo)
        val removed = repo.clearPurchasedItems(actor = HouseholdActor.USER)
        if (removed > 0) _effects.trySend(
            ClearedPurchased(
                JournalMarks(mark, journalMark(repo)),
                removed
            )
        )
    }

    /** §5.7 Reversibility Law: removing one item is a single reversible write —
     *  immediate (journal-undoable), surfaced with undo. */
    fun removeItem(item: ShoppingItem) {
        val mark = journalMark(repo)
        val removed = repo.removeItem(item.id, HouseholdActor.USER)
        if (removed != null) {
            _effects.trySend(ItemRemoved(JournalMarks(mark, journalMark(repo))))
        }
    }

    private val mergeHint = SingleMergeHint(repo)

    val state: StateFlow<ShoppingListUiState> = combine(
        repo.shoppingItems,
        repo.products,
        dialogs,
        mergeHint.state,
    ) { items, products, d, hint ->
        ShoppingListUiState(
            active = items.filter { !it.isPurchased }.sortedWith(ActiveShoppingOrder),
            purchased = items.filter { it.isPurchased }.sortedBy { it.purchasedAtIso },
            products = products,
            adding = d.adding,
            editing = d.editing,
            mergeHint = hint,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        repo.shoppingItems.value.let { items ->
            ShoppingListUiState(
                active = items.filter { !it.isPurchased }.sortedWith(ActiveShoppingOrder),
                purchased = items.filter { it.isPurchased }.sortedBy { it.purchasedAtIso },
                products = repo.products.value,
            )
        },
    )

    fun setAdding(open: Boolean) = dialogs.update { it.copy(adding = open) }

    fun editItem(editing: ShoppingItemEdit?) = dialogs.update { it.copy(editing = editing) }

    fun dismissMergeHint() = mergeHint.dismiss()

    fun togglePurchased(item: ShoppingItem, checked: Boolean) {
        if (checked) repo.purchaseItem(item.id, HouseholdActor.USER)
        else repo.returnShoppingItem(item.id, HouseholdActor.USER)
    }

    /** Applies the dragged order; a mid-drag store change is absorbed by the repo. */
    fun reorder(ids: List<String>): Boolean = repo.reorderActiveShoppingItems(ids)

    fun updateQuantity(item: ShoppingItem, quantity: Double, unit: String?) {
        repo.updateItemQuantity(item.id, quantity, unit, HouseholdActor.USER)
        editItem(null)
    }

    fun addItem(name: String, quantity: Double, unit: String?) {
        val result = repo.addItem(
            name = name,
            quantity = quantity,
            unit = unit,
            actor = HouseholdActor.USER,
        )
        dialogs.update { it.copy(adding = false) }
        mergeHint.show(result)
    }

    fun mergeProducts(created: Product, looksLike: Product): Boolean =
        mergeHint.merge(created, looksLike)

    private data class ShoppingDialogs(
        val adding: Boolean = false,
        val editing: ShoppingItemEdit? = null,
    )
}
