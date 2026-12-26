package com.meetily.mobile

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * A Context with nothing but settings kept in memory, for the code that
 * reads AppSettings. Every other call on it throws, as the framework of the
 * unit tests does. Not a test itself.
 */
class FakeContext : ContextWrapper(null) {

    private val files = ConcurrentHashMap<String, Preferences>()

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        files.getOrPut(name) { Preferences() }

    private class Preferences : SharedPreferences {
        private val values = ConcurrentHashMap<String, Any>()

        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, fallback: String?): String? = values[key] as String? ?: fallback
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, fallback: Set<String>?): Set<String>? =
            values[key] as Set<String>? ?: fallback
        override fun getInt(key: String, fallback: Int): Int = values[key] as Int? ?: fallback
        override fun getLong(key: String, fallback: Long): Long = values[key] as Long? ?: fallback
        override fun getFloat(key: String, fallback: Float): Float = values[key] as Float? ?: fallback
        override fun getBoolean(key: String, fallback: Boolean): Boolean = values[key] as Boolean? ?: fallback
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = LinkedHashMap<String, Any?>()
            private var cleared = false

            private fun put(key: String, value: Any?) = apply { changes[key] = value }
            override fun putString(key: String, value: String?) = put(key, value)
            override fun putStringSet(key: String, value: Set<String>?) = put(key, value?.toSet())
            override fun putInt(key: String, value: Int) = put(key, value)
            override fun putLong(key: String, value: Long) = put(key, value)
            override fun putFloat(key: String, value: Float) = put(key, value)
            override fun putBoolean(key: String, value: Boolean) = put(key, value)
            override fun remove(key: String) = put(key, null)
            override fun clear() = apply { cleared = true }
            override fun commit(): Boolean {
                if (cleared) values.clear()
                for ((key, value) in changes) if (value == null) values.remove(key) else values[key] = value
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
