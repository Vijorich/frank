package app.frank

import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * In-memory mirror of one preference, persisted through
 * [SettingsDataStore.Handle.put]. A setting store that needs non-suspend
 * property access keeps the current value in a field (seeded once at
 * construction by the documented blocking read) and fire-and-forgets the write:
 * the setter stores the value first (read-your-writes in the same instance)
 * and then persists it asynchronously, in call order.
 *
 * [encode] maps the in-memory value to the persisted one, so a store can keep a
 * richer in-memory representation, or persist "absent" for an in-memory empty
 * value, without hand-rolling the remove-or-put rule.
 */
internal class SettingsMirror<T : Any>(
    private val handle: SettingsDataStore.Handle,
    private val scope: CoroutineScope,
    private val key: Preferences.Key<T>,
    initial: T,
    private val encode: (T) -> T? = { it },
) : ReadWriteProperty<Any?, T> {

    @Volatile
    private var value: T = initial

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
        handle.put(scope, key, encode(value))
    }
}

/**
 * [SettingsMirror] for a preference whose absence is meaningful: the in-memory
 * value may be null and the key is removed when [encode] yields null (by
 * default, whenever the value is null). See [SettingsMirror].
 */
internal class SettingsMirrorNullable<T : Any>(
    private val handle: SettingsDataStore.Handle,
    private val scope: CoroutineScope,
    private val key: Preferences.Key<T>,
    initial: T?,
    private val encode: (T?) -> T? = { it },
) : ReadWriteProperty<Any?, T?> {

    @Volatile
    private var value: T? = initial

    override fun getValue(thisRef: Any?, property: KProperty<*>): T? = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T?) {
        this.value = value
        handle.put(scope, key, encode(value))
    }
}

internal fun <T : Any> mirrored(
    handle: SettingsDataStore.Handle,
    scope: CoroutineScope,
    key: Preferences.Key<T>,
    initial: T,
    encode: (T) -> T? = { it },
): SettingsMirror<T> = SettingsMirror(handle, scope, key, initial, encode)

internal fun <T : Any> mirroredNullable(
    handle: SettingsDataStore.Handle,
    scope: CoroutineScope,
    key: Preferences.Key<T>,
    initial: T?,
    encode: (T?) -> T? = { it },
): SettingsMirrorNullable<T> = SettingsMirrorNullable(handle, scope, key, initial, encode)
