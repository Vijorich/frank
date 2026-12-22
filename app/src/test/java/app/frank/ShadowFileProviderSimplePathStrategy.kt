package app.frank

import android.net.Uri
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import java.io.File
import java.io.IOException

/**
 * Separator-tolerant replacement for `FileProvider$SimplePathStrategy.getUriForFile`
 * (registered globally in robolectric.properties).
 *
 * androidx.core's root matching compares `path.startsWith(rootPath + '/')` with a
 * hardcoded '/' (FileProvider.java `belongsToRoot`, verified against the core 1.19.1
 * bytecode) — a Windows JVM canonicalizes paths with '\', so `getUriForFile` can never
 * find a configured root and the ShareWidgetIntentTest would have to skip itself
 * forever. Everything else here is a faithful port of the 1.19.1 implementation:
 * longest-root-wins, the same "Failed to find configured root" refusal, and the same
 * `content://authority/name/relpath` URI shape. On Linux (CI) `File.separatorChar` is
 * '/' and the comparison degenerates to the upstream one. Delete this class if a
 * future androidx.core starts normalizing separators in `belongsToRoot`.
 */
@Implements(className = "androidx.core.content.FileProvider\$SimplePathStrategy")
class ShadowFileProviderSimplePathStrategy {

    @Suppress("unused")
    @RealObject
    private var realSelf: Any? = null

    @Suppress("UNCHECKED_CAST")
    @Implementation
    fun getUriForFile(file: File): Uri {
        val roots = privateField("mRoots") as Map<String, File>
        val authority = privateField("mAuthority") as String

        val path = try {
            file.canonicalPath
        } catch (e: IOException) {
            throw IllegalArgumentException("Failed to resolve canonical path for $file")
        }
        var mostSpecific: Map.Entry<String, File>? = null
        for (root in roots.entries) {
            val rootPath = root.value.path
            if (belongsToRoot(path, rootPath) &&
                (mostSpecific == null || rootPath.length > mostSpecific.value.path.length)
            ) {
                mostSpecific = root
            }
        }
        val best = mostSpecific
            ?: throw IllegalArgumentException("Failed to find configured root that contains $path")
        val bestRootPath = best.value.path
        val relative = if (bestRootPath.endsWith("/")) {
            path.substring(bestRootPath.length)
        } else {
            path.substring(bestRootPath.length + 1)
        }
        val encoded = Uri.encode(best.key) + '/' + Uri.encode(relative, "/")
        return Uri.Builder()
            .scheme("content")
            .authority(authority)
            .encodedPath(encoded)
            .build()
    }

    private fun belongsToRoot(path: String, rootPath: String): Boolean {
        val p = path.removeSuffix("/")
        val r = rootPath.removeSuffix("/")
        val sep = File.separatorChar
        return p.startsWith("$r$sep") || (sep != '/' && p.startsWith("$r/"))
    }

    private fun privateField(name: String): Any? {
        var c: Class<*> = realSelf!!.javaClass
        while (c != Any::class.java) {
            try {
                return c.getDeclaredField(name).apply { isAccessible = true }.get(realSelf)
            } catch (e: NoSuchFieldException) {
                c = c.superclass ?: break
            }
        }
        throw IllegalStateException("Field $name not found on $realSelf")
    }
}
