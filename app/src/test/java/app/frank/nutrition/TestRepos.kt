package app.frank.nutrition

import app.frank.db.TestDb
import app.frank.db.TestStores

/**
 * Repository fixtures for tests: the single construction path for a
 * [NutritionRepository] over a fresh in-memory database.
 *
 * The store comes from [TestStores.nutrition], so its asynchronous initial load
 * has already completed when the repository is handed back. A fresh in-memory
 * database per call keeps tests isolated. [faultInjector] forwards to the
 * store's write seam and [cycle] is the opt-in cycle context the insight
 * surfaces read.
 */
object TestRepos {
    fun nutrition(
        cycle: CycleContext = CycleContext.Empty,
        faultInjector: (() -> Unit)? = null,
    ): NutritionRepository = NutritionRepository(
        TestStores.nutrition(TestDb.inMemory(), faultInjector = faultInjector),
        cycle,
    )
}
