package com.meetily.mobile.data

import org.json.JSONObject

/**
 * The per-series summary style memory as it is stored: a JSON object from a
 * digest of the series key (the normalised title) to a template key. Never
 * the title's words: the map outlives the meetings it was learned from, and
 * Delete permanently does not reach settings. Lookups only need equality,
 * so a digest serves. Pure, so it is unit-tested.
 */
object SeriesTemplates {

    /** The preference that holds the map (meetily_settings). */
    const val KEY = "series_templates"

    /** Set once [AppSettings.migrateSeriesTemplates] has rewritten older keys. */
    const val KEY_MIGRATED = "series_templates_digested"

    /**
     * Starts every digest key. A normalised title holds only letters and
     * spaces (MeetingGroups.normalizeTitle), so no key in words starts so.
     */
    private const val DIGEST_PREFIX = "d|"

    /**
     * "d|" and the first 16 hex digits of the key's SHA-256, as
     * Reminders.taskDigest makes them (a test pins the two together).
     */
    fun digestKey(seriesKey: String): String {
        val hex = "0123456789abcdef"
        val out = StringBuilder(DIGEST_PREFIX.length + 16).append(DIGEST_PREFIX)
        for (byte in java.security.MessageDigest.getInstance("SHA-256")
            .digest(seriesKey.toByteArray(Charsets.UTF_8)).take(8)
        ) {
            val b = byte.toInt() and 0xff
            out.append(hex[b shr 4]).append(hex[b and 0xf])
        }
        return out.toString()
    }

    private fun isDigest(key: String): Boolean = key.startsWith(DIGEST_PREFIX)

    private fun parse(raw: String?): JSONObject? = try {
        JSONObject(raw ?: "{}")
    } catch (_: Exception) {
        null
    }

    /** The template stored for [seriesKey] in [raw], or null. */
    fun lookup(raw: String?, seriesKey: String): String? {
        if (seriesKey.isBlank()) return null
        return parse(raw)?.optString(digestKey(seriesKey))?.takeIf { it.isNotBlank() }
    }

    /**
     * [raw] with [seriesKey] set to [templateKey]; any key still in words is
     * rewritten on the way. Unreadable text is replaced by a new map.
     */
    fun with(raw: String?, seriesKey: String, templateKey: String): String {
        val map = JSONObject(migrate(raw ?: "{}"))
        map.put(digestKey(seriesKey), templateKey)
        return map.toString()
    }

    /**
     * [raw] with every key that is not a digest replaced by its digest; an
     * entry already stored as that digest wins, and blank values go. "{}"
     * when the text cannot be read.
     */
    fun migrate(raw: String): String {
        val map = parse(raw) ?: return "{}"
        val out = JSONObject()
        val plain = ArrayList<String>()
        for (key in map.keys()) {
            if (isDigest(key)) {
                val value = map.optString(key)
                if (value.isNotBlank()) out.put(key, value)
            } else {
                plain.add(key)
            }
        }
        for (key in plain) {
            val value = map.optString(key)
            if (value.isBlank() || key.isBlank()) continue
            val digest = digestKey(key)
            if (!out.has(digest)) out.put(digest, value)
        }
        return out.toString()
    }
}
