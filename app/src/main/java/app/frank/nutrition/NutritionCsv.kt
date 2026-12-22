package app.frank.nutrition

import java.text.Normalizer
import java.util.Locale


private val BLANK_TOKENS = setOf("", "-", "--", "n/a", "na", "null", "none")

private val CANDIDATE_DELIMITERS = charArrayOf(',', ';', '\t', '|')

const val KJ_PER_KCAL = 4.184

private const val KJ_MEDIAN_THRESHOLD = 2500.0

private val KJ_HEADER_RE = Regex("""(?:^|_)(kj|kjs|kilojoule|kilojoules|joule|joules)(?:_|$)""")
private val THOUSANDS_RE = Regex(""",\d{3}(\D|$)""")
private val THOUSANDS_WHOLE_RE = Regex("""^\d{1,3}(,\d{3})+$""")
private val COMMA_DECIMAL_RE = Regex("""^-?\d+,\d+$""")
private val DOT_DECIMAL_RE = Regex("""^-?\d+\.\d+$""")
private val TIME_RE =
    Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([ap])?\.?m?\.?$""", RegexOption.IGNORE_CASE)
private val DATE_CELL_RE = Regex("""^(\d{1,4})[/.-](\d{1,2})[/.-](\d{1,4})$""")
private val TRAILING_TIME_RE =
    Regex("""[T ]\s*\d{1,2}:\d{2}(?::\d{2})?(?:\.\d+)?\s*[ap]?\.?m?\.?$""", RegexOption.IGNORE_CASE)
private val TRAILING_TIME_CAPTURE_RE =
    Regex("""(\d{1,2}:\d{2}(?::\d{2})?(?:\.\d+)?\s*[ap]?\.?m?\.?)$""", RegexOption.IGNORE_CASE)

internal const val COL_LOGGED_AT = "logged_at"
internal const val COL_TIME = "time"
internal const val COL_DESCRIPTION = "description"
internal const val COL_MEAL_TYPE = "meal_type"
internal const val COL_CALORIES = "calories"
internal const val COL_PROTEIN_G = "protein_g"
internal const val COL_CARBS_G = "carbs_g"
internal const val COL_FAT_G = "fat_g"
internal const val COL_FIBER_G = "fiber_g"
internal const val COL_SUGAR_G = "sugar_g"
internal const val COL_CAFFEINE_MG = "caffeine_mg"
internal const val COL_SODIUM_MG = "sodium_mg"
internal const val COL_NOTES = "notes"
internal const val COL_DELETED = "deleted"
internal const val COL_SOURCE_ID = "source_id"
internal const val COL_TIMEZONE = "timezone"

val HEADER_ALIASES: Map<String, String> = mapOf(
    "date" to COL_LOGGED_AT,
    "day" to COL_LOGGED_AT,
    "logged_at" to COL_LOGGED_AT,
    "datum" to COL_LOGGED_AT,
    "timestamp" to COL_LOGGED_AT,
    "time" to COL_TIME,
    "uhrzeit" to COL_TIME,
    "food_name" to COL_DESCRIPTION,
    "description" to COL_DESCRIPTION,
    "name" to COL_DESCRIPTION,
    "food" to COL_DESCRIPTION,
    "item" to COL_DESCRIPTION,
    "lebensmittel" to COL_DESCRIPTION,
    "meal" to COL_MEAL_TYPE,
    "meal_type" to COL_MEAL_TYPE,
    "type" to COL_MEAL_TYPE,
    "group" to COL_MEAL_TYPE,
    "mahlzeit" to COL_MEAL_TYPE,
    "calories" to COL_CALORIES,
    "energy_kcal" to COL_CALORIES,
    "energy" to COL_CALORIES,
    "kcal" to COL_CALORIES,
    "calories_kcal" to COL_CALORIES,
    "kalorien" to COL_CALORIES,
    "energy_kj" to COL_CALORIES,
    "calories_kj" to COL_CALORIES,
    "kilojoules" to COL_CALORIES,
    "kilojoule" to COL_CALORIES,
    "kj" to COL_CALORIES,
    "protein_g" to COL_PROTEIN_G,
    "protein" to COL_PROTEIN_G,
    "eiweiss" to COL_PROTEIN_G,
    "carbs_g" to COL_CARBS_G,
    "carbohydrates_g" to COL_CARBS_G,
    "carbs" to COL_CARBS_G,
    "carbohydrates" to COL_CARBS_G,
    "net_carbs_g" to COL_CARBS_G,
    "kohlenhydrate" to COL_CARBS_G,
    "fat_g" to COL_FAT_G,
    "fat" to COL_FAT_G,
    "total_fat" to COL_FAT_G,
    "fett" to COL_FAT_G,
    "fiber_g" to COL_FIBER_G,
    "fiber" to COL_FIBER_G,
    "fibre_g" to COL_FIBER_G,
    "fibre" to COL_FIBER_G,
    "dietary_fiber" to COL_FIBER_G,
    "dietary_fibre" to COL_FIBER_G,
    "total_fiber" to COL_FIBER_G,
    "total_fibre" to COL_FIBER_G,
    "ballaststoffe" to COL_FIBER_G,
    "ballaststoffe_g" to COL_FIBER_G,
    "fibra" to COL_FIBER_G,
    "fibres" to COL_FIBER_G,
    "sugar_g" to COL_SUGAR_G,
    "sugar" to COL_SUGAR_G,
    "sugars_g" to COL_SUGAR_G,
    "sugars" to COL_SUGAR_G,
    "total_sugar" to COL_SUGAR_G,
    "total_sugars" to COL_SUGAR_G,
    "total_sugars_g" to COL_SUGAR_G,
    "zucker" to COL_SUGAR_G,
    "zucker_g" to COL_SUGAR_G,
    "azucar" to COL_SUGAR_G,
    "azucares" to COL_SUGAR_G,
    "sucres" to COL_SUGAR_G,
    "zuccheri" to COL_SUGAR_G,
    "suikers" to COL_SUGAR_G,
    "caffeine_mg" to COL_CAFFEINE_MG,
    "caffeine" to COL_CAFFEINE_MG,
    "koffein" to COL_CAFFEINE_MG,
    "koffein_mg" to COL_CAFFEINE_MG,
    "cafeina" to COL_CAFFEINE_MG,
    "cafeina_mg" to COL_CAFFEINE_MG,
    "caffeina" to COL_CAFFEINE_MG,
    "caffeina_mg" to COL_CAFFEINE_MG,
    "cafeine" to COL_CAFFEINE_MG,
    "cafeine_mg" to COL_CAFFEINE_MG,
    "sodium_mg" to COL_SODIUM_MG,
    "sodium" to COL_SODIUM_MG,
    "natrium" to COL_SODIUM_MG,
    "natrium_mg" to COL_SODIUM_MG,
    "sodio" to COL_SODIUM_MG,
    "sodio_mg" to COL_SODIUM_MG,
    "natrij" to COL_SODIUM_MG,
    "note" to COL_NOTES,
    "notes" to COL_NOTES,
    "comment" to COL_NOTES,
    "kommentar" to COL_NOTES,
    "deleted" to COL_DELETED,
    "id" to COL_SOURCE_ID,
    "timezone" to COL_TIMEZONE,
)

private fun stripBom(text: String): String =
    if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text

fun detectDelimiter(headerLine: String): Char {
    var best = ','
    var bestCount = 0
    for (d in CANDIDATE_DELIMITERS) {
        val count = countOutsideQuotes(headerLine, d)
        if (count > bestCount) {
            bestCount = count
            best = d
        }
    }
    return best
}

private fun countOutsideQuotes(line: String, delimiter: Char): Int {
    var inQuotes = false
    var count = 0
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        if (ch == '"') {
            if (inQuotes && i + 1 < line.length && line[i + 1] == '"') i++
            else inQuotes = !inQuotes
        } else if (ch == delimiter && !inQuotes) {
            count++
        }
        i++
    }
    return count
}

internal fun parseCsvWithDelimiter(text: String): Pair<List<List<String>>, Char> {
    val cleaned = stripBom(text)
    if (cleaned.isEmpty()) return emptyList<List<String>>() to ','
    val headerLine = firstNonBlankLine(cleaned) ?: return emptyList<List<String>>() to ','
    val delimiter = detectDelimiter(headerLine)
    return tokenize(cleaned, delimiter) to delimiter
}

private fun firstNonBlankLine(text: String): String? {
    val sb = StringBuilder()
    var i = 0
    while (i < text.length) {
        when (val ch = text[i]) {
            '\n' -> {
                val line = sb.toString()
                if (line.isNotBlank()) return line
                sb.setLength(0)
            }

            '\r' -> {
                val line = sb.toString()
                if (line.isNotBlank()) return line
                sb.setLength(0)
                if (i + 1 < text.length && text[i + 1] == '\n') i++
            }

            else -> sb.append(ch)
        }
        i++
    }
    return sb.toString().takeIf { it.isNotBlank() }
}

private fun tokenize(text: String, delimiter: Char): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var fields = mutableListOf<String>()
    val field = StringBuilder()
    var inQuotes = false
    var sawAnyChar = false

    fun endField() {
        fields.add(field.toString())
        field.setLength(0)
    }

    fun endRow() {
        endField()
        rows.add(fields)
        fields = mutableListOf()
        sawAnyChar = false
    }

    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (inQuotes) {
            if (ch == '"') {
                if (i + 1 < text.length && text[i + 1] == '"') {
                    field.append('"')
                    i++
                } else {
                    inQuotes = false
                }
            } else {
                field.append(ch)
            }
            i++
            continue
        }
        when {
            ch == '"' && field.isEmpty() -> {
                inQuotes = true
                sawAnyChar = true
            }

            ch == delimiter -> {
                endField()
                sawAnyChar = true
            }

            ch == '\r' -> {
                if (i + 1 < text.length && text[i + 1] == '\n') i++
                endRow()
            }

            ch == '\n' -> endRow()
            else -> {
                field.append(ch)
                sawAnyChar = true
            }
        }
        i++
    }
    if (field.isNotEmpty() || fields.isNotEmpty() || sawAnyChar) endRow()
    return rows
}

internal fun isBlankRow(fields: List<String>): Boolean = fields.all { it.isBlank() }

fun sniffDecimal(values: List<String>): Char {
    var commaDecimals = 0
    var dotDecimals = 0
    for (cell in values) {
        val v = cell.trim()
        if (COMMA_DECIMAL_RE.matches(v)) commaDecimals++
        else if (DOT_DECIMAL_RE.matches(v)) dotDecimals++
    }
    return if (commaDecimals > dotDecimals) ',' else '.'
}

fun parseNumber(token: String?, decimal: Char = '.'): Double? {
    if (token == null) return null
    val trimmed = token.trim()
    if (BLANK_TOKENS.contains(trimmed.lowercase())) return null
    var v = trimmed.filter { it in "0123456789,.-+eE" }
    if (v.isEmpty() || v == "-" || v == "+") return null
    v = if (decimal == ',') {
        v.replace(".", "").replace(",", ".")
    } else if (THOUSANDS_RE.containsMatchIn(v) || THOUSANDS_WHOLE_RE.matches(v)) {
        v.replace(",", "")
    } else {
        v.replace(",", ".")
    }
    val n = v.toDoubleOrNull() ?: return null
    return if (n.isFinite()) n else null
}

fun normalizeHeader(name: String): String {
    var s = name.trim().lowercase()
    s = s.replace("µ", "u").replace("μ", "u")
    s = Normalizer.normalize(s, Normalizer.Form.NFD)
    s = s.replace(Regex("[\\u0300-\\u036f]"), "")
    s = s.replace("ß", "ss")
    s = s.replace(Regex("\\(([^)]*)\\)"), " $1 ")
    s = s.replace(Regex("[^a-z0-9]+"), " ")
    s = s.trim()
    s = s.replace(Regex("\\s+"), "_")
    return s
}

private data class DateCell(
    val year: Int,
    val first: Int,
    val second: Int,
    val yearFirst: Boolean,
    val twoDigitYear: Boolean,
)

private fun expandTwoDigitYear(yy: Int): Int = if (yy <= 68) 2000 + yy else 1900 + yy

private fun splitDateCell(raw: String?): DateCell? {
    if (raw == null) return null
    var text = raw.trim()
    if (text.isEmpty() || text == "-" || text == "--" || text.equals("n/a", ignoreCase = true) ||
        text.equals("na", ignoreCase = true) || text.equals("null", ignoreCase = true) ||
        text.equals("none", ignoreCase = true)
    ) return null
    text = TRAILING_TIME_RE.replace(text, "").trim()
    val m = DATE_CELL_RE.matchEntire(text) ?: return null
    val a = m.groupValues[1]
    val b = m.groupValues[2]
    val c = m.groupValues[3]
    return when {
        a.length == 4 -> DateCell(
            a.toInt(),
            b.toInt(),
            c.toInt(),
            yearFirst = true,
            twoDigitYear = false
        )

        c.length == 4 -> DateCell(
            c.toInt(),
            a.toInt(),
            b.toInt(),
            yearFirst = false,
            twoDigitYear = false
        )

        else -> DateCell(
            expandTwoDigitYear(c.toInt()),
            a.toInt(),
            b.toInt(),
            yearFirst = false,
            twoDigitYear = true
        )
    }
}

fun parseDateColumn(values: List<String>): String? {
    var iso = 0
    var dmy = 0
    var mdy = 0
    var either = 0
    for (v in values) {
        val p = splitDateCell(v) ?: continue
        when {
            p.yearFirst -> iso++
            p.first > 12 && p.second > 12 -> Unit
            p.first > 12 -> dmy++
            p.second > 12 -> mdy++
            else -> either++
        }
    }
    val nonIso = dmy + mdy + either
    if (iso == 0 && nonIso == 0) return null
    if (nonIso == 0) return "iso"
    val dayVsMonth = if (dmy > mdy) "dmy" else if (mdy > dmy) "mdy" else "dmy"
    if (iso > 0) return if (iso >= nonIso) "iso" else dayVsMonth
    return if (dmy == 0 && mdy == 0) "dmy" else dayVsMonth
}

fun parseDateToken(token: String, format: String): String? {
    val p = splitDateCell(token) ?: return null
    val year: Int
    val month: Int
    val day: Int
    when {
        p.yearFirst -> {
            year = p.year; month = p.first; day = p.second
        }

        format == "iso" -> return null
        format == "dmy" -> {
            year = p.year; day = p.first; month = p.second
        }

        else -> {
            year = p.year; month = p.first; day = p.second
        }
    }
    if (!isRealCalendarDate(year, month, day)) return null
    return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day)
}

fun parseTimeToken(token: String): Pair<Int, Int>? {
    val text = token.trim()
    if (text.isEmpty()) return null
    val m = TIME_RE.matchEntire(text) ?: return null
    var hour = m.groupValues[1].toInt()
    val minute = m.groupValues[2].toInt()
    val second = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()
    val meridiem = m.groupValues[4].lowercase().takeIf { it.isNotEmpty() }
    if (minute > 59) return null
    if (second != null && second > 59) return null
    if (meridiem != null) {
        if (hour !in 1..12) return null
        hour = if (meridiem == "a") {
            if (hour == 12) 0 else hour
        } else {
            if (hour == 12) 12 else hour + 12
        }
    } else if (hour > 23) {
        return null
    }
    return Pair(hour, minute)
}

internal fun trailingTimeOf(token: String): Pair<Int, Int>? {
    val m = TRAILING_TIME_CAPTURE_RE.find(token.trim()) ?: return null
    return parseTimeToken(m.groupValues[1])
}

fun medianKcalHint(values: List<Double>): Boolean {
    val usable = values.filter { it.isFinite() && it > 0 }.sorted()
    return usable.isNotEmpty() && usable[usable.size / 2] > KJ_MEDIAN_THRESHOLD
}

internal fun headerSuggestsKj(header: String?): Boolean {
    return header != null && KJ_HEADER_RE.containsMatchIn(normalizeHeader(header))
}

/** [isKj] overrides the header hint: the importer also sniffs kJ from the median magnitude. */
fun toKcal(value: Double, header: String?, isKj: Boolean = headerSuggestsKj(header)): Int {
    val kcal = if (isKj) value / KJ_PER_KCAL else value
    return toStoredInteger(kcal)
}
