package com.meetily.mobile.summarize

import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Reads an endpoint's reply with a limit on its size.
 *
 * The whole body used to be read into one String, so a server, or whoever
 * answers in its place on a plain http address, could send more than the
 * heap holds; and the platform inflates a gzip body without being asked, so
 * a small reply on the wire can be a huge one in memory. The out-of-memory
 * error that followed is not an Exception, so no caller's catch stopped it
 * and the process ended, with a recording if one was running. Characters are
 * counted after decoding, which holds whatever the transfer encoding was.
 * Pure; unit-tested.
 */
internal object ReplyReader {

    class TooLarge : IOException("reply over the size limit")

    /**
     * [stream] decoded as UTF-8, at most [maxChars] characters. Past that:
     * the text so far when [truncate], else [TooLarge]. A null stream reads
     * as "". [expired] is asked before and after every read; true ends the
     * read with an IOException. The stream is closed in every case.
     */
    fun read(
        stream: InputStream?,
        maxChars: Int,
        truncate: Boolean,
        expired: () -> Boolean = { false }
    ): String {
        if (stream == null) return ""
        stream.use { input ->
            val reader = InputStreamReader(input, Charsets.UTF_8)
            val out = StringBuilder()
            val buffer = CharArray(8192)
            while (true) {
                if (expired()) throw IOException(EXPIRED)
                val n = reader.read(buffer)
                if (expired()) throw IOException(EXPIRED)
                if (n < 0) break
                val room = maxChars - out.length
                if (n > room) {
                    if (!truncate) throw TooLarge()
                    out.append(buffer, 0, room)
                    break
                }
                out.append(buffer, 0, n)
            }
            return out.toString()
        }
    }

    private const val EXPIRED = "request time limit reached"
}

/**
 * A limit on the whole of one request: [onExpire] runs once, [millis] after
 * [start], unless [cancel] came first.
 *
 * The connection's read timeout limits each read, not the request, so a
 * server that sends a byte now and then held it, the summary service's
 * notification and the job queue behind it for as long as it liked. The
 * caller's [onExpire] disconnects, which ends a blocked read; the reader
 * also asks [expired] between reads, for a platform where it does not.
 */
internal class RequestDeadline(private val millis: Long, onExpire: () -> Unit) {

    @Volatile
    var expired = false
        private set

    /**
     * Dropped at [cancel]: a watcher not yet gone then reaches nothing of
     * the caller's, the connection and the buffers of its reply included.
     */
    @Volatile
    private var onExpire: (() -> Unit)? = onExpire

    @Volatile
    private var cancelled = false

    private var thread: Thread? = null

    fun start() {
        val watcher = Thread {
            try {
                Thread.sleep(millis)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (cancelled) return@Thread
            expired = true
            try {
                onExpire?.invoke()
            } catch (_: Throwable) {
            }
        }
        watcher.isDaemon = true
        watcher.name = "llm-deadline"
        thread = watcher
        watcher.start()
    }

    /** Safe to call twice, before [start] and after expiry. */
    fun cancel() {
        cancelled = true
        onExpire = null
        thread?.interrupt()
    }
}

/**
 * How deeply a JSON text nests, read the way the platform's org.json reads
 * it, so a parse can be refused before it starts.
 *
 * Android's org.json takes one call per level of nesting and has no limit of
 * its own: a few thousand '[' in a reply, a few kilobytes, end the thread
 * with a StackOverflowError, which no caller's catch stops. Brackets inside
 * strings and comments are not nesting and are skipped, as the parser skips
 * them: strings in double or single quotes with backslash escapes, comments
 * after "#" or "//" to the end of the line and between slash-star and
 * star-slash. A quote inside an unquoted word is part of the word there, so
 * it is here too. Anything this reads as nesting that the parser would not
 * only makes the count higher, never lower. Pure; unit-tested.
 */
internal object JsonNesting {

    /** The deepest nesting any parse of model output is allowed. */
    const val MAX_DEPTH = 64

    /** True when [text] nests no deeper than [max]. */
    fun within(text: String, max: Int = MAX_DEPTH): Boolean = depth(text, max + 1) <= max

    /**
     * The deepest nesting in [text], counted up to [stopAt] (the scan ends
     * there: deeper is no different).
     */
    fun depth(text: String, stopAt: Int = Int.MAX_VALUE): Int {
        var depth = 0
        var deepest = 0
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '"' || c == '\'' -> i = skipString(text, i + 1, c)
                c == '#' -> i = lineEnd(text, i + 1)
                c == '/' && i + 1 < n && text[i + 1] == '/' -> i = lineEnd(text, i + 2)
                c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val close = text.indexOf("*/", i + 2)
                    i = if (close < 0) n else close + 2
                }
                c == '[' || c == '{' -> {
                    depth++
                    if (depth > deepest) {
                        deepest = depth
                        if (deepest >= stopAt) return deepest
                    }
                    i++
                }
                c == ']' || c == '}' -> {
                    if (depth > 0) depth--
                    i++
                }
                isSeparator(c) -> i++
                else -> i = wordEnd(text, i)
            }
        }
        return deepest
    }

    /** Past the string whose opening [quote] was just before [from]. */
    private fun skipString(text: String, from: Int, quote: Char): Int {
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            i++
        }
        return text.length
    }

    private fun lineEnd(text: String, from: Int): Int {
        var i = from
        while (i < text.length && text[i] != '\n' && text[i] != '\r') i++
        return i
    }

    /**
     * Past an unquoted word (a number, true, or a bare word the platform
     * reads as a string): it ends where the parser's literal ends.
     */
    private fun wordEnd(text: String, from: Int): Int {
        var i = from
        while (i < text.length && !endsWord(text[i])) i++
        return if (i == from) from + 1 else i
    }

    private fun endsWord(c: Char): Boolean =
        c in "{}[]/\\:,=;#" || c == ' ' || c == '\t' || c == '\u000C' || c == '\r' || c == '\n'

    private fun isSeparator(c: Char): Boolean =
        c == ':' || c == ',' || c == '=' || c == ';' || c == '\\' || c == '/' ||
            c == ' ' || c == '\t' || c == '\u000C' || c == '\r' || c == '\n'
}
