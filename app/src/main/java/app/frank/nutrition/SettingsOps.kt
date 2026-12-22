package app.frank.nutrition

import java.time.LocalDate

internal class SettingsOps(private val store: NutritionStore) {

    fun setGoals(transform: (NutritionGoals) -> NutritionGoals) {
        store.updateGoals { current ->
            // Any write is an explicit goals decision (editor or onboarding save,
            // a coach tool, apply-suggestions): from now on an all-empty goals
            // state is the writer's own and must not be re-seeded over.
            val transformed = transform(current)
            val normalized = transformed.copy(
                everSaved = true,
                dailyCalories = transformed.dailyCalories?.takeIf { it > 0 },
            )
            // A ceiling without a value is stale intent. Prune it on every write so
            // clearing a goal cannot silently reactivate its old ceiling later.
            val next = normalized.copy(
                hardCeilings = normalized.hardCeilings.filter { normalized.limitValue(it) != null },
            )
            when {
                next.targetWeightG == null -> next.copy(targetSetDateIso = null)
                next.targetWeightG != current.targetWeightG ->
                    next.copy(
                        targetSetDateIso = LocalDate.now(resolveZone(store.settings.value.timezone))
                            .toString()
                    )

                else -> next
            }
        }
    }

    fun updateSettings(transform: (NutritionSettings) -> NutritionSettings) {
        store.updateSettings(transform)
    }

    fun setMetricEnabled(kind: MetricKind, enabled: Boolean) {
        require(kind != MetricKind.WEIGHT) { "Weight is always tracked and cannot be toggled" }
        require(kind in MeasurementCatalog.trackableKinds) { "Metric $kind is not trackable yet" }
        store.updateSettings { s ->
            val current = s.enabledMetrics.orEmpty()
            val kept = if (enabled) current else current.filterNot { it == kind.name }
            val next = if (enabled && kind.name !in kept) kept + kind.name else kept
            val known = MeasurementCatalog.trackableKinds.map { it.name }
            s.copy(enabledMetrics = known.filter { it in next } + next.filterNot { it in known }
                .sorted())
        }
    }
}
