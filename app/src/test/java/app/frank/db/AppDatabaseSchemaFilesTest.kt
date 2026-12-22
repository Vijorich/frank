package app.frank.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/**
 * Pins the exported schemas themselves.
 *
 * Every released version needs its export: migration tests rebuild old databases
 * from it, and Room rewrites the *current* version's export on every build. An
 * entity change made without a version bump therefore silently rewrites the current
 * export instead of adding the next one.
 *
 * [releasedHashes] freezes every schema below [AppDatabase.VERSION]. Once a version
 * has shipped, rewriting its export fails here with the fix spelled out: add a
 * migration and bump the version. When a version becomes released (VERSION moves past
 * it), add its hash in the same commit, taken from the released tag, not from the
 * working tree. Hashes are over LF-normalized text so a CRLF checkout and a Linux CI
 * checkout agree.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppDatabaseSchemaFilesTest {

    private val dir = File("schemas/app.frank.db.AppDatabase")

    @Test
    fun `every released version has an exported schema`() {
        for (version in 1..AppDatabase.VERSION) {
            assertTrue(
                "missing schema export for version $version",
                File(dir, "$version.json").isFile,
            )
        }
    }

    @Test
    fun `a released schema is never rewritten`() {
        for (version in 1 until AppDatabase.VERSION) {
            val expected = releasedHashes[version]
            assertNotNull(
                "pin schemas/$version.json's hash before bumping VERSION past it",
                expected,
            )
            assertEquals(
                "schemas/$version.json changed after release: a released schema is " +
                    "immutable, so add a Migration and bump AppDatabase.VERSION instead",
                expected,
                sha256(File(dir, "$version.json")),
            )
        }
    }

    @Test
    fun `each export declares its own version and installs its own identity hash`() {
        for (version in 1..AppDatabase.VERSION) {
            val database = JSONObject(File(dir, "$version.json").readText())
                .getJSONObject("database")
            assertEquals(
                "$version.json must declare version $version",
                version,
                database.getInt("version"),
            )
            val hash = database.getString("identityHash")
            assertTrue("$version.json has a blank identity hash", hash.isNotBlank())
            // The setup queries install the hash Room compares at open; an export whose
            // two halves disagree builds old databases Room then rejects as a different
            // schema, which no migration test can tell from a real mismatch.
            assertTrue(
                "$version.json setupQueries do not install its identity hash",
                database.getJSONArray("setupQueries").toString().contains(hash),
            )
        }
    }

    private fun sha256(file: File): String {
        val normalized = file.readText().replace("\r\n", "\n")
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        /** sha256 of the LF-normalized export, per released version below VERSION. */
        val releasedHashes = emptyMap<Int, String>()
    }
}
