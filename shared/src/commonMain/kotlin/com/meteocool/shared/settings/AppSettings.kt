package com.meteocool.shared.settings

import com.russhwolf.settings.Settings
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's persisted settings, read and written through typed [SettingKey]s.
 *
 * Each feature declares its own keys next to its code (for example
 * `MapSettings.kt` in the map package), so no feature edits a shared list of keys.
 * Key names are namespaced by feature: `map.overlay.storms`, `alerts.enabled`.
 */
interface AppSettings {
    operator fun <T> get(key: SettingKey<T>): T

    operator fun <T> set(key: SettingKey<T>, value: T)

    /** The key's value now and after every change made through this instance. */
    fun <T> observe(key: SettingKey<T>): StateFlow<T>

    /** Back to the key's default. */
    fun reset(key: SettingKey<*>)
}

/**
 * A setting's name, default and storage type. Create keys with the factories,
 * never with two different types for the same name.
 */
class SettingKey<T>(
    val name: String,
    val default: T,
    private val read: Settings.(String, T) -> T,
    private val write: Settings.(String, T) -> Unit,
) {
    internal fun readFrom(settings: Settings): T = settings.read(name, default)

    internal fun writeTo(settings: Settings, value: T) = settings.write(name, value)

    companion object {
        fun boolean(name: String, default: Boolean) =
            SettingKey(name, default, { k, d -> getBoolean(k, d) }, { k, v -> putBoolean(k, v) })

        fun int(name: String, default: Int) =
            SettingKey(name, default, { k, d -> getInt(k, d) }, { k, v -> putInt(k, v) })

        fun long(name: String, default: Long) =
            SettingKey(name, default, { k, d -> getLong(k, d) }, { k, v -> putLong(k, v) })

        fun double(name: String, default: Double) =
            SettingKey(name, default, { k, d -> getDouble(k, d) }, { k, v -> putDouble(k, v) })

        fun string(name: String, default: String) =
            SettingKey(name, default, { k, d -> getString(k, d) }, { k, v -> putString(k, v) })

        /** Stored by the constant's name; an unknown stored name reads as the default. */
        inline fun <reified E : Enum<E>> enum(name: String, default: E): SettingKey<E> =
            SettingKey(
                name,
                default,
                { k, d -> getStringOrNull(k)?.let { stored -> enumValues<E>().firstOrNull { it.name == stored } } ?: d },
                { k, v -> putString(k, v.name) },
            )
    }
}

/**
 * [AppSettings] on a multiplatform-settings store (SharedPreferences, NSUserDefaults, or a map in tests).
 *
 * Safe to use from several threads: the main thread, WorkManager and widget updates
 * share one instance. A write and the update of its flow happen under one lock, so
 * an [observe] that starts at the same time never keeps a stale value.
 */
class StoredAppSettings(private val store: Settings) : AppSettings {
    private val lock = SynchronizedObject()
    private val flows = mutableMapOf<String, MutableStateFlow<Any?>>()

    override fun <T> get(key: SettingKey<T>): T = key.readFrom(store)

    override fun <T> set(key: SettingKey<T>, value: T) = synchronized(lock) {
        key.writeTo(store, value)
        flows[key.name]?.value = value
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T> observe(key: SettingKey<T>): StateFlow<T> = synchronized(lock) {
        (flows.getOrPut(key.name) { MutableStateFlow(get(key)) } as MutableStateFlow<T>).asStateFlow()
    }

    override fun reset(key: SettingKey<*>) = synchronized(lock) {
        store.remove(key.name)
        flows[key.name]?.value = key.default
    }
}
