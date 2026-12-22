package app.frank.household

import androidx.room3.withWriteTransaction
import app.frank.db.AppDatabase
import app.frank.db.DebouncedDomainStore
import app.frank.db.ReadinessGatedStateFlow
import app.frank.db.TableTracker
import app.frank.db.WriteScheduler
import app.frank.db.chunkedForDelete
import app.frank.db.syncCommitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Ordinal order is load-bearing: [WriteScheduler] drains in this order, FK
 *  parents ([PRODUCTS]) before [SHOPPING]/[RECIPES]/[MENU_PLAN] children. */
internal enum class HouseholdTable { PRODUCTS, SHOPPING, RECIPES, MENU_PLAN }

/** One plan entry is keyed by its stable [MenuPlanSlot.id]. */

/** Plain working copies of everything a wholesale replace touches (journal included);
 *  see [HouseholdStore.replaceAll]. */
internal class WorkingSet(
    var products: List<Product>,
    var shoppingItems: List<ShoppingItem>,
    var recipes: List<Recipe>,
    var menuPlan: List<MenuPlanSlot>,
    var journal: List<ChangeJournalEntry>,
)

class HouseholdStore(
    private val db: AppDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val debounceMs: Long = 300L,
    private val retryBaseMs: Long = 2_000L,
    private val faultInjector: (() -> Unit)? = null,
) : DebouncedDomainStore {
    private val dao get() = db.householdDao()

    private val _ready = CompletableDeferred<Unit>()

    /** Suspends until the initial DAO load has populated the read-model. */
    override suspend fun awaitReady() = _ready.await()

    private val _products = MutableStateFlow(emptyList<Product>())
    val products: StateFlow<List<Product>> = gated(_products, "HouseholdStore.products")

    private val _shoppingItems = MutableStateFlow(emptyList<ShoppingItem>())
    val shoppingItems: StateFlow<List<ShoppingItem>> =
        gated(_shoppingItems, "HouseholdStore.shoppingItems")

    private val _recipes = MutableStateFlow(emptyList<Recipe>())
    val recipes: StateFlow<List<Recipe>> = gated(_recipes, "HouseholdStore.recipes")

    private val _menuPlan = MutableStateFlow(emptyList<MenuPlanSlot>())
    val menuPlan: StateFlow<List<MenuPlanSlot>> = gated(_menuPlan, "HouseholdStore.menuPlan")

    /** Session-only undo log; never persisted (see [ChangeOp]). */
    private val _journal = MutableStateFlow(emptyList<ChangeJournalEntry>())
    val journal: StateFlow<List<ChangeJournalEntry>> = gated(_journal, "HouseholdStore.journal")

    /** Public read-model facade: `.value` fails loudly until the initial load lands. */
    private fun <T> gated(flow: StateFlow<T>, label: String): StateFlow<T> =
        ReadinessGatedStateFlow(flow, label) { _ready.isCompleted }

    private val productsTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: Product -> it.id },
        upsert = { dao.upsertProducts(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteProductsByIds(it) } },
    )
    private val shoppingTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: ShoppingItem -> it.id },
        upsert = { dao.upsertShoppingItems(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteShoppingItemsByIds(it) } },
    )
    private val recipesTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: Recipe -> it.id },
        upsert = { dao.upsertRecipes(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteRecipesByIds(it) } },
    )
    private val menuPlanTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: MenuPlanSlot -> it.id },
        upsert = { dao.upsertMenuPlanSlots(it) },
        // Per-key PK delete: one bound id.
        delete = { keys -> keys.forEach { dao.deleteMenuPlanSlotById(it) } },
    )

    private val writer = WriteScheduler(
        scope = scope,
        debounceMs = debounceMs,
        retryBaseMs = retryBaseMs,
        persist = ::persist,
        // The enum order IS the FK-safe drain order: parents (PRODUCTS) before
        // the children that reference them, so one debounce window can never
        // write a child ahead of its parent row.
        drainOrder = compareBy { it: HouseholdTable -> it.ordinal },
    )
    override val lastWriteFailed: StateFlow<Boolean> = writer.lastWriteFailed

    private val updateLock = Any()

    // Declared after updateLock and the trackers on purpose: the loader coroutine must never
    // observe a not-yet-initialized property (the launch below can run before the constructor ends).
    init {
        scope.launch {
            try {
                val products = dao.allProducts()
                val shoppingItems = dao.allShoppingItems()
                val recipes = dao.allRecipes()
                val menuPlan = dao.allMenuPlanSlots()
                synchronized(updateLock) {
                    _products.value = products
                    _shoppingItems.value = shoppingItems
                    _recipes.value = recipes
                    _menuPlan.value = menuPlan
                    productsTracker.adopt(products)
                    shoppingTracker.adopt(shoppingItems)
                    recipesTracker.adopt(recipes)
                    menuPlanTracker.adopt(menuPlan)
                }
                _ready.complete(Unit)
            } catch (e: Exception) {
                Timber.e(e, "HouseholdStore: initial load failed")
                _ready.completeExceptionally(e)
            }
        }
    }

    fun updateProducts(transform: (List<Product>) -> List<Product>) =
        updateFlow(_products, HouseholdTable.PRODUCTS, transform)

    fun updateShoppingItems(transform: (List<ShoppingItem>) -> List<ShoppingItem>) =
        updateFlow(_shoppingItems, HouseholdTable.SHOPPING, transform)

    fun updateRecipes(transform: (List<Recipe>) -> List<Recipe>) =
        updateFlow(_recipes, HouseholdTable.RECIPES, transform)

    fun updateMenuPlan(transform: (List<MenuPlanSlot>) -> List<MenuPlanSlot>) =
        updateFlow(_menuPlan, HouseholdTable.MENU_PLAN, transform)

    fun updateJournal(transform: (List<ChangeJournalEntry>) -> List<ChangeJournalEntry>) {
        check(_ready.isCompleted) { "HouseholdStore written before the initial load completed" }
        synchronized(updateLock) {
            _journal.value = transform(_journal.value)
        }
    }

    private fun <T> updateFlow(
        flow: MutableStateFlow<T>,
        table: HouseholdTable,
        transform: (T) -> T
    ) {
        check(_ready.isCompleted) { "HouseholdStore written before the initial load completed" }
        synchronized(updateLock) {
            val next = transform(flow.value)
            if (next == flow.value) return
            flow.value = next
        }
        writer.scheduleWrite(table)
    }

    /**
     * Wholesale replacement of the four read models and the journal. The journal is
     * REPLACED too (default: cleared): a wholesale replacement invalidates surviving
     * entries — a pending Undo would apply stale inverses to freshly replaced rows.
     */
    internal fun adopt(
        products: List<Product>,
        shoppingItems: List<ShoppingItem>,
        recipes: List<Recipe>,
        menuPlan: List<MenuPlanSlot>,
        journal: List<ChangeJournalEntry> = emptyList(),
    ) {
        check(_ready.isCompleted) { "HouseholdStore adopted before the initial load completed" }
        synchronized(updateLock) {
            _products.value = products; productsTracker.adopt(products)
            _shoppingItems.value = shoppingItems; shoppingTracker.adopt(shoppingItems)
            _recipes.value = recipes; recipesTracker.adopt(recipes)
            _menuPlan.value = menuPlan; menuPlanTracker.adopt(menuPlan)
            _journal.value = journal
        }
    }

    /** Restore-shaped [adopt]: the session undo log is cleared with everything else. */
    internal fun adopt(snapshot: HouseholdRestoreSnapshot) =
        adopt(snapshot.products, snapshot.shoppingItems, snapshot.recipes, snapshot.menuPlan)

    /**
     * Writes the kitchen's four tables inside the caller's restore transaction, in the
     * FK-safe order ([HouseholdTable]'s ordinal order: products before the rows that
     * reference them). It opens no transaction of its own - the whole restore is one -
     * and never touches the read-model: [adopt] publishes that after the commit.
     *
     * [faultInjector] fires between the parent and child upserts, the same seam
     * [replaceAll] uses to prove a rolled-back transaction leaves nothing behind.
     */
    internal suspend fun writeRowsIn(
        snapshot: HouseholdRestoreSnapshot,
        faultInjector: (() -> Unit)? = null,
    ) {
        require(snapshot.menuPlan.all { it.id.isNotBlank() }) {
            "menu plan restore rows need non-blank ids"
        }
        require(snapshot.menuPlan.map { it.id }.distinct().size == snapshot.menuPlan.size) {
            "menu plan restore rows need unique ids"
        }
        dao.deleteAllProducts()
        dao.deleteAllShoppingItems()
        dao.deleteAllRecipes()
        dao.deleteAllMenuPlanSlots()
        if (snapshot.products.isNotEmpty()) dao.upsertProducts(snapshot.products)
        if (snapshot.shoppingItems.isNotEmpty()) dao.upsertShoppingItems(snapshot.shoppingItems)
        faultInjector?.invoke()
        if (snapshot.recipes.isNotEmpty()) dao.upsertRecipes(snapshot.recipes)
        if (snapshot.menuPlan.isNotEmpty()) dao.upsertMenuPlanSlots(snapshot.menuPlan)
    }

    /**
     * Wholesale replacement of all four tables and the journal in one step (the
     * full-backup restore shape): [transform] mutates a [WorkingSet] snapshot, the rows
     * are rewritten inside ONE write transaction (a failed transaction leaves DB, read
     * models and journal untouched), then the read models flip once via [adopt].
     *
     * Guarantee: the snapshot, [transform], the transaction AND the publish all run
     * inside the same critical section [updateFlow] mutates under, so a concurrent
     * mutation cannot land between the snapshot and the publish and be silently
     * discarded — it is applied to the replaced state instead of being clobbered.
     * Return `false` from [transform] to abort with nothing written or published.
     *
     * Debounced writers are quiesced around the transaction like a restore, so a
     * pending write cannot overwrite the replaced rows afterwards. [faultInjector]
     * fires mid-transaction (test seam) so a failure rolls back partial writes instead
     * of leaving a half-replaced table set.
     */
    internal suspend fun replaceAll(transform: (WorkingSet) -> Boolean) {
        // The critical section is thread-owned and the transaction is blocking, so both
        // run on ONE IO thread (runBlocking keeps the coroutine from hopping threads
        // mid-section) — never on the caller's (possibly Main) thread.
        withContext(Dispatchers.IO) {
            synchronized(updateLock) {
                check(_ready.isCompleted) { "HouseholdStore replaced before the initial load completed" }
                val ws = WorkingSet(
                    products = _products.value,
                    shoppingItems = _shoppingItems.value,
                    recipes = _recipes.value,
                    menuPlan = _menuPlan.value,
                    journal = _journal.value,
                )
                if (!transform(ws)) return@synchronized
                suspendWrites()
                try {
                    runBlocking {
                        flush()
                        db.withWriteTransaction {
                            writeRowsIn(
                                HouseholdRestoreSnapshot(
                                    products = ws.products,
                                    shoppingItems = ws.shoppingItems,
                                    recipes = ws.recipes,
                                    menuPlan = ws.menuPlan,
                                ),
                                faultInjector = faultInjector,
                            )
                        }
                    }
                    // adopt INSIDE the try, before the finally re-arms writes: deferred
                    // writes must persist the replaced read-model, not the pre-replacement one.
                    adopt(ws.products, ws.shoppingItems, ws.recipes, ws.menuPlan, ws.journal)
                } finally {
                    resumeWrites()
                }
            }
        }
    }

    override suspend fun flush() {
        awaitReady()
        writer.flush()
    }

    /** Same contract as [app.frank.nutrition.NutritionStore.retryWrite] and
     *  [app.frank.health.HealthProfileStore.retryWrite]: re-drive the pending tables now
     *  instead of waiting out the backoff, then drain. */
    override suspend fun retryWrite() {
        writer.retryNow()
        writer.flush()
    }

    /** Defers debounced writes while a full-backup restore replaces the tables; see WriteScheduler. */
    override fun suspendWrites() = writer.suspendWrites()

    /** Releases [suspendWrites] and writes whatever was deferred. */
    override fun resumeWrites() = writer.resumeWrites()

    private suspend fun persist(table: HouseholdTable): Boolean = try {
        when (table) {
            HouseholdTable.PRODUCTS -> productsTracker.syncCommitted(_products.value, ::transact)
            HouseholdTable.SHOPPING -> shoppingTracker.syncCommitted(
                _shoppingItems.value,
                ::transact
            )

            HouseholdTable.RECIPES -> recipesTracker.syncCommitted(_recipes.value, ::transact)
            HouseholdTable.MENU_PLAN -> menuPlanTracker.syncCommitted(_menuPlan.value, ::transact)
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "HouseholdStore: failed to persist %s", table)
        false
    }

    private suspend fun transact(block: suspend () -> Unit) {
        faultInjector?.invoke()
        db.withWriteTransaction { block() }
    }
}
