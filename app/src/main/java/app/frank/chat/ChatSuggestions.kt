package app.frank.chat

import androidx.annotation.StringRes
import app.frank.R

/** One empty-chat suggestion: either a bundled prompt or a user-authored text. */
sealed interface ChatSuggestion {
    val photo: Boolean get() = false

    data class Text(val text: String) : ChatSuggestion

    data class Prompt(@StringRes val resId: Int, override val photo: Boolean = false) : ChatSuggestion
}

/**
 * Default suggestions are contextual: a meal prompt that fits the time of day
 * while today has no meals, a weight prompt while the week has none, plus photo
 * and water. Custom suggestions replace the defaults but keep the photo action.
 */
fun chatSuggestionSpecs(
    custom: List<String>,
    hour: Int,
    hasMealsToday: Boolean,
    hasWeightThisWeek: Boolean,
): List<ChatSuggestion> {
    if (custom.isNotEmpty()) {
        return custom.map { ChatSuggestion.Text(it) } + ChatSuggestion.Prompt(R.string.suggestion_photo, true)
    }
    val meal = when {
        hour < 11 -> R.string.suggestion_breakfast
        hour < 16 -> R.string.suggestion_lunch
        else -> R.string.suggestion_dinner
    }
    return buildList {
        if (hasMealsToday) add(ChatSuggestion.Prompt(R.string.suggestion_eat))
        else add(ChatSuggestion.Prompt(meal))
        add(ChatSuggestion.Prompt(R.string.suggestion_photo, true))
        add(ChatSuggestion.Prompt(R.string.suggestion_water))
        if (!hasWeightThisWeek) add(ChatSuggestion.Prompt(R.string.suggestion_weight))
    }
}
