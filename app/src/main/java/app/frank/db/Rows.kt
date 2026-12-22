package app.frank.db

import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import app.frank.chat.ChatSession
import app.frank.chat.StoredMessage
import app.frank.health.HealthProfile
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings

@Entity(tableName = "nutrition_goals", primaryKeys = ["id"])
data class GoalsRow(
    val id: Int = 0,
    @Embedded val goals: NutritionGoals,
)

@Entity(tableName = "nutrition_settings", primaryKeys = ["id"])
data class SettingsRow(
    val id: Int = 0,
    @Embedded val settings: NutritionSettings,
)

@Entity(tableName = "health_profile", primaryKeys = ["id"])
data class ProfileRow(
    val id: Int = 0,
    @Embedded val profile: HealthProfile,
)

@Entity(
    tableName = "chat_messages",
    primaryKeys = ["chatId", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = ChatSession::class,
            parentColumns = ["id"],
            childColumns = ["chatId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ChatMessageRow(
    val chatId: String,
    val seq: Long,
    @Embedded val message: StoredMessage,
)
