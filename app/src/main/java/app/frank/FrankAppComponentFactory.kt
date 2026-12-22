package app.frank

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.Intent
import dev.zacsweers.metrox.android.MetroAppComponentFactory

/**
 * Defensive fallback around `MetroAppComponentFactory`: if a manifest component is
 * ever instantiated before the MetroX factory's application reference is set, its
 * map reads throw `UninitializedPropertyAccessException`; degrade to plain
 * reflection then — the same fallback the factory uses for components with no
 * binding. Robolectric >= 4.17 routes bootstrap through `instantiateApplicationCompat`
 * and [App.appComponentProviders] materializes the graph on demand, so injected
 * receivers/services resolve through the graph even before `onCreate`; on device the
 * reference is always set before any of these paths can run. This subclass therefore
 * behaves exactly like `MetroAppComponentFactory` in every supported environment.
 */
class FrankAppComponentFactory : MetroAppComponentFactory() {

    override fun instantiateActivityCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?
    ): Activity =
        try {
            super.instantiateActivityCompat(cl, className, intent)
        } catch (_: UninitializedPropertyAccessException) {
            reflect(cl, className) as Activity
        }

    override fun instantiateReceiverCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?
    ): BroadcastReceiver =
        try {
            super.instantiateReceiverCompat(cl, className, intent)
        } catch (_: UninitializedPropertyAccessException) {
            reflect(cl, className) as BroadcastReceiver
        }

    override fun instantiateServiceCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?
    ): Service =
        try {
            super.instantiateServiceCompat(cl, className, intent)
        } catch (_: UninitializedPropertyAccessException) {
            reflect(cl, className) as Service
        }

    override fun instantiateProviderCompat(cl: ClassLoader, className: String): ContentProvider =
        try {
            super.instantiateProviderCompat(cl, className)
        } catch (_: UninitializedPropertyAccessException) {
            reflect(cl, className) as ContentProvider
        }

    private fun reflect(cl: ClassLoader, className: String): Any =
        try {
            cl.loadClass(className).getDeclaredConstructor().newInstance()
        } catch (e: ReflectiveOperationException) {
            // The manifest components this factory manages are constructor-injected and
            // have no no-arg constructor, so for exactly those this "fallback" cannot
            // succeed. Fail with a diagnosable message instead of a bare
            // NoSuchMethodException that reads like a generic reflection bug.
            throw IllegalStateException(
                "FrankAppComponentFactory fallback cannot construct $className: " +
                    "it has no no-arg constructor (injected component whose Metro graph was unreachable?)",
                e,
            )
        }
}
