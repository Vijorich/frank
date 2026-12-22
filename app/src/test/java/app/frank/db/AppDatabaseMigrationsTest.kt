package app.frank.db

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The migration chain must be gap-free from 1 to [AppDatabase.VERSION]: a version
 * bump without a covering migration would otherwise surface as a startup crash
 * (`DatabaseFactory.open` rethrows) instead of a red test. The test fails when a
 * migration is missing or out of order.
 */
class AppDatabaseMigrationsTest {

    @Test
    fun `migrations chain from 1 to VERSION without gaps`() {
        var expected = 1
        for (migration in AppDatabase.MIGRATIONS) {
            assertEquals(
                "migration must start where the previous one ended ($expected)",
                expected,
                migration.startVersion
            )
            assertEquals(
                "migration must step forward from ${migration.startVersion}",
                migration.startVersion + 1,
                migration.endVersion
            )
            expected = migration.endVersion
        }
        assertEquals(
            "MIGRATIONS must cover every step up to VERSION; a bumped VERSION without its migration fails here",
            AppDatabase.VERSION,
            expected
        )
    }
}
