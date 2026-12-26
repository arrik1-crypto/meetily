package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A file that was shared or picked is answered for by another app, which may
 * never answer. So an import touches its address only in a step of
 * ForeignSource, and whatever waits for that step can stop waiting. Pinned in
 * the sources: a unit test has no other app to ask.
 */
class ForeignAddressTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private val main: File =
        listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
            .map { File(it, "com/meetily/mobile") }.firstOrNull { it.isDirectory }
            ?: throw AssertionError("main sources not found from ${File(".").absolutePath}")

    /** The source without its comments. */
    private fun code(file: File): String =
        file.readText()
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().joinToString("\n") { it.replace(Regex("""(^|\s)//.*$"""), "") }

    private fun code(name: String): String = code(File(main, name))

    /** Everything a shared or picked file goes through until its sound is Recap's own. */
    private val importPath: Map<String, String> by lazy {
        val screens = listOf(
            "ImportActivity.kt", "ImportQueue.kt", "ImportService.kt", "SubtitleFiles.kt", "JobGate.kt"
        ).map { File(main, it) }
        val whisper = File(main, "whisper").listFiles()!!.filter { it.extension == "kt" }
        assertTrue("only ${whisper.size} files in whisper", whisper.size > 20)
        (screens + whisper).associate { it.name to code(it) }
    }

    /** Index just past what opens at [from]: a bracket and its match. */
    private fun close(text: String, from: Int, open: Char, close: Char): Int {
        assertEquals("nothing opens at $from", open, text[from])
        var depth = 0
        for (i in from until text.length) {
            if (text[i] == open) depth++
            if (text[i] == close && --depth == 0) return i + 1
        }
        fail("what opens at $from never closes")
        throw IllegalStateException()
    }

    /** The arguments of each call of [name] in [text], as written. */
    private fun calls(text: String, name: String): List<String> =
        Regex(Regex.escape(name) + """\(""").findAll(text).map {
            text.substring(it.range.last + 1, close(text, it.range.last, '(', ')') - 1).trim()
        }.toList()

    /** The body of the only function called [name] in [text]. */
    private fun body(text: String, name: String): String {
        val at = Regex("""fun $name\(""").findAll(text).single().range.last
        val open = text.indexOf('{', close(text, at, '(', ')'))
        return text.substring(open, close(text, open, '{', '}'))
    }

    /** What each step does: the blocks handed to ForeignSource in [text]. */
    private fun steps(text: String): List<String> =
        Regex("""ForeignSource\.shared\.run(<[^>]*>)?\(""").findAll(text).map {
            val open = text.indexOf('{', close(text, it.range.last, '(', ')'))
            text.substring(open, close(text, open, '{', '}'))
        }.toList()

    @Test
    fun onlyTheOpenerAndTheStepsAskAnotherAppsProvider() {
        val asking = importPath.filterValues { it.contains("ontentResolver") }.keys
        assertEquals(setOf("MediaOpen.kt", "SourceFile.kt"), asking)
        // The opener has one way to a provider, which can be told to stop.
        val opener = importPath.getValue("MediaOpen.kt")
        assertEquals(
            listOf("uri, \"r\", signal"), calls(opener, "contentResolver.openAssetFileDescriptor")
        )
        assertEquals(1, Regex("ontentResolver").findAll(opener).count())
        val open = body(opener, "open")
        assertTrue(open, open.contains("step?.ifStuck { signal?.cancel() }"))
        // What it opened is the step's to close, also when a reader is stuck
        // in it; and it is closed at once when the step was given up before.
        val handed = open.indexOf("step?.ifStuck(opened)")
        assertTrue(open, handed > open.indexOf("openAssetFileDescriptor("))
        assertTrue(open, open.substring(handed).substringBefore("throw t").contains("opened.close()"))
        // Its callers pass on the step they were given.
        assertEquals(List(3) { "context, uri, step" }, calls(opener, "open").filter { it.contains("uri") }
            .filterNot { it.contains(':') })
    }

    @Test
    fun whoeverOpensAFileForAnImportPassesOnTheStepItRunsIn() {
        var seen = 0
        for ((name, text) in importPath) {
            for (call in calls(text, "MediaOpen.into") + calls(text, "MediaOpen.stream")) {
                seen++
                // Which format the kept recording is in, asked when a
                // transcript is carried on: a file of Recap's own.
                if (name == "AudioFileDecoder.kt" && call == "extractor, context, uri" &&
                    body(text, "audioMime").contains("MediaOpen.into($call)")
                ) continue
                assertEquals("$name: $call", "step", call.substringAfterLast(',').trim())
            }
        }
        assertTrue("only $seen calls seen", seen >= 6)
    }

    @Test
    fun aFileOfAnotherAppGoesTheWayOfTheSteps() {
        assertEquals(
            "{\n" + importPath.getValue("MediaOpen.kt").substringAfter("fun isForeign", "")
                .substringAfter("=\n").substringBefore("\n\n") + "\n}",
            "{\n        ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)\n}"
        )
        val text = importPath.getValue("SourceFile.kt")
        // Its name and type are only ever asked of another app; the rest is
        // asked whose file it is first, and Recap's own is read directly.
        assertTrue(steps(body(text, "named")).size == 1)
        for (name in listOf("lengthMs", "copy", "decode")) {
            val body = body(text, name)
            assertEquals(name, 1, steps(body).size)
            val whose = body.indexOf("MediaOpen.isForeign(")
            assertTrue(name, whose >= 0)
            for (read in listOf("statedLength(", "copyInto(", "AudioFileDecoder.decode(")) {
                val at = body.indexOf(read)
                assertTrue("$name: $read before it is known whose file it is", at < 0 || at > whose)
            }
        }
        // And what it does not go through there is a step by itself.
        assertEquals(2, steps(importPath.getValue("VideoAudioExtractor.kt")).size)
        assertEquals(1, steps(importPath.getValue("SubtitleFiles.kt")).size)
        val extractor = importPath.getValue("VideoAudioExtractor.kt")
        for (name in listOf("probe", "remux")) {
            val outside = steps(extractor).fold(extractor) { all, step -> all.replace(step, "") }
            assertEquals(name, 1, Regex("""\b$name\(""").findAll(outside).count())
        }
    }

    /**
     * A step that was given up is still there after the screen and the run it
     * was for: it is handed nothing of theirs, not even their way of saying
     * that they were cancelled, which the next run uses again.
     */
    @Test
    fun aStepHoldsNothingOfAScreenOrARun() {
        var seen = 0
        for ((name, text) in importPath) {
            for (step in steps(text)) {
                seen++
                val theirs = Regex("""\b(context|this|activity|service|cancelled|abandoned)\b""")
                val own = step.replace("cancelled = { step.stopped }", "")
                assertEquals("$name: $step", null, theirs.find(own)?.value)
            }
        }
        assertEquals(7, seen)
    }

    /**
     * A muxer may write its file through a memory map, and one that gets
     * shorter under it ends the process. So only the plain copy's file is
     * emptied while a step that was given up still has it open.
     */
    @Test
    fun onlyAPlainCopyIsEmptiedWhileItIsOpen() {
        val emptying = Regex("""\b(truncate|setLength)\(""")
        assertFalse(emptying.containsMatchIn(code("data/ForeignSource.kt")))
        val copy = body(importPath.getValue("SourceFile.kt"), "copyInto")
        val opened = copy.indexOf("MediaOpen.stream(")
        val emptied = copy.indexOf("step?.ifStuck { out.channel.truncate(0L) }")
        assertTrue(copy, opened >= 0 && emptied > opened)
        assertEquals(1, emptying.findAll(importPath.getValue("SourceFile.kt")).count())
        // The remux empties its new file before there is a muxer, and no more.
        val remux = body(importPath.getValue("VideoAudioExtractor.kt"), "remux")
        assertEquals(1, emptying.findAll(remux).count())
        assertTrue(remux.indexOf("file.setLength(0L)") in 0 until remux.indexOf("MediaMuxer("))
        assertEquals(1, emptying.findAll(importPath.getValue("VideoAudioExtractor.kt")).count())
    }

    @Test
    fun theImporterReadsItsSourceThroughTheStepsOnly() {
        val text = importPath.getValue("AudioFileImporter.kt")
        assertFalse(text.contains("MediaMetadataRetriever"))
        // The one direct decode is of a recording that is kept already.
        assertEquals(1, calls(text, "AudioFileDecoder.decode").size)
        assertTrue(body(text, "clusterPrefix").contains("AudioFileDecoder.decode("))
        assertTrue(text.contains("fun decodeFrom(seekUs: Long): Long = SourceFile.decode("))
        // The copy has the meeting's name only once it is whole.
        assertEquals(listOf("context, uri, work, cancelled"), calls(text, "SourceFile.copy"))
        assertTrue(text.contains("val work = VideoAudioExtractor.newWorkFile("))
        assertTrue(text.contains("work.renameTo(audioCopy)"))
    }

    /**
     * The models are loaded before the source is read, and freed by one
     * finally. An import whose source stopped answering must end inside it.
     */
    @Test
    fun anImportWhoseSourceStoppedAnsweringFreesItsModels() {
        val text = importPath.getValue("AudioFileImporter.kt")
        val told = text.indexOf("var sourceSilent = false")
        val acted = text.indexOf("if (sourceSilent) {\n")
        assertTrue(told in 0 until acted)
        val tryAt = text.lastIndexOf("\n        try {\n", acted)
        assertTrue(tryAt > told)
        val between = text.substring(told, tryAt)
        assertFalse(between, Regex("""\bthrow\b""").containsMatchIn(between))
        val block = close(text, text.indexOf('{', tryAt), '{', '}')
        assertTrue("acted on outside the try", acted < block)
        val end = text.substring(block).substringAfter("} finally {").substringBefore("\n        }")
        for (freed in listOf(
            "WhisperBridge.freeContext(contextPtr)", "nemoEngine?.release()", "embedder?.release()"
        )) {
            assertTrue(end, end.contains(freed))
        }
    }

    @Test
    fun aScreenThatIsGoneWaitsForNothing() {
        val text = importPath.getValue("ImportActivity.kt")
        val asks = Regex("""SourceFile\.(named|lengthMs)\([^)]*\) (\{[^}]*\})""").findAll(text).toList()
        assertEquals(2, asks.size)
        for (ask in asks) assertEquals("{ abandoned || closed }", ask.groupValues[2])
        assertTrue(body(text, "onDestroy").trimStart('{', ' ', '\n').startsWith("closed = true"))
    }
}
