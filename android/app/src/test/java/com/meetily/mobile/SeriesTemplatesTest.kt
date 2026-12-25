package com.meetily.mobile

import com.meetily.mobile.data.SeriesTemplates
import com.meetily.mobile.reminders.Reminders
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesTemplatesTest {

    @Test
    fun digestKeyIsTheReminderDigestWithAPrefix() {
        for (key in listOf("acme board prep", "standup", "", "é ü")) {
            assertEquals("d|" + Reminders.taskDigest(key), SeriesTemplates.digestKey(key))
        }
    }

    @Test
    fun migrateDropsTheTitleWordsAndKeepsTheStyle() {
        val migrated = SeriesTemplates.migrate("""{"acme board prep":"sales"}""")
        assertFalse(migrated, migrated.contains("acme"))
        assertFalse(migrated, migrated.contains("board"))
        assertEquals("sales", SeriesTemplates.lookup(migrated, "acme board prep"))
        assertEquals(migrated, SeriesTemplates.migrate(migrated))
    }

    @Test
    fun lookupDoesNotReadKeysStillInWords() {
        assertNull(SeriesTemplates.lookup("""{"standup":"standup"}""", "standup"))
        assertNull(SeriesTemplates.lookup("""{"d|0":"x"}""", ""))
        assertNull(SeriesTemplates.lookup("not json", "standup"))
        assertNull(SeriesTemplates.lookup(null, "standup"))
    }

    @Test
    fun aDigestEntryWinsOverAWordKeyThatMapsOntoIt() {
        val digest = SeriesTemplates.digestKey("standup")
        val raw = JSONObject().put("standup", "old").put(digest, "new").toString()
        val migrated = JSONObject(SeriesTemplates.migrate(raw))
        assertEquals(1, migrated.length())
        assertEquals("new", migrated.getString(digest))
    }

    @Test
    fun migrateDropsBlankValuesAndReadsUnreadableTextAsEmpty() {
        assertEquals("{}", SeriesTemplates.migrate("""{"weekly sync":""}"""))
        assertEquals("{}", SeriesTemplates.migrate("{\"truncated"))
        assertEquals("{}", SeriesTemplates.migrate(""))
    }

    @Test
    fun withWritesADigestAndRewritesWordKeysItFinds() {
        val stored = SeriesTemplates.with("""{"acme board prep":"sales"}""", "standup", "standup")
        assertFalse(stored, stored.contains("acme"))
        assertFalse(stored, stored.contains("\"standup\":"))
        assertEquals("standup", SeriesTemplates.lookup(stored, "standup"))
        assertEquals("sales", SeriesTemplates.lookup(stored, "acme board prep"))
        val again = SeriesTemplates.with(stored, "standup", "brief")
        assertEquals("brief", SeriesTemplates.lookup(again, "standup"))
        assertEquals(2, JSONObject(again).length())
        assertTrue(JSONObject(again).keys().asSequence().all { (it as String).startsWith("d|") })
    }

    @Test
    fun withStartsANewMapOverUnreadableText() {
        val stored = SeriesTemplates.with("garbage", "standup", "standup")
        assertEquals("standup", SeriesTemplates.lookup(stored, "standup"))
        assertEquals(1, JSONObject(stored).length())
    }
}
