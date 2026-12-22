package app.frank.db

import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.frank.chat.ChatSession
import app.frank.household.MenuPlanSlot
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.ShoppingItem
import app.frank.nutrition.Meal
import app.frank.nutrition.MealItem
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MemoryEntry
import app.frank.nutrition.WaterEntry
import app.frank.personas.Persona


/**
 * Schema policy. The first public release (0.0.1) ships schema [VERSION] = 1.
 * Every post-release entity change bumps [VERSION], adds its [Migration] to
 * [MIGRATIONS], which [DatabaseFactory.build] registers, and commits the newly
 * exported schema. A bumped version without a covering migration must fail the
 * `AppDatabaseMigrationsTest` chain check, not the user's startup.
 */
@Database(
    entities = [
        Meal::class,
        MealItem::class,
        WaterEntry::class,
        MeasurementEntry::class,
        GoalsRow::class,
        SettingsRow::class,
        MemoryEntry::class,
        Product::class,
        ShoppingItem::class,
        Recipe::class,
        MenuPlanSlot::class,
        ChatSession::class,
        ChatMessageRow::class,
        ProfileRow::class,
        Persona::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
@ColumnTypeConverters(AppConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun nutritionDao(): NutritionDao
    abstract fun householdDao(): HouseholdDao
    abstract fun chatDao(): ChatDao
    abstract fun healthDao(): HealthDao
    abstract fun personaDao(): PersonaDao

    companion object {
        /** First public release schema (0.0.1). The pre-reset development
         *  migrations (1..8) were dropped with the history reset; bump this and
         *  add the first released migration only when a post-0.0.1 entity change
         *  ships. */
        const val VERSION = 1

        /** Migrations from every released schema to the next, chained
         *  1 -> VERSION. Empty for the first public release. */
        val MIGRATIONS: Array<Migration> = emptyArray()
    }
}
