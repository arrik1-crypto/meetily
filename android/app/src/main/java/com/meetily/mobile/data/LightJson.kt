package com.meetily.mobile.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Parses a meeting file into an org.json tree while leaving out the parts a
 * caller does not need, so Meeting.fromJson can still do the decoding.
 *
 * Most of a transcribed meeting's JSON is word timings: every word is its own
 * `[ms,"text"]` array, about nine thousand per recorded hour, and a full parse
 * turns each one into a JSONArray, a boxed Long, a String and a WordStamp. The
 * library list, the follow-ups screen and the reminder re-arm never look at
 * them. Skipped members are walked character by character and never
 * allocated, so the cost of a skipped word array is one pass over its text.
 *
 * Written against JSONTokener rather than android.util.JsonReader so the JVM
 * unit tests exercise the real code. Pure — unit-tested.
 *
 * Nesting is read no deeper than [MAX_DEPTH]: each level of a kept value is
 * one more call on the stack, and a meeting file can come from a restored
 * backup, which may nest as deep as its author likes.
 */
internal object LightJson {

    /**
     * The deepest nesting read, the top-level object being level 1. A
     * meeting this app wrote stays under ten (a word timing inside a line
     * inside the transcript is level 5).
     */
    const val MAX_DEPTH = 64

    /**
     * [read], or null when this one file cannot be read: malformed (an
     * Exception), nested deeper than the stack goes (StackOverflowError:
     * org.json takes a call per level and has no limit of its own), or more
     * than the heap can hold (OutOfMemoryError). For stored and restored
     * meeting files read one at a time, where a bad file must cost that file
     * and not the listing, the restore or the process. Nothing else is
     * caught, and nothing that is written back should be read through this:
     * a file that only failed for want of memory would be taken for missing.
     */
    inline fun <T : Any> orNull(read: () -> T): T? = try {
        read()
    } catch (_: Exception) {
        null
    } catch (_: StackOverflowError) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /**
     * [text] as a JSONObject without any member named in [drop], at any depth,
     * and — when [keepTop] is non-null — without top-level members outside it.
     * Throws org.json.JSONException on malformed input, as JSONObject(text)
     * does, on input nested deeper than [MAX_DEPTH], on input that
     * JSONObject(text) reads as something else ([readObject], [skipValue]),
     * and [TooLarge] when what is read would take more than [maxBytes] of
     * memory ([Tokens]).
     *
     * With [makeLines], for Meeting.fromJson only, each transcript line is
     * made into its TranscriptSegment as soon as it is read, which takes
     * less than half the memory. For a caller that drops the word timings:
     * they are not counted.
     */
    fun parse(
        text: String,
        keepTop: Set<String>?,
        drop: Set<String>,
        maxBytes: Long = Long.MAX_VALUE,
        makeLines: Boolean = false
    ): JSONObject = readObject(Tokens(text, maxBytes, makeLines), keepTop, drop)

    /**
     * The top-level members named in [keys], read from the start of [text]
     * and no further than the last of them. Meeting.toJson writes id, title
     * and createdAtMs first, so a meeting's header comes back without the
     * transcript behind it being walked. A key the text lacks costs a walk
     * to the end, as [parse] would. Throws org.json.JSONException on input
     * malformed before that point.
     */
    fun parseLeading(text: String, keys: Set<String>): JSONObject =
        readObject(Tokens(text), keys, emptySet(), stopWhenKept = true)

    /** What [parse] throws when what it reads would take more memory than it may. */
    class TooLarge : JSONException("Takes more memory than it may")

    /**
     * The tokenizer, which also adds up what the tree made from it takes in
     * memory, as Android's runtime lays it out: a value of a character or
     * two can take two hundred bytes, so how long a file is does not say
     * what reading it takes. What is skipped takes nothing.
     */
    private class Tokens(
        text: String,
        private var left: Long = Long.MAX_VALUE,
        val makeLines: Boolean = false
    ) : JSONTokener(text) {
        /** Counts [bytes] more, and the characters of [text]. */
        fun spend(bytes: Int, text: String? = null) {
            left -= bytes
            if (text != null) left -= bytesOf(text)
            if (left < 0) throw TooLarge()
        }

        /** The transcript line made of the object that [read] reads, counted in its place: the object is not kept. */
        fun line(read: () -> Any): TranscriptSegment {
            val before = left
            val written = read() as? JSONObject ?: throw syntaxError("Expected a line")
            val line = Meeting.segmentFromJson(written)
            left = before
            spend(LINE_BYTES, line.text)
            line.speaker?.let { spend(VALUE_BYTES, it) }
            return line
        }

        /** Without the text read, which JSONTokener's own has: several copies of a long file at once. */
        override fun syntaxError(message: String?): JSONException = JSONException(message)
    }

    /** What [Tokens] counts for an object with room for its members, and for each member with its key. */
    private const val OBJECT_BYTES = 160
    private const val MEMBER_BYTES = 55

    /** What it counts for an array with room for its values, and for each string or number. */
    private const val ARRAY_BYTES = 100
    private const val VALUE_BYTES = 32

    /** And for a transcript line made of its object, beside the characters of its text, with its place in two lists. */
    private const val LINE_BYTES = 130

    /**
     * What the characters of [text] take in memory on Android: a byte each
     * while all of them are ASCII, and two each otherwise.
     */
    fun bytesOf(text: String): Long =
        if (text.all { it.code in 1..127 }) text.length.toLong() else 2L * text.length

    /**
     * The object at the tokenizer. Two things Android's org.json accepts
     * are refused here, because they would be read as something else than
     * the store reads, which opens and saves with JSONObject(text):
     *  - a '>' straight after a member's ':', which Android steps over and
     *    [readValue] would take for the start of the value;
     *  - a member that comes twice, of which a full parse keeps the last
     *    and [parseLeading] would return the first.
     * It is stricter than Android otherwise too: a key is in double quotes,
     * and members are separated by ':' and ',' only. Nothing org.json
     * writes has any of this.
     */
    private fun readObject(
        t: Tokens,
        keep: Set<String>?,
        drop: Set<String>,
        stopWhenKept: Boolean = false,
        depth: Int = 1
    ): JSONObject {
        if (depth > MAX_DEPTH) throw t.syntaxError("Nested too deeply")
        if (t.nextClean() != '{') throw t.syntaxError("Expected {")
        t.spend(OBJECT_BYTES)
        val out = JSONObject()
        if (t.nextClean() == '}') return out
        t.back()
        while (true) {
            if (t.nextClean() != '"') throw t.syntaxError("Expected a key")
            val key = t.nextString('"')
            if (t.nextClean() != ':') throw t.syntaxError("Expected :")
            // Only straight after it: with white space between the two,
            // Android too reads the '>' as part of the value. At the end of
            // the text there is nothing to take back.
            if (t.more()) {
                if (t.next() == '>') throw t.syntaxError("Not plain JSON")
                t.back()
            }
            if (key in drop || (keep != null && key !in keep)) {
                skipValue(t, depth)
            } else {
                if (out.has(key)) throw t.syntaxError("Member comes twice")
                t.spend(MEMBER_BYTES, key)
                out.put(key, readValue(t, drop, depth, lines = t.makeLines && depth == 1 && key == "segments"))
                if (stopWhenKept && keep != null && out.length() == keep.size) return out
            }
            when (t.nextClean()) {
                ',' -> continue
                '}' -> return out
                else -> throw t.syntaxError("Expected , or }")
            }
        }
    }

    private fun readArray(t: Tokens, drop: Set<String>, depth: Int, lines: Boolean): JSONArray {
        if (depth > MAX_DEPTH) throw t.syntaxError("Nested too deeply")
        if (t.nextClean() != '[') throw t.syntaxError("Expected [")
        t.spend(ARRAY_BYTES)
        val out = JSONArray()
        if (t.nextClean() == ']') return out
        t.back()
        while (true) {
            out.put(if (lines) t.line { readValue(t, drop, depth) } else readValue(t, drop, depth))
            when (t.nextClean()) {
                ',' -> continue
                ']' -> return out
                else -> throw t.syntaxError("Expected , or ]")
            }
        }
    }

    /**
     * The value at the tokenizer, inside an object or array at level
     * [depth]; [lines] says that it is a transcript whose lines are made.
     */
    private fun readValue(t: Tokens, drop: Set<String>, depth: Int, lines: Boolean = false): Any {
        val c = t.nextClean()
        t.back()
        return when (c) {
            '{' -> readObject(t, null, drop, depth = depth + 1)
            '[' -> readArray(t, drop, depth + 1, lines)
            // Strings, numbers, true/false/null: the tokenizer's own reading.
            else -> t.nextValue().also { t.spend(VALUE_BYTES, it as? String) }
        }
    }

    /**
     * Past the value at the tokenizer, inside an object at level [depth].
     * A loop, not a call per level, so depth costs it nothing; it holds to
     * [MAX_DEPTH] all the same, so that a file is refused for its nesting
     * whichever members a caller happens to leave out.
     *
     * The loop knows only double-quoted strings and brackets, which is all
     * org.json writes. Android's org.json also reads comments, strings in
     * single quotes and words without quotes that may hold a '"', and
     * where a skipped member has one of those, the loop would end it
     * somewhere else than a full parse does, and read what follows as
     * members the full parse never sees: a meeting file could then name
     * one set of files to [parse] with every member and another to a
     * caller that leaves members out. So such a member makes the file
     * unreadable here instead: a comment or single quote outside a string,
     * a '"' that does not open a value or key, or a '>' after a ':', which
     * is refused wherever it is ([readObject]).
     *
     * Nothing else is checked: a member damaged inside (a wrong bracket, a
     * missing comma) is passed over here and refused by a full parse, so
     * such a meeting is still listed, but neither opened nor restored. Of
     * a file that a full parse accepts, what is read here is what the full
     * parse reads; LightJsonAgreementTest compares the two.
     */
    private fun skipValue(t: JSONTokener, depth: Int) {
        when (t.nextClean()) {
            '"' -> skipString(t)
            '{', '[' -> {
                var level = depth + 1
                if (level > MAX_DEPTH) throw t.syntaxError("Nested too deeply")
                // The last character outside a string that was not white space.
                var last = '['
                while (level > depth) {
                    val c = t.next()
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r') continue
                    when (c) {
                        '"' -> {
                            if (last != '[' && last != '{' && last != ',' && last != ':') {
                                throw t.syntaxError("Unexpected quote")
                            }
                            skipString(t)
                        }
                        '{', '[' -> if (++level > MAX_DEPTH) throw t.syntaxError("Nested too deeply")
                        '}', ']' -> level--
                        '>' -> if (last == ':') throw t.syntaxError("Not plain JSON")
                        '/', '#', '\'' -> throw t.syntaxError("Not plain JSON")
                        // next() answers NUL at the end of input; a real NUL
                        // cannot appear here, org.json escapes it.
                        '\u0000' -> throw t.syntaxError("Unterminated value")
                    }
                    last = c
                }
            }
            else -> {
                t.back()
                t.nextValue()
            }
        }
    }

    /** Past the closing quote of a string whose opening quote was just read. */
    private fun skipString(t: JSONTokener) {
        while (true) {
            when (t.next()) {
                '\\' -> t.next()
                '"' -> return
                '\u0000' -> throw t.syntaxError("Unterminated string")
            }
        }
    }
}
