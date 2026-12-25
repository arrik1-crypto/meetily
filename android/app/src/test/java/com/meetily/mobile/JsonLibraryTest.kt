package com.meetily.mobile

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unit tests must parse JSON with the code a phone parses it with, or
 * a test can pass on text the app reads differently. Android's tokener is
 * lenient in ways the library published as org.json:json is not; these
 * hold only with Android's.
 */
class JsonLibraryTest {

    @Test
    fun parsesAsAndroidDoes() {
        assertEquals(1, JSONObject("{\"a\"=1}").getInt("a"))
        assertEquals("b", JSONObject("{'a':'b'}").getString("a"))
        val gaps = JSONArray("[1,,2]")
        assertEquals(3, gaps.length())
        assertTrue(gaps.isNull(1))
    }
}
