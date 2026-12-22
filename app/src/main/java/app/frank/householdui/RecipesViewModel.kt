package app.frank.householdui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.household.HouseholdActor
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

@Immutable
data class RecipesUiState(
    val recipes: List<Recipe> = emptyList(),
    val products: List<Product> = emptyList(),
    val adding: Boolean = false,
    val editing: Recipe? = null,
    val mergeHints: List<MergeHint> = emptyList(),
)

/** One-shot undo payload for a recipe delete: the journal window to invert. */
data class RecipeDeleted(val marks: JournalMarks, val title: String)

class RecipesViewModel(
    private val deps: RecipesScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val repo = deps.householdRepo

    // Persist which editor is open so process death restores the same draft instead
    // of leaving a positionally-saved draft to be consumed by another recipe.
    private val dialogs = MutableStateFlow(
        RecipesDialogs(
            adding = savedState.get<Boolean>(KEY_ADDING) == true,
            editing = savedState.get<String>(KEY_EDITING_ID)
                ?.let { id -> repo.recipes.value.firstOrNull { it.id == id } },
        ),
    )

    private val mergeHints = MergeHintQueue(repo)

    // BUFFERED: a rendezvous channel drops trySend while no collector is attached.
    private val _effects = Channel<RecipeDeleted>(Channel.BUFFERED)

    /** One-shot events; the screen hosts the undo snackbar. */
    val effects: Flow<RecipeDeleted> = _effects.receiveAsFlow()

    val state: StateFlow<RecipesUiState> = combine(
        repo.recipes,
        repo.products,
        dialogs,
        mergeHints.state,
    ) { recipes, products, d, hints ->
        RecipesUiState(
            recipes = recipes,
            products = products,
            adding = d.adding,
            editing = d.editing,
            mergeHints = hints,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        RecipesUiState(
            recipes = repo.recipes.value,
            products = repo.products.value
        ),
    )

    fun setAdding(open: Boolean) {
        savedState[KEY_ADDING] = open
        dialogs.update { it.copy(adding = open) }
    }

    fun editRecipe(recipe: Recipe?) {
        if (recipe == null) savedState.remove<String>(KEY_EDITING_ID)
        else savedState[KEY_EDITING_ID] = recipe.id
        dialogs.update { it.copy(editing = recipe) }
    }

    fun create(draft: RecipeDraft) {
        val result = repo.createRecipe(draft, actor = HouseholdActor.USER)
        dialogs.update { it.copy(adding = false) }
        savedState[KEY_ADDING] = false
        mergeHints.show(result.newProducts, result.mergeHints)
    }

    fun update(recipeId: String, draft: RecipeDraft) {
        val result = repo.replaceRecipe(recipeId, draft)
        savedState.remove<String>(KEY_EDITING_ID)
        dialogs.update { it.copy(editing = null) }
        if (result != null) mergeHints.show(result.newProducts, result.mergeHints)
    }

    /** §5.7 Reversibility Law: a single reversible delete executes immediately
     *  (journal-undoable) and surfaces undo — never a blocking confirmation. */
    fun delete(recipe: Recipe) {
        val before = journalMark(repo)
        val deleted = repo.deleteRecipe(recipe.id, HouseholdActor.USER)
        if (deleted != null) {
            savedState.remove<String>(KEY_EDITING_ID)
            dialogs.update { it.copy(editing = null) }
            _effects.trySend(
                RecipeDeleted(JournalMarks(before, journalMark(repo)), recipe.title)
            )
        }
    }

    fun mergeTopHint(): Boolean = mergeHints.mergeTop()

    fun keepTopHint() = mergeHints.keepTop()

    /** One-tap mark from the list row (no undo surface). */
    fun toggleFavorite(recipe: Recipe) {
        repo.setRecipeFavorite(recipe.id, !recipe.isFavorite)
    }

    private data class RecipesDialogs(
        val adding: Boolean = false,
        val editing: Recipe? = null,
    )

    companion object {
        private const val KEY_ADDING = "recipes.adding"
        private const val KEY_EDITING_ID = "recipes.editingId"
    }
}
