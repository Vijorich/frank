package app.frank.progressphotos

import app.frank.writeSynced
import java.io.File
import java.util.UUID

/** Upper bound on photos attached to one weight entry (multi-pick stays bounded). */
const val MAX_PHOTOS_PER_WEIGHT = 10

/** File-backed progress-photo storage: one JPEG per file under [dir], the file
 *  name carrying the capture timestamp ("<epochMillis>-<rand>.jpg") and the id
 *  being the file name. Weight entries reference the ids via their `photoIds`;
 *  photos are included in the encrypted full export. */
class ProgressPhotoStore(private val dir: File) {

    data class ProgressPhoto(val id: String, val file: File, val takenAtEpochMs: Long)

    fun list(): List<ProgressPhoto> {
        // A process death between the tmp write and the rename leaves *.tmp
        // files behind; sweep them here (the only guaranteed-visited path)
        // rather than letting them accumulate forever.
        dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }
            ?.forEach { it.delete() }
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            .orEmpty()
            .mapNotNull { f ->
                val stamp = f.name.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
                ProgressPhoto(f.name, f, stamp)
            }
            .sortedByDescending { it.takenAtEpochMs }
    }

    /** Persists already-normalized JPEG [bytes] (EXIF-applied, downscaled — see
     *  `ImageEncoder`) with a temp file + atomic rename so a crash never leaves
     *  a half-written JPEG the list would pick up. Null when the write produced
     *  nothing or the rename failed. */
    fun add(jpegBytes: ByteArray, nowEpochMs: Long = System.currentTimeMillis()): ProgressPhoto? {
        val id = nowEpochMs.toString() + "-" + UUID.randomUUID().toString().take(8) + ".jpg"
        val tmp = File(dir, "$id.tmp")
        val target = File(dir, id)
        return try {
            if (!dir.isDirectory) dir.mkdirs()
            tmp.writeSynced(jpegBytes)
            if (tmp.length() <= 0L || !tmp.renameTo(target)) null
            else ProgressPhoto(id, target, nowEpochMs)
        } catch (e: Exception) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            null
        } finally {
            tmp.delete()
        }
    }

    fun delete(id: String): Boolean {
        // The id is a file name; refuse anything that could walk out of the dir.
        if (!safeId(id)) return false
        val file = File(dir, id)
        return file.isFile && file.delete()
    }

    /** True once the one-time legacy-photo adoption has run for this corpus. */
    fun legacyAdoptionDone(): Boolean = File(dir, LEGACY_ADOPTION_MARKER).isFile

    /** Records the one-time adoption so legacy files are not re-attached later. */
    fun markLegacyAdoptionDone(): Boolean = runCatching {
        if (!dir.isDirectory) dir.mkdirs()
        File(dir, LEGACY_ADOPTION_MARKER).createNewFile() || legacyAdoptionDone()
    }.getOrDefault(false)

    /**
     * Replaces the whole corpus with [files] (id -> staged file). The copy lands in a
     * sibling directory first and is swapped in, so a failed restore leaves the
     * existing photos untouched. An empty map clears the corpus, matching the
     * "backup is the whole truth" restore contract.
     *
     * The swap is not crash-safe on its own: it parks the live corpus in
     * `<dir>.old` and promotes `<dir>.new`. [app.frank.backup.BackupRestorer] writes
     * the shared restore marker before calling this and resolves an interrupted swap
     * at the next launch (see `finishInterruptedRestore`), which is why the sibling
     * suffixes are shared constants.
     */
    fun replaceAll(files: Map<String, File>): Boolean {
        val parent = dir.parentFile ?: return false
        val staging = File(parent, dir.name + STAGING_SUFFIX)
        val old = File(parent, dir.name + OLD_SUFFIX)
        staging.deleteRecursively()
        if (!staging.mkdirs()) return false
        var failed = 0
        for ((id, src) in files) {
            if (!safeId(id)) {
                failed++
                continue
            }
            val out = File(staging, id)
            runCatching { src.copyTo(out, overwrite = true) }
                .onFailure { failed++ }
        }
        if (failed > 0) {
            staging.deleteRecursively()
            return false
        }
        old.deleteRecursively()
        val hadExisting = dir.exists()
        if (hadExisting && !dir.renameTo(old)) {
            staging.deleteRecursively()
            return false
        }
        if (!staging.renameTo(dir)) {
            if (hadExisting) old.renameTo(dir)
            staging.deleteRecursively()
            return false
        }
        old.deleteRecursively()
        return true
    }

    private fun safeId(id: String): Boolean =
        id.endsWith(".jpg") && id.length in 5..128 &&
            !id.contains('/') && !id.contains('\\') && !id.contains("..")

    companion object {
        /** Production directory name under `filesDir`; single source of truth shared
         *  with the restore recovery in [app.frank.backup.BackupRestorer]. */
        const val DIRECTORY_NAME = "progress_photos"

        /** Marker written after the one-time legacy-photo adoption. */
        const val LEGACY_ADOPTION_MARKER = ".legacy-adopted"

        /** Sibling suffixes of a [replaceAll] swap; the recovery locates the same
         *  directories from these. */
        internal const val STAGING_SUFFIX = ".new"
        internal const val OLD_SUFFIX = ".old"
    }
}
