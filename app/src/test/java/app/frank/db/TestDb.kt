package app.frank.db

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File

object TestDb {
    private val byDir = mutableMapOf<String, AppDatabase>()

    fun inMemory(): AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().build()

    fun file(dir: File, name: String = DatabaseFactory.DB_NAME): AppDatabase =
        DatabaseFactory.build(ApplicationProvider.getApplicationContext(), File(dir, name))

    fun forDir(dir: File): AppDatabase = synchronized(byDir) {
        byDir.getOrPut(dir.canonicalPath) { file(dir) }
    }

    fun forget(dir: File) {
        synchronized(byDir) { byDir.remove(dir.canonicalPath) }
    }
}

fun AppDatabase.closeAndReopen(file: File): AppDatabase {
    val dir = file.parentFile ?: File(".")
    close()
    TestDb.forget(dir)
    return TestDb.forDir(dir)
}
