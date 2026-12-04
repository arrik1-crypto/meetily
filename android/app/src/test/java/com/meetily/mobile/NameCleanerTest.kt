package com.meetily.mobile

import com.meetily.mobile.data.NameCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Names from outside Recap (a caption file's speakers, a provider's file
 * names): one line, bounded, with no characters that change how the text
 * around them reads.
 */
class NameCleanerTest {

    @Test
    fun anOrdinaryNameIsKeptAsItIs() {
        assertEquals("Priya Patel", NameCleaner.clean("Priya Patel"))
        assertEquals("Dr. Ada Lovelace-King", NameCleaner.clean("Dr. Ada Lovelace-King"))
        assertEquals("José Müller 山田", NameCleaner.clean("José Müller 山田"))
    }

    @Test
    fun controlCharactersAndLineBreaksBecomeOneSpace() {
        assertEquals("Alice Smith", NameCleaner.clean("Alice\r\n\tSmith"))
        assertEquals("Alice Smith", NameCleaner.clean("Alice\u0000\u0007 \u001B Smith"))
        assertEquals("Alice Smith", NameCleaner.clean("Alice\u2028\u2029Smith"))
        assertEquals("Alice Smith", NameCleaner.clean("Alice\u0085\u00A0Smith"))
    }

    @Test
    fun directionMarksAndTheByteOrderMarkAreDropped() {
        assertEquals("Alice", NameCleaner.clean("\uFEFFAl\u200Ei\u200Fce"))
        assertEquals("evil.exe.vtt", NameCleaner.clean("evil\u202E.exe\u202C.vtt"))
        assertEquals("ab", NameCleaner.clean("\u202Aa\u202B\u202D\u2066\u2067\u2068b\u2069"))
    }

    @Test
    fun spaceAtEitherEndGoes() {
        assertEquals("Bob", NameCleaner.clean("   Bob \t\n"))
        assertEquals("Bob Lee", NameCleaner.clean(" \u202E Bob   Lee \u200F "))
    }

    @Test
    fun aLongNameIsCutAtTheLimit() {
        val cut = NameCleaner.clean("a".repeat(100))
        assertEquals(NameCleaner.MAX_CHARS, cut.length)
        assertEquals(60, NameCleaner.MAX_CHARS)
        assertEquals("abcde", NameCleaner.clean("abcdefgh", 5))
        // The cut does not leave a space at the end.
        assertEquals("abcd", NameCleaner.clean("abcd efgh", 5))
        // No cut at all when asked for none.
        assertEquals(5_000, NameCleaner.clean("x".repeat(5_000), Int.MAX_VALUE).length)
    }

    @Test
    fun aCutNeverEndsInHalfACharacter() {
        // U+1F600 is two chars; the limit falls between them.
        val face = "\uD83D\uDE00"
        val cut = NameCleaner.clean("abcd$face$face", 5)
        assertEquals("abcd", cut)
        assertFalse(Character.isHighSurrogate(cut.last()))
        assertEquals("abcd$face", NameCleaner.clean("abcd$face$face", 6))
    }

    @Test(timeout = 10_000)
    fun aHugeNameCostsNoMoreThanAShortOne() {
        // Twelve times "name " is the limit, less the space left at the end.
        val huge = "name ".repeat(400_000)
        repeat(20_000) { assertEquals(59, NameCleaner.clean(huge).length) }
    }

    @Test
    fun nothingUsableGivesNothing() {
        assertEquals("", NameCleaner.clean(""))
        assertEquals("", NameCleaner.clean(" \t\r\n"))
        assertEquals("", NameCleaner.clean("\u0000\u0001\u202E\uFEFF\u2028"))
        assertTrue(NameCleaner.clean("x", 0).isEmpty())
    }
}
