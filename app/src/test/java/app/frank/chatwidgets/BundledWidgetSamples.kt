package app.frank.chatwidgets

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Payload samples shared by the bundled-widget suites. Each is the busiest
 * shipped state of one card so a renderer test reads like the card it pins.
 */

internal val SUMMARY_JSON = """
    {
      "start_date": "2026-07-10",
      "end_date": "2026-07-11",
      "logged_days": 2,
      "days_in_range": 2,
      "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
      "averages": {"calories": 2000, "protein_g": 150, "carbs_g": 200, "fat_g": 60, "fiber_g": 25, "sugar_g": 40, "caffeine_mg": 200, "water_ml": 2100},
      "days": [
        {"date": "2026-07-10", "calories": 1800},
        {"date": "2026-07-11", "calories": 2200}
      ]
    }
""".trimIndent()

internal val SINGLE_DAY_SUMMARY_JSON = """
    {
      "start_date": "2026-07-11",
      "end_date": "2026-07-11",
      "logged_days": 1,
      "days_in_range": 1,
      "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
      "averages": {"calories": 2200, "protein_g": 160, "carbs_g": 210, "fat_g": 65, "fiber_g": 26, "sugar_g": 42, "caffeine_mg": 220, "water_ml": 2200},
      "days": [
        {"date": "2026-07-11", "calories": 2200}
      ]
    }
""".trimIndent()

internal val EMPTY_SUMMARY_JSON = """
    {
      "start_date": "2026-07-01",
      "end_date": "2026-07-07",
      "logged_days": 0,
      "days_in_range": 7,
      "goals": null,
      "averages": {"calories": 0, "protein_g": 0, "carbs_g": 0, "fat_g": 0, "fiber_g": 0, "sugar_g": 0, "caffeine_mg": null, "water_ml": 0},
      "days": []
    }
""".trimIndent()

internal val GOAL_PROGRESS_JSON = """
    {
      "date": "2026-07-10",
      "meal_count": 5,
      "water_entries": 6,
      "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
      "totals": {"calories": 1980, "protein_g": 148, "carbs_g": 231, "fat_g": 74, "fiber_g": 24.6, "sugar_g": 61.3, "caffeine_mg": 470, "water_ml": 2100},
      "weight": {"current": 78.4, "target": 75, "unit": "kg", "logged_on": "2026-07-09"}
    }
""".trimIndent()

internal val GOAL_PROGRESS_NO_WEIGHT_JSON = """
    {
      "date": "2026-07-10",
      "meal_count": 1,
      "water_entries": 1,
      "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
      "totals": {"calories": 500, "protein_g": 30, "carbs_g": 60, "fat_g": 20, "fiber_g": 4, "sugar_g": 2, "caffeine_mg": 100, "water_ml": 500},
      "weight": {"current": null, "target": 75, "unit": "kg", "logged_on": null}
    }
""".trimIndent()

internal val GOAL_PROGRESS_NO_TARGET_JSON = """
    {
      "date": "2026-07-10",
      "meal_count": 1,
      "water_entries": 1,
      "goals": null,
      "totals": {"calories": 500, "protein_g": 30, "carbs_g": 60, "fat_g": 20, "fiber_g": 4, "sugar_g": 2, "caffeine_mg": null, "water_ml": 500},
      "weight": {"current": 78.4, "target": null, "unit": "kg", "logged_on": "2026-07-09"}
    }
""".trimIndent()

internal val GOAL_PROGRESS_EMPTY_JSON = """
    {
      "date": "2026-07-10",
      "meal_count": 0,
      "water_entries": 0,
      "goals": null,
      "totals": {"calories": 0, "protein_g": 0, "carbs_g": 0, "fat_g": 0, "fiber_g": 0, "sugar_g": 0, "caffeine_mg": null, "water_ml": 0},
      "weight": null
    }
""".trimIndent()

internal val MEAL_LOGGED_JSON = """
    {
      "action": "logged",
      "date": "2026-07-11",
      "logged_meal": {"description": "Grilled chicken salad", "meal_type": "lunch", "calories": 520}
    }
""".trimIndent()

internal val MEAL_LOGGED_NO_GOALS_JSON = """
    {
      "action": "logged",
      "date": "2026-07-11",
      "logged_meal": {"description": "Grilled chicken salad", "meal_type": "lunch", "calories": 520}
    }
""".trimIndent()

internal val MEALS_LOGGED_BATCH_JSON = """
    {
      "action": "logged",
      "date": "2026-07-11",
      "logged_count": 6,
      "added_kcal": 1850
    }
""".trimIndent()

internal val MEALS_LOGGED_SINGLE_COUNT_JSON = """
    {
      "action": "logged",
      "date": "2026-07-11",
      "logged_count": 1,
      "logged_meal": {"description": "Grilled chicken salad", "meal_type": "lunch", "calories": 520}
    }
""".trimIndent()

internal val NUTRITION_HERO_JSON = """
    {
      "date": "2026-07-11",
      "meal_count": 3,
      "water_entries": 2,
      "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
      "totals": {"calories": 1600, "protein_g": 148, "carbs_g": 175, "fat_g": 58, "fiber_g": 21.8, "sugar_g": 38.4, "caffeine_mg": 165, "water_ml": 2100}
    }
""".trimIndent()

internal val NUTRITION_HERO_EMPTY_JSON = """
    {
      "date": "2026-07-10",
      "meal_count": 0,
      "water_entries": 0,
      "goals": null,
      "totals": {"calories": 0, "protein_g": 0, "carbs_g": 0, "fat_g": 0, "fiber_g": 0, "sugar_g": 0, "caffeine_mg": null, "water_ml": 0}
    }
""".trimIndent()

internal val WEIGHT_TRENDS_JSON = """
    {
      "end_date": "2026-07-11",
      "unit": "kg",
      "target": 75,
      "default_range": 30,
      "days": [
        {"date": "2026-06-30", "weight": 80.0},
        {"date": "2026-07-05", "weight": 78.9},
        {"date": "2026-07-11", "weight": 78.5}
      ]
    }
""".trimIndent()

internal val WEIGHT_TRENDS_EMPTY_RANGE_JSON = """
    {
      "end_date": "2026-07-11",
      "unit": "kg",
      "target": 75,
      "default_range": 30,
      "days": [
        {"date": "2026-05-01", "weight": 80.0}
      ]
    }
""".trimIndent()

internal fun trendsJson(defaultRange: Int, loggedDays: Int = 14): String = buildJsonObject {
    val start = java.time.LocalDate.of(2026, 6, 12)
    put("end_date", "2026-07-11")
    put("default_range", defaultRange)
    putJsonObject("goals") {
        put("calories", 2200); put("protein_g", 160); put("carbs_g", 220); put("fat_g", 70)
        put("fiber_g", 30); put("sugar_g", 45); put("caffeine_mg", 400)
        put("water_ml", 2500)
    }
    putJsonArray("days") {
        for (i in 0 until 30) {
            val logged = i >= 30 - loggedDays
            add(buildJsonObject {
                put("date", start.plusDays(i.toLong()).toString())
                put("calories", if (logged) 2000.0 else null)
                put("protein_g", if (logged) 150.0 else null)
                put("carbs_g", if (logged) 200.0 else null)
                put("fat_g", if (logged) 60.0 else null)
                put("fiber_g", if (logged) 25.0 else null)
                put("sugar_g", if (logged) 40.0 else null)
                put("caffeine_mg", if (logged) 180.0 else null)
                put("water_ml", if (logged) 2000 else 0)
            })
        }
    }
}.toString()
