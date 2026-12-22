package app.frank.nutrition

/**
 * The LLM-facing summary of one product. Kept compact on purpose: the model
 * needs the numbers, the basis it must scale from, and the caveats that stop it
 * from treating missing community data as zero or allergens as a safety promise.
 */
fun formatFoodResult(food: FoodResult): String {
    fun macro(value: Double?, unit: String, field: String? = null): String =
        if (value == null) {
            "n/a"
        } else {
            modifierPrefix(field?.let(food::modifierOf)) + nf(value) + " " + unit
        }

    val title = if (food.brand != null) food.name + " (" + food.brand + ")" else food.name
    val basis = if (food.basisGrams == 100.0) {
        "per 100 g"
    } else {
        "per serving (" + (food.serving ?: (nf1(food.basisGrams) + " g")) + ")"
    }
    val packageLabel = food.quantityLabel?.takeIf { it.isNotBlank() }
    val lines = mutableListOf(
        title,
        "Basis: $basis" + (packageLabel?.let { " · package $it" } ?: ""),
        "Calories: " + macro(food.calories, "kcal", FoodAmount.CALORIES) +
            " · Protein: " + macro(food.proteinG, "g", FoodAmount.PROTEIN) +
            " · Carbs: " + macro(food.carbsG, "g", FoodAmount.CARBS) +
            " · Fat: " + macro(food.fatG, "g", FoodAmount.FAT),
    )

    val fats = listOfNotNull(
        food.saturatedFatG?.let {
            "Sat fat: " + macro(it, "g", FoodAmount.SATURATED_FAT)
        },
        food.saltG?.let { "Salt: " + macro(it, "g", FoodAmount.SALT) },
        food.addedSugarG?.let { "Added sugar: " + macro(it, "g", FoodAmount.ADDED_SUGAR) },
        food.caffeineMg?.let { "Caffeine: " + macro(it, "mg", FoodAmount.CAFFEINE) },
    )
    if (fats.isNotEmpty()) lines += fats.joinToString(" · ")

    lines += "Fiber: " + macro(food.fiberG, "g", FoodAmount.FIBER) +
        " · Sugar (total): " + macro(food.sugarG, "g", FoodAmount.SUGAR) +
        " · Sodium: " + macro(food.sodiumMg, "mg", FoodAmount.SODIUM)

    val unknown = mutableListOf<String>()
    if (food.fiberG == null) unknown += "fiber"
    if (food.sugarG == null) unknown += "sugar"
    if (food.sodiumMg == null) unknown += "sodium"
    if (unknown.isNotEmpty()) {
        lines += "(Open Food Facts has no " + unknown.joinToString(" or ") +
            " figure for this product; that is missing data, not a zero. Estimate from the ingredients and still pass the value to log_meals.)"
    }

    val grades = listOfNotNull(
        food.nutriscoreGrade?.takeIf { it.isNotBlank() }?.let { "Nutri-Score " + it.uppercase() },
        food.novaGroup?.let { "NOVA " + it },
    )
    if (grades.isNotEmpty()) lines += grades.joinToString(" · ")

    if (food.nutrientLevels.isNotEmpty()) {
        lines += "Nutrient levels: " + food.nutrientLevels.entries
            .sortedBy { it.key }
            .joinToString(", ") { it.key + " " + it.value }
    }
    if (food.allergens.isNotEmpty()) lines += "Allergens: " + food.allergens.joinToString(", ")
    if (food.traces.isNotEmpty()) lines += "Traces: " + food.traces.joinToString(", ")
    if (food.additives.isNotEmpty()) lines += "Additives: " + food.additives.joinToString(", ")
    food.ingredientsText?.takeIf { it.isNotBlank() }?.let { text ->
        val shortened = text.take(240)
        lines += "Ingredients: " + if (text.length > 240) shortened + "…" else shortened
    }
    val quality = mutableListOf<String>()
    food.completeness?.let { quality += "completeness " + nf(it * 100) + "%" }
    if (food.dataQualityTags.isNotEmpty()) quality += food.dataQualityTags.joinToString(", ")
    if (quality.isNotEmpty()) lines += "Data quality: " + quality.joinToString(" · ")
    lines += "Community data may be incomplete; allergens are a hint, not a safety guarantee."

    lines += if (food.source == "search") {
        "Source: Open Food Facts search (ODbL, barcode " + food.barcode + ")"
    } else {
        "Source: Open Food Facts (ODbL, barcode " + food.barcode + ")"
    }
    return lines.joinToString("\n")
}
