package app.frank.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.frank.personas.Persona

@Dao
interface PersonaDao {
    @Query("SELECT * FROM personas")
    suspend fun all(): List<Persona>

    @Upsert
    suspend fun upsertAll(personas: List<Persona>)

    @Query("DELETE FROM personas")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(personas: List<Persona>) {
        deleteAll()
        upsertAll(personas)
    }
}
