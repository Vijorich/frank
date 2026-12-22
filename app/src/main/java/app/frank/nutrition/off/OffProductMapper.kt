package app.frank.nutrition.off

import app.frank.nutrition.FoodAmount
import app.frank.nutrition.FoodResult
import app.frank.nutrition.nf1
import app.frank.tools.lenientChild
import app.frank.tools.lenientText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * JSON -> [FoodResult]. The single mapping for both routes: a barcode product
 * and a Search-a-licious hit share the same OFF field names, so a fallback
 * added here (kJ -> kcal, salt -> sodium, mixed per-100 g/per-serving data)
 * applies everywhere and cannot drift between scan and search.
 */
internal object OffProductMapper {

    private const val PER_100 = "_100g"
    private const val PER_SERVING = "_serving"

    private val NUTRIENT_KEYS = listOf(
        "energy-kcal", "energy-kj", "energy",
        "proteins", "carbohydrates", "fat",
        "fiber", "sugars", "added-sugars",
        "sodium", "salt", "caffeine", "saturated-fat",
    )

    fun map(
        product: JsonObject,
        code: String,
        source: String,
        lang: String,
    ): FoodResult? {
        val nutriments = product.lenientChild("nutriments")
        val aggregate = aggregatedSet(product)
        val servingGrams = servingWeightGrams(product)
        val perServing = servingGrams != null && hasAny(nutriments, PER_SERVING)
        val suffix = if (perServing) PER_SERVING else PER_100
        val basis = servingGrams?.takeIf { perServing } ?: 100.0
        val servingLabel = product.lenientText("serving_size")?.trim()?.ifBlank { null }
            ?.let(::unescapeHtmlEntities)

        val calories = energyKcal(nutriments, aggregate, suffix, servingGrams)
        val protein = grams(nutriments, aggregate, "proteins", suffix, servingGrams)
        val carbs = grams(nutriments, aggregate, "carbohydrates", suffix, servingGrams)
        val fat = grams(nutriments, aggregate, "fat", suffix, servingGrams)
        val fiber = grams(nutriments, aggregate, "fiber", suffix, servingGrams)
        val sugar = grams(nutriments, aggregate, "sugars", suffix, servingGrams)
        val addedSugar = grams(nutriments, aggregate, "added-sugars", suffix, servingGrams)
        val saturatedFat = grams(nutriments, aggregate, "saturated-fat", suffix, servingGrams)
        val salt = grams(nutriments, aggregate, "salt", suffix, servingGrams)
        val sodium = sodiumMg(nutriments, aggregate, suffix, servingGrams)
        val caffeine = caffeineMg(nutriments, aggregate, suffix, servingGrams)
        val sodiumMg = sodium?.value
        val caffeineMg = caffeine?.value
        val saltG = salt?.value
        val saturatedFatG = saturatedFat?.value
        val addedSugarG = addedSugar?.value

        val hasNutrition = listOf(
            calories, protein, carbs, fat, fiber, sugar, addedSugar,
            sodiumMg, caffeineMg, saturatedFat, salt,
        ).any { it != null }
        if (!hasNutrition) return null

        val modifiers = buildMap {
            fun record(key: String, nutrient: Nutrient?) {
                nutrient?.modifier?.let { put(key, it) }
            }
            record(FoodAmount.CALORIES, calories)
            record(FoodAmount.PROTEIN, protein)
            record(FoodAmount.CARBS, carbs)
            record(FoodAmount.FAT, fat)
            record(FoodAmount.FIBER, fiber)
            record(FoodAmount.SUGAR, sugar)
            record(FoodAmount.ADDED_SUGAR, addedSugar)
            record(FoodAmount.SATURATED_FAT, saturatedFat)
            record(FoodAmount.SALT, salt)
            record(FoodAmount.SODIUM, sodium)
            record(FoodAmount.CAFFEINE, caffeine)
        }

        val packageGrams = packageWeightGrams(product)
        val quantity = packageGrams?.let { formatGrams(it) }
            ?: product.lenientText("quantity")?.trim()?.ifBlank { null }

        return FoodResult(
            name = localizedText(product, "product_name", lang) ?: "Product $code",
            brand = firstBrand(product),
            serving = if (perServing) servingLabel ?: formatGrams(basis) else "100 g",
            calories = calories?.value,
            proteinG = protein?.value,
            carbsG = carbs?.value,
            fatG = fat?.value,
            fiberG = fiber?.value,
            sugarG = sugar?.value,
            sodiumMg = sodiumMg,
            basisGrams = basis,
            barcode = code,
            source = source,
            caffeineMg = caffeineMg,
            saturatedFatG = saturatedFatG,
            saltG = saltG,
            addedSugarG = addedSugarG,
            quantityLabel = quantity,
            packageGrams = packageGrams,
            servingGrams = servingGrams,
            nutriscoreGrade = product.lenientText("nutriscore_grade")
                ?.trim()
                ?.lowercase(Locale.ROOT)
                ?.takeUnless { it.isBlank() || it == "unknown" || it == "not-applicable" },
            novaGroup = (product["nova_group"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 },
            nutrientLevels = nutrientLevels(product),
            allergens = allergens(product),
            traces = tags(product, "traces_tags").ifEmpty { tags(product, "traces") },
            additives = tags(product, "additives_tags").ifEmpty { tags(product, "additives") },
            // The LLM summary shows 240 chars; 1000 keeps the field useful without
            // letting a huge ingredient list bloat the saveable search state.
            ingredientsText = localizedText(product, "ingredients_text", lang)?.take(1000),
            completeness = rawDouble(product["completeness"]),
            dataQualityTags = dataQuality(product),
            lastModifiedT = (product["last_modified_t"] as? JsonPrimitive)?.longOrNull,
            uniqueScansN = (product["unique_scans_n"] as? JsonPrimitive)?.intOrNull,
            imageFrontUrl = product.lenientText("image_front_url")?.ifBlank { null },
            // Thumbnail only: the full-size front photo can be thousands of px
            // and is not worth decoding just to show a 48–120 dp tile.
            imageFrontSmallUrl = product.lenientText("image_front_small_url")?.ifBlank { null },
            imageNutritionUrl = product.lenientText("image_nutrition_url")?.ifBlank { null },
            obsolete = product.lenientText("obsolete") == "on" ||
                (product["obsolete"] as? JsonPrimitive)?.booleanOrNull == true,
            modifiers = modifiers,
        )
    }

    /** One nutrient amount as OFF published it, with the label modifier it carried. */
    private data class Nutrient(val value: Double, val modifier: String? = null)

    /** One `nutrition.aggregated_set` tower: normalized per-100 values with units. */
    private data class AggregatedNutrient(
        val value: Double,
        val unit: String?,
        val modifier: String?,
    )

    private class Aggregate(private val nutrients: JsonObject?) {
        fun get(key: String): AggregatedNutrient? {
            val node = nutrients?.get(key) as? JsonObject ?: return null
            val value = rawDouble(node["value"]) ?: rawDouble(node["value_computed"])
                ?: return null
            val unit = node.lenientText("unit")?.trim()?.lowercase(Locale.ROOT)?.ifBlank { null }
            return AggregatedNutrient(value, unit, normalizeModifier(node.lenientText("modifier")))
        }
    }

    /**
     * The v3 `nutrition.aggregated_set` is a second, normalized source: some
     * products fill only it, while their flat `_100g` keys stay empty. It is
     * expressed per 100 g (or 100 ml), which is exactly the app's default basis.
     */
    private fun aggregatedSet(product: JsonObject): Aggregate {
        val nutrition = product.lenientChild("nutrition") ?: return Aggregate(null)
        val set = nutrition.lenientChild("aggregated_set") ?: return Aggregate(null)
        val per = set.lenientText("per")?.trim()?.lowercase(Locale.ROOT)?.replace(" ", "")
        // Exact per-100 basis only: a `1000g` or absent `per` must not silently
        // become per 100 g and shift every nutrient by an order of magnitude.
        if (per != "100g" && per != "100ml") return Aggregate(null)
        return Aggregate(set.lenientChild("nutrients"))
    }

    private fun normalizeModifier(raw: String?): String? = when (raw?.trim()) {
        "<", "≤" -> "<"
        "~", "≈" -> "~"
        ">" -> ">"
        else -> null
    }

    /** Energy: kcal label first, then kJ converted, then a bare energy + unit. */
    private fun energyKcal(
        n: JsonObject?,
        aggregate: Aggregate,
        suffix: String,
        servingGrams: Double?,
    ): Nutrient? {
        rawNutrient(n, aggregate, "energy-kcal", suffix, servingGrams)?.let { raw ->
            val unit = raw.unit ?: n?.lenientText("energy-kcal_unit")
            return Nutrient(energyInKcal(raw.value, unit, defaultKcal = true), raw.modifier)
        }
        rawNutrient(n, aggregate, "energy-kj", suffix, servingGrams)?.let { raw ->
            val unit = raw.unit ?: n?.lenientText("energy-kj_unit")
            return Nutrient(energyInKcal(raw.value, unit, defaultKcal = false), raw.modifier)
        }
        rawNutrient(n, aggregate, "energy", suffix, servingGrams)?.let { raw ->
            val unit = raw.unit ?: n?.lenientText("energy_unit")
            return Nutrient(energyInKcal(raw.value, unit, defaultKcal = true), raw.modifier)
        }
        return null
    }

    private fun energyInKcal(value: Double, unit: String?, defaultKcal: Boolean): Double {
        val normalized = unit?.trim()?.lowercase(Locale.ROOT)
        return when (normalized) {
            "kj", "кдж" -> value / 4.184
            "kcal" -> value
            null, "" -> if (defaultKcal) value else value / 4.184
            else -> value
        }
    }

    private fun grams(
        n: JsonObject?,
        aggregate: Aggregate,
        key: String,
        suffix: String,
        servingGrams: Double?,
    ): Nutrient? {
        val raw = rawNutrient(n, aggregate, key, suffix, servingGrams) ?: return null
        val grams = massInGrams(raw.value, raw.unit) ?: return null
        return Nutrient(grams, raw.modifier)
    }

    private fun sodiumMg(
        n: JsonObject?,
        aggregate: Aggregate,
        suffix: String,
        servingGrams: Double?,
    ): Nutrient? {
        val raw = rawNutrient(n, aggregate, "sodium", suffix, servingGrams)
        if (raw != null) {
            val unit = (raw.unit ?: n?.lenientText("sodium_unit"))
                ?.trim()
                ?.lowercase(Locale.ROOT)
            val value = when (unit) {
                "mg" -> raw.value
                "kg" -> raw.value * 1_000_000.0
                null, "", "g" -> raw.value * 1000.0
                // An unrelated unit is not converted; fall through to salt rather
                // than reporting a wrong figure.
                else -> null
            }
            if (value != null) return Nutrient(value, raw.modifier)
        }
        // No usable sodium figure: OFF's salt is the same measurement in another unit.
        val salt = rawNutrient(n, aggregate, "salt", suffix, servingGrams) ?: return null
        val saltGrams = massInGrams(salt.value, salt.unit) ?: return null
        return Nutrient(saltGrams / 2.5 * 1000.0, salt.modifier)
    }

    private fun caffeineMg(
        n: JsonObject?,
        aggregate: Aggregate,
        suffix: String,
        servingGrams: Double?,
    ): Nutrient? {
        val raw = rawNutrient(n, aggregate, "caffeine", suffix, servingGrams)
            ?: rawDouble(n?.get("caffeine"))?.let { RawNutrient(it, null) }
            ?: return null
        // A flat value carries no per-value unit; OFF puts it on the object.
        val unit = raw.unit
            ?: n?.lenientText("caffeine_unit")?.trim()?.lowercase(Locale.ROOT)?.ifBlank { null }
        val value = when {
            unit == "g" -> raw.value * 1000.0
            unit == "mg" -> raw.value
            // OFF usually carries `caffeine_unit`, but live products exist with
            // the field omitted and the value in grams (Red Bull: 0.032 g/100 ml).
            // Values below 1 are grams in practice; a milligram figure is >= 1.
            unit == null && raw.value < 1.0 -> raw.value * 1000.0
            unit == null -> raw.value
            else -> return null
        }
        return Nutrient(value, raw.modifier)
    }

    private fun massInGrams(value: Double, unit: String?): Double? =
        when (unit?.trim()?.lowercase(Locale.ROOT)) {
            "mg" -> value / 1000.0
            "kg" -> value * 1000.0
            null, "", "g", "gram", "grams" -> value
            else -> null
        }

    /**
     * A value for the chosen basis. OFF products can be complete on one basis
     * and partial on the other; the math to convert between the two is exact,
     * so a missing per-serving protein is derived from per-100 g rather than
     * reported as missing. The aggregate set is always per 100 g and is the
     * last source before a nutrient reads as absent.
     */
    private fun rawNutrient(
        n: JsonObject?,
        aggregate: Aggregate,
        key: String,
        suffix: String,
        servingGrams: Double?,
    ): RawNutrient? {
        if (n != null) {
            rawDouble(n["$key$suffix"])?.let { value ->
                return RawNutrient(value, normalizeModifier(n.lenientText("$key$MODIFIER_SUFFIX")))
            }
            if (servingGrams != null && servingGrams > 0.0) {
                val other = if (suffix == PER_SERVING) PER_100 else PER_SERVING
                rawDouble(n["$key$other"])?.let { value ->
                    val converted = if (suffix == PER_SERVING) {
                        value * servingGrams / 100.0
                    } else {
                        value * 100.0 / servingGrams
                    }
                    return RawNutrient(
                        converted,
                        normalizeModifier(n.lenientText("$key$MODIFIER_SUFFIX")),
                    )
                }
            }
        }
        aggregate.get(key)?.let { entry ->
            val value = if (suffix == PER_SERVING && servingGrams != null) {
                entry.value * servingGrams / 100.0
            } else {
                entry.value
            }
            return RawNutrient(value, entry.modifier, entry.unit)
        }
        return null
    }

    private data class RawNutrient(
        val value: Double,
        val modifier: String?,
        val unit: String? = null,
    )

    private const val MODIFIER_SUFFIX = "_modifier"

    private fun hasAny(n: JsonObject?, suffix: String): Boolean =
        n != null && NUTRIENT_KEYS.any { rawDouble(n["$it$suffix"]) != null }

    private fun rawDouble(v: Any?): Double? {
        val n = when (v) {
            is Number -> v.toDouble()
            is JsonPrimitive -> v.doubleOrNull
            is String -> v.toDoubleOrNull()
            else -> null
        }
        return n?.takeIf { it.isFinite() }
    }

    /** The localised field if the user's language has one, else the base field. */
    private fun localizedText(product: JsonObject, base: String, lang: String): String? {
        val safe = lang.trim().lowercase(Locale.ROOT)
        if (safe.length in 2..3 && safe != "und") {
            product.lenientText("${base}_$safe")?.trim()?.ifBlank { null }?.let {
                return unescapeHtmlEntities(it)
            }
        }
        return product.lenientText(base)?.trim()?.ifBlank { null }?.let(::unescapeHtmlEntities)
    }

    private fun nutrientLevels(product: JsonObject): Map<String, String> =
        product.lenientChild("nutrient_levels")?.entries?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.orEmpty().toMap()

    private fun allergens(product: JsonObject): List<String> {
        val direct = stringList(product, "allergens")
        if (direct.isNotEmpty()) {
            return direct.map {
                if (':' in it) humanizeTag(it) else unescapeHtmlEntities(it)
            }
        }
        return tags(product, "allergens_tags")
    }

    private fun tags(product: JsonObject, key: String): List<String> =
        stringList(product, key).map(::humanizeTag)

    private fun dataQuality(product: JsonObject): List<String> =
        (stringList(product, "data_quality_errors_tags") +
            stringList(product, "data_quality_warnings_tags") +
            stringList(product, "data_quality_warnings") +
            stringList(product, "data_quality_bugs_tags"))
            .map(::humanizeTag)
            .distinct()

    private fun stringList(product: JsonObject, key: String): List<String> =
        when (val value = product[key]) {
            is JsonArray -> value.mapNotNull { element ->
                when (element) {
                    is JsonPrimitive -> element.contentOrNull?.trim()?.ifBlank { null }
                    is JsonObject -> (element.lenientText("id") ?: element.lenientText("name"))
                        ?.trim()
                        ?.ifBlank { null }
                    else -> null
                }
            }
            is JsonPrimitive -> value.contentOrNull
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            else -> emptyList()
        }

    private fun humanizeTag(tag: String): String =
        tag.substringAfter(':').replace('-', ' ').trim()

    /** OFF's brand shapes: an array (search), a comma string (v3), or a taxonomy id. */
    private val TAXONOMY_LANG_PREFIX = Regex("^[A-Za-z]{2}:")

    private fun firstBrand(product: JsonObject): String? {
        val first = when (val raw = product["brands"]) {
            is JsonArray -> (raw.firstOrNull() as? JsonPrimitive)?.contentOrNull
            is JsonPrimitive -> raw.contentOrNull?.substringBefore(',')
            else -> null
        }
        return first?.trim()?.replace(TAXONOMY_LANG_PREFIX, "")?.trim()?.ifBlank { null }
            ?.let(::unescapeHtmlEntities)
            ?.trim()
            ?.ifBlank { null }
    }

    private fun servingWeightGrams(product: JsonObject): Double? {
        val quantity = product.lenientText("serving_quantity")?.trim()
        val unit = product.lenientText("serving_quantity_unit")?.trim()
        parseGrams(quantity)?.let { return it }
        quantity?.replace(',', '.')?.toDoubleOrNull()?.let { numeric ->
            massGrams(numeric, unit)?.takeIf { it > 0.0 }?.let { return it }
        }
        return parseGrams(product.lenientText("serving_size"))
    }

    private fun packageWeightGrams(product: JsonObject): Double? {
        val quantity = product.lenientText("product_quantity")?.trim()
        val unit = product.lenientText("product_quantity_unit")?.trim()
        quantity?.replace(',', '.')?.toDoubleOrNull()?.let { numeric ->
            massGrams(numeric, unit)?.takeIf { it > 0.0 }?.let { return it }
        }
        return parseGrams(product.lenientText("quantity"))
    }

    /**
     * A serving/package label to grams. Handles `34 g`, `(34 g)`, `34g`,
     * `0.5 kg`, `2 x 30 g` (60 g, not 30) and `1 scoop (34 g)`. Volume units are
     * deliberately not converted: a millilitre is not a gram without a density.
     */
    internal fun parseGrams(raw: String?): Double? {
        val text = raw?.trim()?.lowercase(Locale.ROOT)?.replace(',', '.') ?: return null
        if (text.isBlank()) return null
        Regex("""(\d+(?:\.\d+)?)\s*[x×*]\s*(\d+(?:\.\d+)?)\s*(mg|kg|g)\b""")
            .find(text)
            ?.let { match ->
                val count = match.groupValues[1].toDoubleOrNull() ?: return@let
                val each = match.groupValues[2].toDoubleOrNull() ?: return@let
                return massGrams(each, match.groupValues[3])?.times(count)?.takeIf { it > 0.0 }
            }
        val match = Regex("""(\d+(?:\.\d+)?)\s*(mg|kg|g)\b""").find(text) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        return massGrams(value, match.groupValues[2])?.takeIf { it > 0.0 }
    }

    private fun massGrams(value: Double, unit: String?): Double? =
        when (unit?.trim()?.lowercase(Locale.ROOT)) {
            null, "", "g", "gram", "grams" -> value
            "mg" -> value / 1000.0
            "kg" -> value * 1000.0
            else -> null
        }

    private fun formatGrams(value: Double): String = nf1(value) + " g"

    /** The named HTML entities that actually occur in OFF's free-text fields. */
    private val NAMED_HTML_ENTITIES = mapOf(
        "quot" to "\"",
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "apos" to "'",
        "nbsp" to "\u00A0",
    )

    private const val MAX_ENTITY_BODY = 16

    private fun numericEntity(body: String): String? {
        val hex = body.length > 1 && (body[1] == 'x' || body[1] == 'X')
        val digits = body.substring(if (hex) 2 else 1)
        if (digits.isEmpty()) return null
        val valid = if (hex) {
            digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        } else {
            digits.all { it in '0'..'9' }
        }
        if (!valid) return null
        val code = digits.toLongOrNull(if (hex) 16 else 10)?.toInt() ?: return null
        if (code <= 0 || code > 0x10FFFF || code in 0xD800..0xDFFF) return null
        return String(Character.toChars(code))
    }

    /** One left-to-right pass, exactly as OFF stores the text; see BarcodeLookup history. */
    internal fun unescapeHtmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val end = raw.indexOf(';', startIndex = i + 1)
            val decoded = if (end < 0 || end - i > MAX_ENTITY_BODY) {
                null
            } else {
                val body = raw.substring(i + 1, end)
                if (body.startsWith("#")) numericEntity(body) else NAMED_HTML_ENTITIES[body]
            }
            if (decoded == null) {
                out.append(c)
                i++
            } else {
                out.append(decoded)
                i = end + 1
            }
        }
        return out.toString()
    }
}

