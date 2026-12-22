package app.frank.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface HealthDao {
    @Query("SELECT * FROM health_profile WHERE id = 0")
    suspend fun profileRow(): ProfileRow?

    @Upsert
    suspend fun upsertProfileRow(row: ProfileRow)

    @Query("DELETE FROM health_profile")
    suspend fun deleteProfileRow()
}
