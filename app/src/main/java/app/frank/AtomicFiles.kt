package app.frank

import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

/** Writes [text] and fsyncs the file content. Rename-based moves ([atomicMove]) never
 *  surface truncated content, but a rename/marker whose bytes were never flushed can
 *  vanish entirely on power loss — anything whose durability another step depends on
 *  (a restore recovery marker) must be written through this. */
internal fun File.writeSynced(text: String) {
    FileOutputStream(this).use { ch ->
        ch.write(text.toByteArray())
        ch.fd.sync()
    }
}

/** Byte-array twin of [writeSynced] for the photo tmp-then-rename writers: the rename
 *  is only as durable as the bytes behind it, so a crash must not leave a renamed
 *  image whose content was still in the page cache. */
internal fun File.writeSynced(bytes: ByteArray) {
    FileOutputStream(this).use { ch ->
        ch.write(bytes)
        ch.fd.sync()
    }
}

internal fun atomicMove(tmp: File, target: File) {
    try {
        java.nio.file.Files.move(
            tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (e: Exception) {
        // Fallback must stay atomic from the reader's side: copy to a second temp file
        // and finish with a rename, so a failure or process death mid-copy can never
        // leave [target] truncated. [tmp] still holds the intact content throughout.
        Timber.w(e, "atomicMove: Files.move failed for %s; using copy fallback", target)
        val staged = File(target.parentFile, target.name + uniqueTmpSuffix())
        try {
            tmp.copyTo(staged, overwrite = true)
            java.nio.file.Files.move(
                staged.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            tmp.delete()
            staged.delete()
        }
    }
}

internal fun uniqueTmpSuffix(): String = ".${System.nanoTime().toString(36)}.tmp"

/** Resolves [rel] under [dir] for untrusted (zip/backup-sourced) relative paths,
 *  rejecting traversal segments AND absolute paths — File(dir, "/etc/x") resolves
 *  the absolute path, so a ".."-check alone is not containment. Returns null when
 *  the path would escape [dir]. */
internal fun containedFile(dir: File, rel: String): File? =
    runCatching { dir.canonicalPath }
        .onFailure { Timber.w(it, "containedFile: canonical resolution failed for %s", dir) }
        .getOrNull()
        ?.let { containedFile(dir, it, rel) }

/** Hot-loop variant: the root's canonical path is resolved once by the caller
 *  instead of once per entry (stagePhotos walks up to 20k staged files, the
 *  full-import codec up to 20k zip entries). Same containment contract. */
internal fun containedFile(dir: File, dirCanonical: String, rel: String): File? {
    // Also reject directory-style entries ("s/photos/"): they pass containment
    // but are not files — the write path would fail with a swallowed exception
    // and delete() would run against a directory.
    if (rel.isEmpty() || rel.endsWith('/') || rel.endsWith(File.separatorChar)) return null
    // Segment-wise: a substring ".." check over-rejects legitimate names such as
    // "IMG_1..2.jpg" — only a complete path segment may be a parent hop.
    if (rel.split('/', File.separatorChar).any { it == ".." }) return null
    val f = File(dir, rel)
    // canonicalPath throws IOException on filesystem trouble; callers (stagePhotos)
    // treat null as "rejected" and must not see filesystem errors — degrade the same
    // way as an explicit reject, loudly.
    return runCatching {
        if (f.canonicalPath.startsWith(dirCanonical + File.separator)) f else null
    }.onFailure { Timber.w(it, "containedFile: canonical resolution failed for %s", rel) }
        .getOrNull()
}
