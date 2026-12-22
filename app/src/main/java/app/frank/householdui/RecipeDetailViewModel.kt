package app.frank.householdui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.RecipeDraft
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.LocalDate

/** One-shot events the shell renders outside the state. */
sealed interface RecipeDetailEffect {
    /** A journal-affecting action ran; the snackbar's undo rolls back the marks window. */
    @Immutable
    data class JournalUndo(val marks: JournalMarks) : RecipeDetailEffect

    /** The recipe was planned into a slot; navigate the Home tab to the plan and hand
     *  it the journal window, so the destination hosts the undo that this screen's
     *  snackbar host could not outlive. */
    @Immutable
    data class Planned(val date: String, val slot: MealSlot, val marks: JournalMarks) :
        RecipeDetailEffect

    /** The recipe was deleted (§5.7 undo-first); pop back and hand the undo payload
     *  to the recipes pane, whose snackbar host outlives this screen. */
    @Immutable
    data class Deleted(val deleted: RecipeDeleted) : RecipeDetailEffect
}

@Immutable
data class RecipeDetailUiState(
    val recipe: Recipe? = null,
    val products: List<Product> = emptyList(),
    val editing: Boolean = false,
    val planning: Boolean = false,

    /** Result of the last stock-up; cleared when the next detail action starts. */
    val ingredientsAdded: HouseholdRepository.AddedIngredientsResult? = null,
    val mergeHints: List<MergeHint> = emptyList(),
)

class RecipeDetailViewModel(
    private val deps: RecipeDetailScreenDeps,
    private val recipeId: String,
) : ViewModel() {

    private val repo = deps.householdRepo

    private val dialogs = MutableStateFlow(DetailDialogs())

    private val mergeHints = MergeHintQueue(repo)

    private val _effects = Channel<RecipeDetailEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<RecipeDetailEffect> = _effects.receiveAsFlow()

    val state: StateFlow<RecipeDetailUiState> = combine(
        repo.recipes,
        repo.products,
        dialogs,
        mergeHints.state,
    ) { recipes, products, d, hints ->
        RecipeDetailUiState(
            recipe = recipes.firstOrNull { it.id == recipeId },
            products = products,
            editing = d.editing,
            planning = d.planning,
            ingredientsAdded = d.ingredientsAdded,
            mergeHints = hints,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        RecipeDetailUiState(
            recipe = repo.recipes.value.firstOrNull { it.id == recipeId },
            products = repo.products.value,
        ),
    )

    fun setEditing(open: Boolean) =
        dialogs.update { it.copy(editing = open, ingredientsAdded = null) }

    fun openPlanning() =
        dialogs.update { it.copy(planning = true, ingredientsAdded = null) }

    fun dismissPlanning() = dialogs.update { it.copy(planning = false) }

    fun planTo(date: LocalDate, slot: MealSlot, servings: Double = 1.0) {
        val recipe = state.value.recipe ?: return
        val mark = journalMark(repo)
        try {
            repo.addPlanSlot(
                dateIso = date.toString(),
                slot = slot,
                recipeId = recipe.id,
                quantity = servings,
                actor = HouseholdActor.USER,
            )
        } catch (_: IllegalArgumentException) {
            dialogs.update { it.copy(planning = false) }
            return
        }
        val marks = JournalMarks(mark, journalMark(repo))
        dialogs.update {
            it.copy(
                planning = false,
                ingredientsAdded = null
            )
        }
        _effects.trySend(RecipeDetailEffect.Planned(date.toString(), slot, marks))
    }

    fun addIngredientsToShoppingList() {
        val mark = journalMark(repo)
        val result = repo.addRecipeIngredientsToShoppingList(recipeId, HouseholdActor.USER)
        dialogs.update { it.copy(ingredientsAdded = result) }
        if (result != null && result.newCount + result.mergedCount > 0) {
            _effects.trySend(RecipeDetailEffect.JournalUndo(JournalMarks(mark, journalMark(repo))))
        }
    }

    fun clearIngredientsAdded() =
        dialogs.update { it.copy(ingredientsAdded = null) }

    fun delete() {
        val mark = journalMark(repo)
        val deleted = repo.deleteRecipe(recipeId, HouseholdActor.USER)
        if (deleted != null) {
            _effects.trySend(
                RecipeDetailEffect.Deleted(
                    RecipeDeleted(JournalMarks(mark, journalMark(repo)), deleted.recipe.title)
                )
            )
        }
    }

    fun update(draft: RecipeDraft) {
        val result = repo.replaceRecipe(recipeId, draft)
        dialogs.update { it.copy(editing = false, ingredientsAdded = null) }
        if (result != null) mergeHints.show(result.newProducts, result.mergeHints)
    }

    fun mergeTopHint(): Boolean = mergeHints.mergeTop()

    fun keepTopHint() = mergeHints.keepTop()

    /** One-tap mark from the detail top bar (no undo surface). */
    fun toggleFavorite() {
        val recipe = state.value.recipe ?: return
        repo.setRecipeFavorite(recipe.id, !recipe.isFavorite)
    }

    private data class DetailDialogs(
        val editing: Boolean = false,
        val planning: Boolean = false,
        val ingredientsAdded: HouseholdRepository.AddedIngredientsResult? = null,
    )
}
