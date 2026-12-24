package app.frank.nutrition

/** Generated description for a meal's food rows: identical names fold into one
 *  entry with their count, so adding two portions of the same product does not
 *  repeat the name twice. Order follows the first occurrence. */
internal fun generatedMealDescription(items: List<MealItemInput>): String {
    val counts = LinkedHashMap<String, Int>()
    items.forEach { item -> counts[item.name] = (counts[item.name] ?: 0) + 1 }
    return counts.entries.joinToString(", ") { (name, count) ->
        if (count > 1) "$name ×$count" else name
    }.trim()
}
