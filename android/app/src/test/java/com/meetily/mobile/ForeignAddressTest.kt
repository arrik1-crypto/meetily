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

    private val run = Regex("""ForeignSource\.shared\.run(<[^>]*>)?\(""")

    /** What each step does: the blocks handed to ForeignSource in [text]. */
    private fun steps(text: String): List<String> =
        run.findAll(text).map {
            val open = text.indexOf('{', close(text, it.range.last, '(', ')'))
            text.substring(open, close(text, open, '{', '}'))
        }.toList()

    /** What each step in [text] is started with, before its block. */
    private fun starts(text: String): List<String> =
        run.findAll(text).map {
            flat(text.substring(it.range.last + 1, close(text, it.range.last, '(', ')') - 1))
        }.toList()

    /** [text] as one line, so that only its words are compared. */
    private fun flat(text: String): String = text.replace(Regex("""\s+"""), " ").trim()

    /** That [text] has each of [parts], wherever its lines are broken. */
    private fun has(text: String, vararg parts: String) {
        for (part in parts) assertTrue("not found: $part", flat(text).contains(part))
    }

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
        // What they do name is the application itself, not whoever asked.
        val starting = mapOf(
            "SourceFile.kt" to listOf("named", "lengthMs", "copy", "decode"),
            "VideoAudioExtractor.kt" to listOf("planFor", "extract"),
            "SubtitleFiles.kt" to listOf("import")
        )
        assertEquals(seen, starting.values.sumOf { it.size })
        for ((name, functions) in starting) {
            val text = importPath.getValue(name)
            for (function in functions) has(body(text, function), "val app = context.applicationContext")
            assertEquals(name, functions.size, Regex("""\bval app\b""").findAll(text).count())
        }
    }

    /**
     * What a step opened is closed as soon as it ends: a file left open at
     * another app keeps the two tied to each other, and Android may end
     * Recap together with an app whose provider it still uses.
     */
    @Test
    fun whatAStepOpenedIsClosedWhenItEnds() {
        val opener = importPath.getValue("MediaOpen.kt")
        has(
            opener,
            "Source.CONTENT -> open(context, uri, step).use { extractor.setDataSource(it) }",
            "Source.CONTENT -> open(context, uri, step).use { afd ->"
        )
        has(body(opener, "stream"), "catch (t: Throwable) { try { afd.close() } catch (_: Throwable) { } throw t }")
        val source = importPath.getValue("SourceFile.kt")
        has(body(source, "displayName"), "query(uri, null, null, null, null, signal)?.use { cursor ->")
        has(source, "} finally { mmr.release() }")
        has(body(source, "copyInto"), "return MediaOpen.stream(app, uri, step).use { src ->")
        has(body(importPath.getValue("SubtitleFiles.kt"), "read"), "MediaOpen.stream(app, uri, step).use {")
        val extractor = importPath.getValue("VideoAudioExtractor.kt")
        for (name in listOf("probe", "remux")) {
            has(body(extractor, name), "try { extractor.release() } catch (_: Throwable) { }")
        }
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
        // And the sound is made from the copy, not asked of the source again.
        has(text, "meeting.audioFile?.let { Uri.fromFile(AudioStore.fileFor(context, it)) } ?: uri")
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
        // Nor does one that is there: the wait is another thread's.
        has(body(text, "classifyAndStart"), "Thread { val files = uris.map { u -> val asked = SourceFile.named(")
        has(body(text, "beginImport"), "Thread { val length = if (ask) SourceFile.lengthMs(")
        assertTrue(body(text, "onDestroy").trimStart('{', ' ', '\n').startsWith("closed = true"))
    }

    /**
     * Cancel ends a wait at once only when it gets as far as the step: each
     * is started with the Cancel it was asked with, and whoever asks, from
     * the screen and the service down, hands on the one of its own run.
     */
    @Test
    fun cancelReachesEveryStep() {
        val starts = importPath.values.flatMap { starts(it) }
        assertEquals(7, starts.size)
        for (start in starts) assertEquals(start, "cancelled", start.substringBefore(','))

        val screen = importPath.getValue("ImportActivity.kt")
        val service = importPath.getValue("ImportService.kt")
        val queue = importPath.getValue("ImportQueue.kt")
        val importer = importPath.getValue("AudioFileImporter.kt")
        val asked = listOf(
            screen to "SourceFile.named(this, u) { abandoned || closed }",
            screen to "SourceFile.lengthMs(this, file.uri) { abandoned || closed }",
            screen to
                "SubtitleFiles.import(app, file.uri, file.name, maxBytes, maxLines) { run.cancelled }",
            service to "extractor.planFor(this, uri) { cancelled }",
            service to "extractor.extract(this, uri, keep, out, { cancelled })",
            queue to "VideoAudioExtractor.planFor(app, uri, cancelled)",
            queue to "VideoAudioExtractor.extract(app, uri, keep, sound, cancelled)",
            queue to "SourceFile.copy(app, uri, copy, cancelled)",
            importer to "SourceFile.lengthMs(context, file, cancelled)",
            importer to "SourceFile.copy(context, uri, work, cancelled)",
            importer to "cancelled = cancelled, startUs = seekUs,"
        )
        for ((text, call) in asked) has(text, call)
        // Those are all that ask, the last being SourceFile.decode's.
        val asking = Regex(
            """\b(SourceFile|(VideoAudioE|e)xtractor|SubtitleFiles)\.""" +
                """(named|lengthMs|copy|decode|planFor|extract|import)\("""
        )
        assertEquals(asked.size, importPath.values.sumOf { asking.findAll(it).count() })

        // And on the way there. A batch is also stopped by "Cancel all" on
        // one of its files.
        has(
            screen,
            "JobGate.requestImport( this, uri, name, modelKey, cancelled = { abandoned },",
            "ImportQueue.stageAndQueue( this, uri, name, modelKey, { abandoned },"
        )
        has(calls(screen, "ImportQueue.stageBatch").single(), "cancelled = { run.cancelled },")
        // The button itself, before anything was handed to the service.
        has(screen, "else -> { abandoned = true batch?.cancelled = true finish()")
        has(
            calls(service, "AudioFileImporter(this, settings).import").single(),
            "cancelled = { cancelled }"
        )
        has(
            importPath.getValue("JobGate.kt"),
            "context, uri, sourceName, modelKey, cancelled, language, onQueued )"
        )
        has(body(queue, "stageAndQueue"), "stage(app, uri, sourceName, modelKey, cancelled, language)")
        has(
            body(queue, "stageBatch"), "val stopped = { cancelled() || batchId in stoppedBatches }",
            "stage( app, file.uri, file.sourceName, modelKey, stopped, language,"
        )
        val captions = importPath.getValue("SubtitleFiles.kt")
        has(body(captions, "import"), "importFile(app, uri, fileName, maxBytes, maxLines, cancelled)")
        has(body(captions, "importFile"), "read(app, uri, SubtitleImport.MAX_BYTES.toLong(), cancelled)")
    }

    /** What a wait that Cancel ended gives back is no answer, and nothing big is started after it. */
    @Test
    fun aCancelledWaitEndsItsFileAsCancelled() {
        val nothingKept = "throw AudioFileImporter.ImportException(" +
            "getString(R.string.import_cancelled_nothing_kept))"
        has(
            body(importPath.getValue("ImportService.kt"), "extractSound"),
            "planFor(this, uri) { cancelled } if (cancelled) { $nothingKept }",
            "if (cancelled) { out.delete() $nothingKept }"
        )
        has(
            body(importPath.getValue("ImportQueue.kt"), "stage"),
            "Extract.FAILED -> if (cancelled()) return Result.CANCELLED",
            "ForeignSource.End.Cancelled -> ImportSpace.End.CANCELLED",
            "if (end == ImportSpace.End.CANCELLED || cancelled()) { work.delete() Result.CANCELLED }"
        )
        has(
            importPath.getValue("AudioFileImporter.kt"),
            "ForeignSource.End.Cancelled -> copyStop = ImportSpace.End.CANCELLED",
            "when (copyStop) { ImportSpace.End.CANCELLED -> throw ImportException("
        )
        has(body(importPath.getValue("SourceFile.kt"), "decode"), "End.Cancelled -> -1L")
        val captions = importPath.getValue("SubtitleFiles.kt")
        has(body(captions, "read"), "ForeignSource.End.Cancelled -> CANCELLED")
        has(body(captions, "importFile"), "if (bytes === CANCELLED) return Outcome.Cancelled")
        // A screen that was left, or whose Cancel was pressed, starts nothing.
        val screen = importPath.getValue("ImportActivity.kt")
        for (name in listOf("classifyAndStart", "beginImport")) {
            has(body(screen, name), "runOnUiThread { if (isFinishing || isDestroyed) return@runOnUiThread")
        }
        for (name in listOf("startImport", "runBatch")) {
            assertTrue(name, flat(body(screen, name)).startsWith("{ if (abandoned) return started = true"))
        }
    }

    /**
     * What shows that a source still answers, and what ends a step that is
     * stuck in one: without these a long copy would be given up while its
     * bytes still come, or a stuck one would stay open and go on asking.
     */
    @Test
    fun aStepSaysWhenItsSourceMovesAndCanBeEnded() {
        val opener = importPath.getValue("MediaOpen.kt")
        has(body(opener, "open"), "val signal = step?.let { CancellationSignal() }")
        has(body(opener, "stream"), "Opened(step?.watch(input) ?: input, length)")
        val source = importPath.getValue("SourceFile.kt")
        has(body(source, "lengthMs"), "{ step -> statedLength(app, uri, step) }")
        has(body(source, "copy"), "{ step -> copyInto(work, app, uri, step) { step.stopped } }")
        has(
            body(source, "displayName"),
            "step.ifStuck { signal.cancel() }", "query(uri, null, null, null, null, signal)"
        )
        // The name and the type are two questions, and may each fail alone.
        has(
            body(source, "named"),
            "val name = ImportIntake.guarded<String?>(null) { displayName(app, uri, step) } step.check() " +
                "Named(name, ImportIntake.guarded<String?>(null) { app.contentResolver.getType(uri) })"
        )
        has(
            body(importPath.getValue("VideoAudioExtractor.kt"), "remux"),
            "MediaOpen.into(extractor, context, uri, step) step.check()",
            "extractor.readSampleData(buffer, 0) step.moved()",
            "extractor.advance() step.check()"
        )
        has(importPath.getValue("AudioFileDecoder.kt"), "Long = Reader(context, uri, step).use {")
        // What the decoder brings is handed over: it is the worker's to use.
        has(
            body(source, "decode"),
            "take = { if (it.pcm != null) onPcm(it.pcm) else onProgress(it.percent) }",
            "onPcm = { step.give(Decoded(it, 0)) }, onProgress = { step.give(Decoded(null, it)) }, " +
                "cancelled = { step.stopped }, step = step )"
        )
    }

    /**
     * Asking an app again that stopped answering would wait as long once
     * more, with everything behind the file. So its file ends there.
     */
    @Test
    fun aSourceThatStoppedAnsweringIsNotAskedAgain() {
        val extractor = importPath.getValue("VideoAudioExtractor.kt")
        has(body(extractor, "planFor"), "End.Silent -> return null")
        has(body(extractor, "extract"), "ok -> Extract.DONE end === End.Silent -> Extract.SILENT")

        val stage = body(importPath.getValue("ImportQueue.kt"), "stage")
        has(
            stage,
            "VideoAudioExtractor.planFor(app, uri, cancelled) ?: return Result.SILENT",
            "Extract.SILENT -> return Result.SILENT",
            "is ForeignSource.End.Failed, ForeignSource.End.Silent -> { copy.delete() " +
                "return if (copied === ForeignSource.End.Silent) Result.SILENT else Result.FAILED }"
        )
        // Counted as being copied for that long, wherever it returned.
        assertTrue(stage, flat(stage).startsWith("{ staging.incrementAndGet() "))
        assertTrue(stage, flat(stage).endsWith("} finally { staging.decrementAndGet() } }"))
        // Whatever became of one file of a batch, the next has its turn.
        has(
            body(importPath.getValue("ImportQueue.kt"), "stageBatch"),
            "results.add(result) if (result == Result.QUEUED) main.post { JobGate.drain(app) } } " +
                "stoppedBatches.remove(batchId)"
        )

        val silent =
            "throw AudioFileImporter.ImportException(getString(R.string.import_source_silent))"
        has(
            body(importPath.getValue("ImportService.kt"), "extractSound"),
            "if (keep == null) { $silent }", "Extract.SILENT) { $silent }"
        )

        // The importer learns of it from the length or from the copy.
        has(
            importPath.getValue("AudioFileImporter.kt"),
            "ForeignSource.End.Silent -> { sourceSilent = true -1L }",
            "lengthOf(staged?.let { Uri.fromFile(it) } ?: uri)",
            "} else if (!sourceSilent) { val work =",
            "ForeignSource.End.Silent -> sourceSilent = true",
            "if (copyStop != null || sourceSilent) -1L else lengthOf(decodeUri)",
            "if (sourceSilent) { throw ImportException( " +
                "context.getString(com.meetily.mobile.R.string.import_source_silent) ) }"
        )
        has(
            body(importPath.getValue("SourceFile.kt"), "decode"),
            "End.Silent -> throw IOException(context.getString(R.string.import_source_silent))"
        )
        val captions = importPath.getValue("SubtitleFiles.kt")
        has(body(captions, "read"), "ForeignSource.End.Silent -> SILENT")
        has(body(captions, "importFile"), "if (bytes === SILENT) return Outcome.Silent")

        val screen = importPath.getValue("ImportActivity.kt")
        has(
            body(screen, "classifyAndStart"),
            "val name = displayName(u, said?.name) if (asked === ForeignSource.End.Silent) { " +
                "Picked(u, name, ImportBatch.Kind.UNSUPPORTED, silent = true) } else { " +
                "Picked(u, name, ImportBatch.kindOf(said?.type ?: sharedType, name)) }",
            "if (only != null && only.silent) { refuseUnreadable() }"
        )
        has(
            body(screen, "beginImport"),
            "if (length === ForeignSource.End.Silent) { refuseUnreadable() return@runOnUiThread }"
        )
        has(
            body(screen, "runBatch"),
            "if (file.silent) outcomes[i] = Outcome.Queued(ImportQueue.Result.SILENT)",
            "is SubtitleFiles.Outcome.Silent -> outcomes[i] = Outcome.Queued(ImportQueue.Result.SILENT)"
        )
    }

    /**
     * Trying again would end the same way: a cloud app that hands a file over
     * only once all of it has arrived needs as long again. So the user reads
     * what happened and what to do instead, wherever the file was given up,
     * and where there is room to read it.
     */
    @Test
    fun aFileWhoseAppDidNotAnswerIsSaidWithWhatToDo() {
        val texts = File(main, "../../../../res/values/strings_import.xml").readText()
        fun said(name: String): String = texts.substringAfter("<string name=\"$name\">", "").substringBefore("</string>")
        assertEquals(
            "the app the file comes from did not answer in time. " +
                "Save the file on this phone first, then import it. " +
                "If that fails the same way, restart the phone.",
            said("import_source_silent")
        )
        val several = said("import_batch_left_silent")
        assertTrue(several, several.contains("did not answer in time: %1\$s. Save them on this phone first"))
        // While as many as may be stuck are, a file saved on this phone is
        // refused too: the picker it comes from is another app.
        assertTrue(several, several.endsWith(" If that fails the same way, restart the phone."))
        // The words for a file that cannot be read are the caption files' only.
        assertEquals(
            setOf("SubtitleFiles.kt"),
            importPath.filterValues { it.contains("R.string.import_sub_unreadable") }.keys
        )

        val screen = importPath.getValue("ImportActivity.kt")
        val one = flat(body(screen, "refuseUnreadable"))
        assertTrue(one, one.contains("getString(R.string.import_failed, getString(R.string.import_source_silent))"))
        assertTrue(one, one.endsWith("} else { showSummary(text, offerSettings = false) } }"))
        // The service opens the one file of an ordinary import, so this is
        // where it is mostly said. The next queued import leaves it standing.
        has(
            body(screen, "onImportDone"),
            "!ImportService.isRecheck -> R.string.import_failed",
            "val text = getString(failed, error ?: getString(R.string.platform_error_unknown)) " +
                "if (failed == R.string.import_failed) { service?.removeObserver(this) " +
                "showSummary(text, offerSettings = false) } else { " +
                "Toast.makeText(this@ImportActivity, text, Toast.LENGTH_LONG).show() finish() }"
        )
        // It stands until it is closed, through a turn of the phone too, and
        // closing it closes the screen.
        val dialog = body(screen, "showSummary")
        has(dialog, "summary = text summaryOffersSettings = offerSettings ", ".setMessage(text)", ".showSecure()")
        assertTrue(
            dialog,
            flat(body(dialog.replace(".setOnDismissListener {", "fun dismissed() {"), "dismissed"))
                .endsWith("if (!isChangingConfigurations) { summary = null finish() } }")
        )
        has(
            body(screen, "onSaveInstanceState"),
            "summary?.let { outState.putString(STATE_SUMMARY, it) " +
                "outState.putBoolean(STATE_SUMMARY_SETTINGS, summaryOffersSettings) }"
        )
        has(
            body(screen, "onCreate"),
            "savedInstanceState?.getString(STATE_SUMMARY)?.let { " +
                "showSummary(it, savedInstanceState.getBoolean(STATE_SUMMARY_SETTINGS, false)) return }"
        )
        has(body(screen, "startImport"), "ImportQueue.Result.SILENT -> { refuseUnreadable() return@onQueued }")
        has(body(screen, "finishBatch"), "is Outcome.Queued -> { refuseUnreadable() return }")
        has(
            body(screen, "batchSummary"),
            "ImportQueue.Result.SILENT -> silent.add(file.name)",
            "if (silent.isNotEmpty()) lines.add(getString(R.string.import_batch_left_silent, names(silent)))"
        )
        // One line of a notification would leave out what to do.
        has(
            body(importPath.getValue("ImportService.kt"), "postCompletionNotification"),
            ".setContentText(error ?: \"\") " +
                ".setStyle(error?.let { NotificationCompat.BigTextStyle().bigText(it) })"
        )
    }

    /** What a copy, a remux or a decode left that did not get to the end is no recording. */
    @Test
    fun nothingCutShortIsKept() {
        val source = importPath.getValue("SourceFile.kt")
        val extractor = importPath.getValue("VideoAudioExtractor.kt")
        // The step deletes what it was given to write, however it ends.
        assertEquals(listOf("cancelled, work"), starts(body(source, "copy")))
        assertEquals(listOf("cancelled, out, onProgress"), starts(body(extractor, "extract")))
        has(
            body(extractor, "extract"),
            "end is End.Done && end.value && !cancelled() && readsBackAsAudio(out)",
            "if (!ok) out.delete()"
        )
        has(
            body(source, "copyInto"),
            "if (!ImportSpace.fits(src.length, meter.limit)) { ImportSpace.End.NO_SPACE }",
            "ImportSpace.copy(src.stream, out, meter, cancelled)"
        )
        has(
            importPath.getValue("AudioFileImporter.kt"),
            "is ForeignSource.End.Done -> if ( copied.value == ImportSpace.End.DONE && " +
                "work.length() > 0 && work.renameTo(audioCopy) ) { meeting.audioFile = audioCopy.name } " +
                "else { work.delete() if (copied.value != ImportSpace.End.DONE) copyStop = copied.value }",
            "is ForeignSource.End.Failed -> work.delete()",
            "ImportSpace.End.NO_SPACE -> throw ImportException("
        )
        // Nor does one stay because the phone filled up, or the process died:
        // until it is whole it has a name the clean-up knows (sweepStale).
        has(body(source, "copyInto"), "val meter = ImportSpace.meterFor(work.parentFile)")
        has(body(extractor, "extract"), "val meter = ImportSpace.meterFor(out.parentFile)")
        has(body(extractor, "remux"), "if (!meter.take(size)) return false")
        has(
            extractor,
            "VideoAudio.extractName(processToken, UUID.randomUUID().toString()), " +
                "VideoAudio.storedName(sourceName, keep) )",
            "VideoAudio.extractName(processToken, UUID.randomUUID().toString()), sourceName )"
        )
        val queue = importPath.getValue("ImportQueue.kt")
        has(
            body(queue, "stage"),
            "Extract.NO_SPACE -> return Result.NO_SPACE",
            "newWorkFile(app, sourceName).also { copy -> partial = copy end = when (",
            "is ForeignSource.End.Done -> copied.value",
            "if (end == ImportSpace.End.NO_SPACE) { work.delete() Result.NO_SPACE }",
            "if (!work.renameTo(kept)) { work.delete() return Result.FAILED }",
            "catch (_: Throwable) { partial?.delete() Result.FAILED }"
        )
        // Words made from a part would read as all of them.
        has(body(source, "decode"), "is End.Failed -> throw end.error")
        has(
            body(importPath.getValue("SubtitleFiles.kt"), "read"),
            "if (total > limit) return@run TOO_LARGE",
            "is ForeignSource.End.Failed -> null"
        )
    }

    /** An answer that did come is used: the name, the length, what the file holds, how far a step is. */
    @Test
    fun whatASourceAnswersIsUsed() {
        val source = importPath.getValue("SourceFile.kt")
        has(body(source, "decode"), "is End.Done -> end.value")
        val extractor = importPath.getValue("VideoAudioExtractor.kt")
        has(body(extractor, "planFor"), "is End.Done -> end.value")
        has(body(extractor, "remux"), "lastPercent = percent step.give(percent)")
        has(body(importPath.getValue("MediaOpen.kt"), "stream"), "val length = afd.length")
        has(body(importPath.getValue("SubtitleFiles.kt"), "read"), "is ForeignSource.End.Done -> end.value")
        has(importPath.getValue("AudioFileImporter.kt"), "is ForeignSource.End.Done -> end.value")
        val screen = importPath.getValue("ImportActivity.kt")
        has(body(screen, "classifyAndStart"), "val said = (asked as? ForeignSource.End.Done)?.value")
        has(
            body(screen, "beginImport"),
            "val durationMs = (length as? ForeignSource.End.Done)?.value?.coerceAtLeast(0L) ?: 0L"
        )
    }

    /** What is Recap's own already is read directly, with all that was asked for. */
    @Test
    fun aFileOfRecapsOwnIsReadAsItIs() {
        val source = importPath.getValue("SourceFile.kt")
        has(
            body(source, "copy"),
            "return try { End.Done(copyInto(work, app, uri, null, cancelled)) } " +
                "catch (t: Throwable) { End.Failed(t) }"
        )
        assertEquals(
            "context, uri, onPcm, onProgress, cancelled, startUs, onStartUs",
            flat(calls(body(source, "decode"), "AudioFileDecoder.decode").first())
        )
        // A length that cannot be read is an unknown one.
        has(source, "} catch (_: Throwable) { -1L }")
    }
}
