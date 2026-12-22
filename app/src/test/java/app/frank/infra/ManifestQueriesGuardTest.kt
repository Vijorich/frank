package app.frank.infra

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Package-visibility guard. On API 30+ an app cannot see services it has not declared
 * a `<queries>` intent for, and the failure is silent: `SpeechRecognizer.
 * isRecognitionAvailable()` returns false, the mic button hides, and nothing fails at
 * build time or in Robolectric — which is how the speech entry went missing once.
 *
 * The action must sit in `<queries><intent>`, not merely somewhere in the file: both
 * actions guarded here also appear inside `<intent-filter>` blocks (the Health Connect
 * rationale activity's filters and the launcher's VIEW filter), where they grant no
 * package visibility. A document-wide search would stay green while the feature broke.
 */
class ManifestQueriesGuardTest {

    private val manifest = File("src/main/AndroidManifest.xml")

    @Test
    fun `speech recognition service is visible to the app`() {
        assertQueryAction("android.speech.RecognitionService")
    }

    @Test
    fun `health connect rationale activity stays resolvable`() {
        assertQueryAction("androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE")
    }

    private fun assertQueryAction(action: String) {
        assertTrue(
            "AndroidManifest.xml must declare <queries><intent><action " +
                "android:name=\"$action\"/> — package visibility hides it otherwise",
            action in declaredQueryActions(),
        )
    }

    /** Every `<action android:name>` reachable as `<queries>/<intent>/<action>`. */
    private fun declaredQueryActions(): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(manifest)

        val queries = document.getElementsByTagName("queries")
        return (0 until queries.length).flatMap { q ->
            val intents = (queries.item(q) as Element).getElementsByTagName("intent")
            (0 until intents.length).flatMap { i ->
                val actions = (intents.item(i) as Element).getElementsByTagName("action")
                (0 until actions.length).mapNotNull { a ->
                    (actions.item(a) as Element).getAttributeNS(ANDROID_NS, "name")
                        .takeIf { it.isNotEmpty() }
                }
            }
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
