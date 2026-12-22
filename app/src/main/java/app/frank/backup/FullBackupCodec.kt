package app.frank.backup

import app.frank.R
import app.frank.StringsResolver
import app.frank.containedFile
import app.frank.nav.BACKUP_NAV_HINT
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private val fullBackupJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Prefix of every entry inside a full-backup archive. */
internal const val EXPORT_PREFIX = "frank-export/"

/** Builds the archive README from the snapshot and the two photo counts. */
typealias FullBackupReadme = (FullBackup, Int, Int) -> String

/** Snapshot-JSON cap, on both sides: import holds the JSON in RAM, so the reader
 *  refuses more; the writer refuses to produce an archive the reader would reject. */
internal const val MAX_FULL_JSON_BYTES = 256L * 1024 * 1024

/** Photo payload cap on export: photos are the bulk of a full export; the writer
 *  stops (and logs) once this is reached. */
internal const val MAX_PHOTOS_BYTES = 1024L * 1024 * 1024

/** Single photo entry cap; real chat photos are a few MiB at most. */
private const val MAX_PHOTO_ENTRY_BYTES = 64L * 1024 * 1024

/** Slack for archive overhead above the export ceilings: the reader must accept every
 *  archive this app's writer can produce, plus the legacy plain-ZIP picks that still
 *  carry CSV entries alongside the snapshot. */
private const val MAX_ARCHIVE_HEADROOM_BYTES = 64L * 1024 * 1024

/** Above this a user-picked file is rejected (ParseError) instead of being read any
 *  further — a huge or hostile picker result must never become an unbounded read.
 *  Derived from the export ceilings plus headroom: the reader must accept every
 *  archive this app's writer can produce ([FullBackupRoundTripTest] pins that). */
internal const val MAX_PICKED_ARCHIVE_BYTES =
    MAX_PHOTOS_BYTES + MAX_FULL_JSON_BYTES + MAX_ARCHIVE_HEADROOM_BYTES

/** Counts bytes and fails past [cap] with an IOException: a picker stream is read with a
 *  hard bound instead of materializing whatever the provider serves. */
internal class CappedInputStream(
    input: InputStream,
    private val cap: Long = MAX_PICKED_ARCHIVE_BYTES,
) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) countBytes(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) countBytes(n.toLong())
        return n
    }

    // skip() advances the underlying stream without a read: counting it keeps the cap
    // honest instead of letting a caller step past it for free.
    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) countBytes(skipped)
        return skipped
    }

    private fun countBytes(n: Long) {
        count += n
        if (count > cap) throw IOException("archive too large")
    }
}

fun encodeFullBackup(backup: FullBackup): String = fullBackupJson.encodeToString(backup)

/** What actually landed in the archive. Photos beyond [MAX_PHOTOS_BYTES] (or unreadable
 *  at export time) are skipped and counted, never silently: a "complete export" that
 *  lacks photos its messages reference must say so. */
data class FullExportStats(
    val chatPhotos: Int = 0,
    val progressPhotos: Int = 0,
    val droppedChatPhotos: Int = 0,
    val droppedProgressPhotos: Int = 0,
) {
    val droppedPhotos: Int get() = droppedChatPhotos + droppedProgressPhotos
    val truncated: Boolean get() = droppedPhotos > 0
}

fun parseFullBackup(text: String): FullBackup? =
    runCatching { fullBackupJson.decodeFromString<FullBackup>(text) }
        .getOrNull()
        // A newer-version archive is silently half-applied under ignoreUnknownKeys —
        // reject it instead of corrupting domains with dropped fields.
        ?.takeIf { it.version <= FullBackup.CURRENT_VERSION }

/** Result of reading a user-picked file: a complete backup plus chat photo bytes.
 *  [readFullBackup] streams the ZIP and its photos (each photo lands on disk in
 *  [photoFiles], under [stagingDir], one at a time); only the snapshot JSON is held in
 *  RAM, capped at MAX_FULL_JSON_BYTES. Call [releaseStagedPhotos] once the restore is
 *  settled. */
data class ParsedFullBackup(
    val backup: FullBackup,
    val photoFiles: Map<String, File> = emptyMap(),
    val progressPhotoFiles: Map<String, File> = emptyMap(),
    val stagingDir: File? = null,
) {
    /** Best-effort cleanup of the on-disk photo staging; safe to call repeatedly. */
    fun releaseStagedPhotos() {
        stagingDir?.deleteRecursively()
    }
}

internal fun writeFullBackupZip(
    backup: FullBackup,
    photos: Sequence<Pair<String, File>>,
    progressPhotos: Sequence<Pair<String, File>>,
    output: OutputStream,
    readme: FullBackupReadme = ::fullBackupReadme,
): FullExportStats =
    ZipOutputStream(BufferedOutputStream(output)).use { zip ->
        appendFullBackupEntries(zip, backup, photos, progressPhotos, readme)
    }

/**
 * Assembles the export ZIP: the machine-readable snapshot, chat photos, README last.
 *
 * The snapshot ([FULL_BACKUP_ENTRY]) is the single machine copy of every domain; the
 * restore reads only it. Nutrition rows are not serialized into this archive a second
 * time as CSV, where their bytes would count against the photo cap twice.
 */
private fun appendFullBackupEntries(
    zip: ZipOutputStream,
    backup: FullBackup,
    photos: Sequence<Pair<String, File>>,
    progressPhotos: Sequence<Pair<String, File>>,
    readme: FullBackupReadme,
): FullExportStats {
    val snapshot = encodeFullBackup(backup).also {
        // The reader refuses a snapshot over the cap; writing it anyway would produce
        // an archive this app cannot import (the same reason the pick ceiling must
        // exceed the export ceilings), so fail the export loudly instead.
        val bytes = it.toByteArray(Charsets.UTF_8).size
        check(bytes <= MAX_FULL_JSON_BYTES) {
            "backup snapshot is $bytes bytes, over the $MAX_FULL_JSON_BYTES-byte cap"
        }
    }
    zip.putNextEntry(ZipEntry(EXPORT_PREFIX + FULL_BACKUP_ENTRY))
    zip.write(snapshot.toByteArray(Charsets.UTF_8))
    zip.closeEntry()
    var photoTotal = 0L
    var chatPhotoCount = 0
    var progressPhotoCount = 0
    var droppedChat = 0
    var droppedProgress = 0
    for ((rel, file) in photos) {
        if (rel.contains("..")) continue
        val bytes = runCatching { file.readBytes() }.getOrNull()
        // Skipped — not silently: unreadable (a racing size-cap eviction) or over the
        // remaining cap budget; smaller photos after it still get their chance.
        if (bytes == null || photoTotal + bytes.size > MAX_PHOTOS_BYTES) {
            droppedChat++
            continue
        }
        photoTotal += bytes.size
        chatPhotoCount++
        zip.putNextEntry(ZipEntry(EXPORT_PREFIX + "photos/$rel"))
        zip.write(bytes)
        zip.closeEntry()
    }
    for ((rel, file) in progressPhotos) {
        if (!safeProgressPhotoName(rel)) continue
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null || photoTotal + bytes.size > MAX_PHOTOS_BYTES) {
            droppedProgress++
            continue
        }
        photoTotal += bytes.size
        progressPhotoCount++
        zip.putNextEntry(ZipEntry(EXPORT_PREFIX + "progress-photos/$rel"))
        zip.write(bytes)
        zip.closeEntry()
    }
    if (droppedChat + droppedProgress > 0) {
        Timber.w(
            "Full export: %d chat and %d progress photos over the %d-byte cap or unreadable were left out",
            droppedChat,
            droppedProgress,
            MAX_PHOTOS_BYTES
        )
    }
    val readmeText = readme(backup, chatPhotoCount, progressPhotoCount)
    zip.putNextEntry(ZipEntry(EXPORT_PREFIX + "README.txt"))
    zip.write(readmeText.toByteArray(Charsets.UTF_8))
    zip.closeEntry()
    return FullExportStats(
        chatPhotos = chatPhotoCount,
        progressPhotos = progressPhotoCount,
        droppedChatPhotos = droppedChat,
        droppedProgressPhotos = droppedProgress,
    )
}

/**
 * Reads an export produced by this app: the encrypted container, a plain ZIP (legacy
 * fixtures and tests) or a bare full-backup JSON, streamed straight off [input] (the
 * picker stream — the archive never materializes as one in-memory ByteArray). Returns
 * null when nothing parses, when the password is missing or wrong, when the pick
 * exceeds MAX_PICKED_ARCHIVE_BYTES, or when reading fails in any way — OutOfMemoryError
 * included, so a hostile pick surfaces as ParseError and never as a crash.
 */
fun readFullBackup(input: InputStream, password: CharArray? = null): ParsedFullBackup? {
    // Declared outside the try so a mid-parse failure can still clean up the staging.
    var staging: Staging? = null
    val parsed = try {
        val raw = BufferedInputStream(CappedInputStream(input))
        val stream = if (BackupCrypto.isEncrypted(raw)) {
            password ?: return null
            BufferedInputStream(BackupCrypto.decryptingStream(raw, password))
        } else {
            raw
        }
        stream.mark(1)
        val first = stream.read()
        stream.reset()
        when {
            first < 0 -> null
            // Bare full-backup JSON: materialized for parsing, capped by MAX_FULL_JSON_BYTES.
            first == '{'.code ->
                readCapped(stream, MAX_FULL_JSON_BYTES)?.let { parseFullBackup(it) }
                    ?.let { ParsedFullBackup(it) }

            else -> {
                var full: FullBackup? = null
                var photoTotal = 0L
                var photoCount = 0
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name.removePrefix(EXPORT_PREFIX)
                        when {
                            name == FULL_BACKUP_ENTRY -> {
                                val content = readCapped(zip, MAX_FULL_JSON_BYTES)
                                if (content != null) full = parseFullBackup(content)
                            }

                            name.startsWith("photos/") && photoCount < 20_000 -> {
                                val rel = name.removePrefix("photos/")
                                val staged = staging ?: Staging.create().also { staging = it }
                                // Path traversal AND absolute-path escapes are dropped
                                // before anything is written.
                                val target = staged.canonical?.let {
                                    containedFile(staged.root, it, "chats/$rel")
                                }
                                if (target == null) {
                                    // This is the real enforcement point (photoFiles is
                                    // only ever filled with rels that passed it, so the
                                    // restorer's own rejection branch is unreachable for
                                    // production archives): a zip-slip attempt must leave
                                    // a trace, not just a missing photo.
                                    Timber.w("Full import: rejected unsafe photo path %s", name)
                                } else {
                                    // Stream each capped entry straight to disk: photos never
                                    // materialize in memory during import.
                                    if (readCappedInto(zip, MAX_PHOTO_ENTRY_BYTES, target)) {
                                        photoTotal += target.length()
                                        photoCount++
                                        if (photoTotal <= MAX_PHOTOS_BYTES) staged.chat[rel] =
                                            target
                                    } else {
                                        target.delete()
                                    }
                                }
                            }

                            name.startsWith("progress-photos/") && photoCount < 20_000 -> {
                                val rel = name.removePrefix("progress-photos/")
                                if (!safeProgressPhotoName(rel)) {
                                    Timber.w("Full import: rejected unsafe progress photo %s", name)
                                } else {
                                    val staged = staging ?: Staging.create().also { staging = it }
                                    val target = staged.canonical?.let {
                                        containedFile(staged.root, it, "progress/$rel")
                                    }
                                    if (target != null &&
                                        readCappedInto(zip, MAX_PHOTO_ENTRY_BYTES, target)
                                    ) {
                                        photoTotal += target.length()
                                        photoCount++
                                        if (photoTotal <= MAX_PHOTOS_BYTES) staged.progress[rel] =
                                            target
                                        else target.delete()
                                    } else {
                                        target?.delete()
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
                full?.let {
                    ParsedFullBackup(
                        it,
                        photoFiles = staging?.chat ?: emptyMap(),
                        progressPhotoFiles = staging?.progress ?: emptyMap(),
                        stagingDir = staging?.root
                    )
                }
            }
        }
    } catch (e: Throwable) {
        // Every read failure — including OutOfMemoryError and a wrong GCM tag — is
        // "nothing parses"; the caller's ParseError path beats crashing in viewModelScope.
        null
    }
    if (parsed == null) {
        // Photos may already be staged (archive with photos but no parseable snapshot,
        // or a mid-read failure): without an owner the staging dir would leak.
        staging?.root?.deleteRecursively()
    }
    return parsed
}

/** Files staged while reading an archive; chat and progress photos live in separate
 *  subdirectories so a name collision cannot cross the two domains. */
private class Staging(val root: File, val canonical: String?) {
    val chat = LinkedHashMap<String, File>()
    val progress = LinkedHashMap<String, File>()

    companion object {
        fun create(): Staging {
            val dir = java.nio.file.Files.createTempDirectory("frank-import-photos").toFile()
            return Staging(dir, runCatching { dir.canonicalPath }.getOrNull())
        }
    }
}

private fun readCapped(input: InputStream, cap: Long): String? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > cap) return null
        out.write(buffer, 0, n)
    }
    return out.toString("UTF-8")
}

/** Streams a capped entry straight into [target]; false (and the partial file removed)
 *  when the entry exceeds [cap] — a zip-bomb entry never materializes in memory. */
private fun readCappedInto(zip: ZipInputStream, cap: Long, target: File): Boolean {
    target.parentFile?.mkdirs()
    val out = target.outputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    try {
        while (true) {
            val n = zip.read(buffer)
            if (n < 0) break
            total += n
            if (total > cap) {
                out.close()
                target.delete()
                return false
            }
            out.write(buffer, 0, n)
        }
        return true
    } catch (e: Exception) {
        target.delete()
        return false
    } finally {
        runCatching { out.close() }
    }
}

private fun safeProgressPhotoName(name: String): Boolean =
    name.endsWith(".jpg") &&
        name.length in 5..128 &&
        !name.contains("..") &&
        name.none { it == '/' || it == '\\' }

internal fun fullBackupReadme(
    backup: FullBackup,
    photoCount: Int,
    progressPhotoCount: Int,
): String {
    val n = backup.nutrition
    fun rows(count: Int) = "$count row" + if (count == 1) "" else "s"
    fun files(count: Int) = "$count file" + if (count == 1) "" else "s"
    return listOf(
        "Frank: complete export (v${backup.version})",
        "================================================",
        "",
        "Generated ${backup.exportedAtIso}.",
        "",
        "This archive is the whole app: every domain the app stores locally.",
        "It is encrypted with the password you chose; Frank cannot recover that password.",
        "To move to another phone: install the app, open $BACKUP_NAV_HINT, pick this file, enter the password, confirm.",
        "Everything below is replaced on the new device by what is in this file.",
        "",
        "What's inside",
        "-----------",
        "$FULL_BACKUP_ENTRY  Complete snapshot: nutrition (${rows(n.meals.size)} meals, " +
            "${rows(n.measurements.size)} measurements) + health profile (${rows(backup.personas.size)} personas, ${
                rows(
                    backup.chats.size
                )
            } chats, household: " +
            rows(
                backup.household?.products?.size ?: 0
            ) + " products, " + rows(
            backup.household?.recipes?.size ?: 0
        ) + " recipes) + reminders & app settings.",
        "photos/            ${files(photoCount)} referenced by chat messages.",
        "progress-photos/   ${files(progressPhotoCount)}.",
        "",
        "Human-readable CSVs are not part of this archive; use the CSV export in the app for those.",
        "",
        "API keys for model providers are intentionally not exported; re-add them on the new device.",
        "",
    ).joinToString("\n")
}

/** The same README in the app's current locale, for the user-facing archive. */
internal fun localizedFullBackupReadme(strings: StringsResolver): FullBackupReadme =
    { backup, chatPhotos, progressPhotos ->
        val n = backup.nutrition
        val navHint = listOf(
            strings.resolve(R.string.settings_title),
            strings.resolve(R.string.diary_data_title),
            strings.resolve(R.string.backup_title),
        ).joinToString(" \u2192 ")
        listOf(
            strings.resolve(R.string.backup_readme_title, backup.version),
            "================================================",
            "",
            strings.resolve(R.string.backup_readme_generated, backup.exportedAtIso),
            "",
            strings.resolve(R.string.backup_readme_intro),
            strings.resolve(R.string.backup_readme_encrypted),
            strings.resolve(R.string.backup_readme_move, navHint),
            strings.resolve(R.string.backup_readme_replaces),
            "",
            strings.resolve(R.string.backup_readme_inside_title),
            "-----------",
            strings.resolve(
                R.string.backup_readme_snapshot,
                FULL_BACKUP_ENTRY,
                n.meals.size,
                n.measurements.size,
                backup.personas.size,
                backup.chats.size,
                backup.household?.products?.size ?: 0,
                backup.household?.recipes?.size ?: 0,
            ),
            strings.resolve(R.string.backup_readme_photos, chatPhotos),
            strings.resolve(R.string.backup_readme_progress_photos, progressPhotos),
            "",
            strings.resolve(R.string.backup_readme_csv_note),
            "",
            strings.resolve(R.string.backup_readme_keys_note),
            "",
        ).joinToString("\n")
    }
