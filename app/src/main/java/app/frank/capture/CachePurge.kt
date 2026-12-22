package app.frank.capture

import java.io.File

object CachePurge {

    const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    fun purge(dir: File, nowMs: Long, maxAgeMs: Long = MAX_AGE_MS): Int {
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (f in files) {
            if (f.isFile && nowMs - f.lastModified() >= maxAgeMs && f.delete()) deleted++
        }
        return deleted
    }
}