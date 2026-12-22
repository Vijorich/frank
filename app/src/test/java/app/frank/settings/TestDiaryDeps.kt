package app.frank.settings

import app.frank.backup.PersonalizationResetter
import app.frank.chat.ChatStore
import app.frank.chat.testChatRuntime
import app.frank.chatvm.ChatRunManager
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.io.File

/**
 * A real [DiaryDataScreenDeps] over in-memory stores and no-op destructive seams:
 * a test that renders the diary settings or the danger zone wires every field, so
 * a dropped dependency is a compile error instead of a silently missing action.
 */
internal fun testDiaryDataDeps(
    chatStore: ChatStore = TestStores.chat(
        TestDb.inMemory(),
        File(System.getProperty("java.io.tmpdir"), "diary-deps-${System.nanoTime()}")
            .apply { mkdirs() },
    ),
    nutritionRepo: NutritionRepository =
        TestRepos.nutrition(),
    clearBackupSecrets: () -> Unit = {},
    // Lazy like production's graph binding: a test that only renders the screen
    // never pays for the whole runtime.
    runManager: ChatRunManager = ChatRunManager(
        chatStore,
        lazy { testChatRuntime() },
        CoroutineScope(Dispatchers.Unconfined + Job()),
    ),
    resetApp: suspend (Boolean) -> Unit = {},
    personalizationResetter: PersonalizationResetter? = null,
): DiaryDataScreenDeps = DiaryDataScreenDeps(
    chatStore = chatStore,
    nutritionRepo = nutritionRepo,
    clearBackupSecrets = clearBackupSecrets,
    runManager = runManager,
    resetApp = resetApp,
    resetPersonalization = { personalizationResetter?.reset() },
    retryPersonalization = { personalizationResetter?.retry() },
    personalizationResetFailed =
        personalizationResetter?.resetFailed ?: MutableStateFlow(false),
    personalizationWriteFailed =
        personalizationResetter?.writeFailed ?: flowOf(false),
)
