package com.meetily.mobile.summarize

import com.meetily.mobile.R
import com.meetily.mobile.data.NameCleaner
import com.meetily.mobile.data.PlainLine
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.llm.LocalLlm
import com.meetily.mobile.llm.PromptShaping
import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointCertificate
import com.meetily.mobile.security.EndpointFailures
import com.meetily.mobile.security.EndpointGuard
import com.meetily.mobile.security.EndpointOrigin
import com.meetily.mobile.security.EndpointTrust
import com.meetily.mobile.security.EndpointUnreachableException
import com.meetily.mobile.security.LlmEndpointException
import com.meetily.mobile.security.LocalNetworkAccess
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.cert.X509Certificate

/**
 * Minimal OpenAI-compatible chat-completions client. Works with the same
 * providers the desktop app supports: Ollama (http://<host>:11434/v1),
 * Groq, OpenRouter, or any other /v1/chat/completions endpoint.
 *
 * Whoever calls decides once which engine answers and passes that on (an
 * [EngineRun]). Nothing in here asks the setting: a run of many requests
 * cannot move to another engine halfway.
 */
object LlmClient {

    fun summarize(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        transcript: String,
        notes: String,
        attendees: List<String> = emptyList(),
        highlights: List<String> = emptyList(),
        template: SummaryTemplate = SummaryTemplates.ALL.first()
    ): String {
        // Length is governed by the template's depth instructions (see
        // SummaryTemplates.effective), so no "be concise" here to fight it.
        // The output language travels in the template too, after its rules.
        val systemPrompt = "You are a meeting assistant. " + template.llmInstructions +
            " Be factual; incorporate the user's own notes and highlighted " +
            "moments where relevant." + ActionItems.LLM_INSTRUCTIONS

        val body = transcriptFor(transcript, NETWORK_TRANSCRIPT_CHARS, engine)
        val userContent = buildString {
            if (attendees.isNotEmpty()) {
                append("Meeting attendees: ")
                append(attendees.joinToString(", "))
                append("\n\n")
            }
            if (highlights.isNotEmpty()) {
                append("Moments the user highlighted as important:\n")
                for (h in highlights.take(40)) {
                    append("- ").append(h).append('\n')
                }
                append('\n')
            }
            append("Meeting transcript (lines may be prefixed with the speaker's name):\n")
            append(body)
            if (notes.isNotBlank()) {
                append("\n\nMy notes during the meeting:\n")
                append(notes.take(8_000))
            }
        }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userContent))

        return chat(baseUrl, apiKey, model, messages, localOnly, engine, payload = body)
    }

    /**
     * The transcript as it should go into a prompt.
     *
     * On-device it is passed WHOLE: LocalLlm map-reduces it (as the named
     * payload) to cover the full meeting in bounded passes. A network
     * endpoint gets a head+tail cut with an omission marker instead of the
     * old head-only `take()`, which silently dropped the end of any meeting
     * over about fifty minutes — the wrap-up, where decisions and owners
     * usually are.
     */
    private fun transcriptFor(transcript: String, networkChars: Int, engine: EngineRun): String =
        if (engine.onDevice) transcript
        else PromptShaping.excerpt(transcript, networkChars)

    private const val NETWORK_TRANSCRIPT_CHARS = 48_000

    /**
     * Transcript excerpt for a 3-6 word title. A title needs the gist, not
     * coverage, so no map-reduce: on-device that was several full passes to
     * produce a handful of words.
     */
    private const val TITLE_LOCAL_CHARS = 8_000
    private const val TITLE_NETWORK_CHARS = 20_000

    fun title(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        transcript: String,
        notes: String,
        /** OutputLanguage.clause for a title; "" leaves the prompt as it was. */
        languageClause: String = ""
    ): String {
        val messages = JSONArray()
            .put(
                JSONObject().put("role", "system").put(
                    "content",
                    "Generate a concise 3-6 word title for this meeting. " +
                        "Return ONLY the title text: no quotes, no trailing punctuation." +
                        languageClause
                )
            )
            .put(
                JSONObject().put("role", "user").put(
                    "content",
                    "Transcript:\n" + PromptShaping.excerpt(
                        transcript,
                        if (engine.onDevice) TITLE_LOCAL_CHARS else TITLE_NETWORK_CHARS
                    ) +
                        if (notes.isNotBlank()) "\n\nNotes:\n" + notes.take(3_000) else ""
                )
            )
        return titleFrom(chat(baseUrl, apiKey, model, messages, localOnly, engine, allowMapReduce = false))
    }

    /**
     * A model's [reply] as the title to keep: one plain line (PlainLine)
     * without the quotes it may come in, at most [TITLE_MAX_CHARS]. What a
     * model writes follows what it read, a transcript anyone in the meeting
     * could speak into; the title names the meeting everywhere, files
     * included, so no line break and no character that is not seen stays in
     * it. Pure; unit-tested.
     */
    internal fun titleFrom(reply: String): String =
        PlainLine.of(PlainLine.clean(reply).trim('"', '\''), TITLE_MAX_CHARS)

    private const val TITLE_MAX_CHARS = 80

    /**
     * What a model's reply gives as a line's speaker, as the name to
     * suggest: one plain line (NameCleaner), or null when it is no name,
     * that is empty, longer than any real one, or with a line break or a
     * colon in it. The transcript writes a name and a colon in front of what
     * was said, so with either inside, the rest of the name would read as
     * words somebody said. Pure; unit-tested.
     */
    internal fun speakerFrom(reply: String): String? {
        // A colon at the end is the transcript's own, copied along.
        val name = reply.trim().trimEnd(':', '\uFF1A')
        if (name.any { it in LINE_BREAKS || it == ':' || it == '\uFF1A' }) return null
        return NameCleaner.clean(name, Int.MAX_VALUE)
            .takeIf { it.isNotEmpty() && it.length <= NameCleaner.MAX_CHARS }
    }

    /** The line breaks of any script. */
    private const val LINE_BREAKS = "\n\r\u000B\u000C\u0085\u2028\u2029"

    /**
     * The names [suggested] by line, each as [speakerFrom] takes it, without
     * those it refuses. One of [known], the names the meeting has already,
     * stays as it is whatever it looks like, as long as it is one line.
     * Asked about every reply, and again before kept suggestions are shown:
     * a run of an earlier version kept them as the model wrote them. Pure;
     * unit-tested.
     */
    internal fun plainSpeakers(
        suggested: List<Pair<Int, String>>,
        known: List<String>
    ): List<Pair<Int, String>> {
        val names = known.filter { name -> name.none { it in LINE_BREAKS } }
            .mapTo(HashSet()) { it.lowercase() }
        return suggested.mapNotNull { (line, given) ->
            val name = given.trim()
            (if (name.lowercase() in names) name else speakerFrom(name))
                ?.takeIf { it.isNotBlank() }
                ?.let { line to it }
        }
    }

    /**
     * Content-based speaker attribution: asks the LLM to label untagged
     * transcript lines from conversational context (names addressed,
     * self-references, role cues). Already-tagged lines are shown as anchors
     * and must not be relabeled. Returns (lineIndex, speakerName) pairs.
     */
    /**
     * [suggestSpeakers] across the WHOLE transcript, in windows, with each
     * window's line numbers mapped back to absolute positions. [onWindow]
     * reports (index, total) for progress.
     *
     * A single call truncates the transcript at 48k characters, so on a long
     * meeting only its opening was ever attributed — silently, which is the
     * worst way for a feature to be incomplete. Windows also give the run
     * something real to report progress against.
     *
     * Lines that already carry a speaker travel with their window and keep
     * acting as the anchors the prompt relies on.
     */
    fun suggestSpeakersWindowed(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        lines: List<Pair<String, String?>>,
        attendees: List<String>,
        onWindow: ((Int, Int) -> Unit)? = null
    ): List<Pair<Int, String>> {
        // A labeled line is sent as "$i [$speaker]: ", so charge the label
        // too; the +8 in chapterWindows only covers the bare "$i: ".
        // On-device the window is held to a 4K model's (speakerCharBudget),
        // because the reply that answers it is not any longer on an 8K one.
        val windows = chapterWindows(
            lines.map { (text, speaker) ->
                text.length + (if (speaker.isNullOrBlank()) 0 else speaker.length + 3)
            },
            windowBudget(
                speakerSystemPrompt(attendees).length,
                if (engine.onDevice) speakerCharBudget(LocalLlm.charBudget()) else null
            )
        )
        val collected = mutableListOf<Pair<Int, String>>()
        for ((index, range) in windows.withIndex()) {
            onWindow?.invoke(index + 1, windows.size)
            val slice = lines.subList(range.first, range.last + 1)
            val part = suggestSpeakers(baseUrl, apiKey, model, localOnly, engine, slice, attendees)
            for ((line, name) in part) {
                // Checked against the WINDOW: the prompt numbered it from 0,
                // so a line past its end is a model error, and shifting it
                // would land it on a real line in the next window — where,
                // coming first, it would also beat that window's own answer.
                if (line in slice.indices) collected.add(range.first + line to name)
            }
        }
        return collected.distinctBy { it.first }
    }

    fun suggestSpeakers(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        lines: List<Pair<String, String?>>,
        attendees: List<String>
    ): List<Pair<Int, String>> {
        val systemPrompt = speakerSystemPrompt(attendees)
        val transcript = buildString {
            append("Transcript:\n")
            for ((i, line) in lines.withIndex()) {
                val (text, speaker) = line
                if (speaker.isNullOrBlank()) {
                    append("$i: $text\n")
                } else {
                    append("$i [$speaker]: $text\n")
                }
            }
        }.take(48_000)

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", transcript))

        val response = chat(baseUrl, apiKey, model, messages, localOnly, engine, allowMapReduce = false)
        val arr = parseJsonArray(response) ?: return emptyList()
        return try {
            val out = mutableListOf<Pair<Int, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val index = obj.optInt("line", -1)
                // A null is no name; read as text it would be the word "null".
                if (index >= 0 && !obj.isNull("speaker")) out.add(index to obj.optString("speaker", ""))
            }
            plainSpeakers(out, attendees + lines.mapNotNull { it.second })
        } catch (_: Exception) {
            // Malformed model output reads as "no confident suggestions",
            // not as an error.
            emptyList()
        }
    }

    /**
     * The JSON array in a model reply, or null when there is none.
     *
     * Anchors on "[{" so prose brackets ("[high-confidence]") can't hijack
     * the extraction, falling back to the first '[' for a bare "[]" answer.
     * A reply cut off mid-array by the reply budget has no closing ']'; it
     * is closed after its last complete object, so the attributions that
     * did finish are kept rather than the whole window reading as none.
     */
    internal fun parseJsonArray(response: String): JSONArray? {
        val start = response.indexOf("[{").takeIf { it >= 0 } ?: response.indexOf('[')
        if (start < 0) return null
        val end = response.lastIndexOf(']')
        if (end > start) {
            val whole = arrayOrNull(response.substring(start, end + 1))
            if (whole != null) return whole
            // Fall through: the ']' may belong to text inside a cut-off array.
        }
        val lastObject = response.lastIndexOf('}')
        if (lastObject <= start) return null
        return arrayOrNull(response.substring(start, lastObject + 1) + "]")
    }

    /**
     * [text] parsed as a JSON array, or null. The platform's parser takes a
     * call per level of nesting with no limit, so a reply nested thousands
     * deep, a few kilobytes, ended the thread with a StackOverflowError that
     * no caller's catch stops: refused before parsing (JsonNesting), and the
     * Error caught here as well.
     */
    private fun arrayOrNull(text: String): JSONArray? {
        if (!JsonNesting.within(text)) return null
        return try {
            JSONArray(text)
        } catch (_: Exception) {
            null
        } catch (_: StackOverflowError) {
            null
        }
    }

    /**
     * Characters of transcript per speaker/chapter window, given the fixed
     * prompt text that shares the context with it.
     *
     * [CHAPTER_WINDOW_CHARS] suits network models, but it is larger than the
     * on-device engine's whole prompt budget: every window lost its middle
     * fifth to trimming, and those lines were never attributed or chaptered.
     * Map-reduce is off for these calls, so the window itself has to fit —
     * with a margin, because a transcript tokenizes worse than the estimate.
     * On-device the budget is the selected model's on this phone (8K small
     * models get chapter windows about twice as long; speaker windows stay
     * at the 4K size, see [speakerCharBudget]); an endpoint's never moves.
     */
    private fun windowBudget(fixedChars: Int, engine: EngineRun): Int =
        windowBudget(fixedChars, if (engine.onDevice) LocalLlm.charBudget() else null)

    /**
     * The on-device prompt budget a speaker window may use, given the
     * selected model's [localCharBudget]: that budget, but never more than
     * a [SPEAKER_WINDOW_TOKENS] window's.
     *
     * A speaker reply is one JSON object per attributed line, about 15
     * tokens each, and every on-device reply is capped at the same 700
     * tokens whatever the window: about 45 attributions per window. That
     * cap was already reached at 4K (see [parseJsonArray]'s cut-off array).
     * A window twice as long would hold twice the lines with no more room
     * to answer them, so a meeting would get half as many attributions,
     * the rest of each window silently skipped. Chapters answer with 2-8
     * entries, so they keep the wider window. A model whose window is
     * smaller than 4K still gets its own, smaller budget.
     * Pure; unit-tested.
     */
    fun speakerCharBudget(localCharBudget: Int): Int =
        minOf(localCharBudget, PromptShaping.charBudget(SPEAKER_WINDOW_TOKENS))

    /** The window, in tokens, the on-device speaker windows are sized for. */
    private const val SPEAKER_WINDOW_TOKENS = 4096

    /**
     * [windowBudget] given the on-device prompt budget [localCharBudget], or
     * null for a network endpoint, which always gets [CHAPTER_WINDOW_CHARS].
     * Pure; unit-tested.
     */
    fun windowBudget(fixedChars: Int, localCharBudget: Int?): Int =
        if (localCharBudget != null) {
            ((localCharBudget - fixedChars - 200) * 85 / 100).coerceAtLeast(2_000)
        } else {
            CHAPTER_WINDOW_CHARS
        }

    private fun speakerSystemPrompt(attendees: List<String>): String = buildString {
        append(
            "You attribute meeting transcript lines to speakers using conversational " +
                "context: names people address each other by, self-references like " +
                "\"I'll take that\", and role cues. Reply with ONLY a JSON array; each " +
                "element is {\"line\": <0-based line number>, \"speaker\": \"<name>\"}. " +
                "Include only lines you can attribute with high confidence; skip all " +
                "others. Lines that already show a speaker in [brackets] are ground " +
                "truth anchors — never relabel them."
        )
        if (attendees.isNotEmpty()) {
            append(" Use exactly these attendee names where possible: ")
            append(attendees.joinToString(", "))
            append(".")
        }
    }

    /** Characters per speaker/chapter window for network models; see [windowBudget]. */
    const val CHAPTER_WINDOW_CHARS = 11_000

    /**
     * Line ranges to send for chapter detection. A single call truncates to
     * the model's context, so a long meeting would only ever be chaptered at
     * its beginning; windowing covers the whole transcript. Pure — tested.
     */
    fun chapterWindows(
        lineLengths: List<Int>,
        budget: Int = CHAPTER_WINDOW_CHARS
    ): List<IntRange> {
        if (lineLengths.isEmpty()) return emptyList()
        val out = mutableListOf<IntRange>()
        var start = 0
        var used = 0
        for (i in lineLengths.indices) {
            // +8 covers the "123: " prefix and newline added per line.
            val cost = lineLengths[i] + 8
            if (used > 0 && used + cost > budget) {
                out.add(start..(i - 1))
                start = i
                used = 0
            }
            used += cost
        }
        out.add(start..(lineLengths.size - 1))
        return out
    }

    /**
     * Merges per-window chapter marks: sorts by line, drops duplicates and
     * marks closer together than [minGap] lines (window seams produce a
     * spurious chapter at every boundary). Pure — tested.
     */
    fun mergeChapterMarks(
        marks: List<Pair<Int, String>>,
        minGap: Int = 3
    ): List<Pair<Int, String>> {
        val sorted = marks.sortedBy { it.first }
        val out = mutableListOf<Pair<Int, String>>()
        for (mark in sorted) {
            val previous = out.lastOrNull()
            if (previous != null && mark.first - previous.first < minGap) continue
            out.add(mark)
        }
        return out
    }

    /**
     * [chapters] applied across the whole transcript in windows, with each
     * window's line numbers mapped back to absolute positions. [onWindow]
     * reports (index, total) for progress.
     */
    fun chaptersWindowed(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        lines: List<String>,
        onWindow: ((Int, Int) -> Unit)? = null
    ): List<Pair<Int, String>> {
        val windows = chapterWindows(
            lines.map { it.length }, windowBudget(CHAPTERS_PROMPT.length, engine)
        )
        val collected = mutableListOf<Pair<Int, String>>()
        for ((index, range) in windows.withIndex()) {
            onWindow?.invoke(index + 1, windows.size)
            val slice = lines.subList(range.first, range.last + 1)
            val part = chapters(baseUrl, apiKey, model, localOnly, engine, slice)
            for ((line, title) in part) {
                // Window-relative, as in suggestSpeakersWindowed.
                if (line in slice.indices) collected.add(range.first + line to title)
            }
        }
        return mergeChapterMarks(collected)
    }

    /**
     * Topic separation: asks the LLM to mark where new topics start in a
     * numbered transcript. Returns (lineIndex, chapterTitle) pairs sorted by
     * line; empty on unusable output (caller falls back to TopicChapters).
     */
    fun chapters(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        lines: List<String>
    ): List<Pair<Int, String>> {
        val systemPrompt = CHAPTERS_PROMPT
        val transcript = buildString {
            append("Transcript:\n")
            for ((i, line) in lines.withIndex()) {
                append(i).append(": ").append(line).append('\n')
            }
        }.take(48_000)

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", transcript))

        val response = chat(baseUrl, apiKey, model, messages, localOnly, engine, allowMapReduce = false)
        val arr = parseJsonArray(response) ?: return emptyList()
        return try {
            val out = mutableListOf<Pair<Int, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val index = obj.optInt("line", -1)
                val title = PlainLine.of(obj.optString("title", ""), CHAPTER_MAX_CHARS)
                // A null is no title either.
                if (index >= 0 && title.isNotEmpty() && !obj.isNull("title")) {
                    out.add(index to title)
                }
            }
            out.sortedBy { it.first }.distinctBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** A chapter's title is kept at this length (MeetingDetailActivity.detectTopics). */
    private const val CHAPTER_MAX_CHARS = 60

    private const val CHAPTERS_PROMPT =
        "You split a meeting transcript into topical chapters. Reply with " +
            "ONLY a JSON array; each element is {\"line\": <0-based line " +
            "number where the topic starts>, \"title\": \"<2-5 word " +
            "chapter title>\"}. The first chapter must start at line 0. " +
            "Mark only clear topic shifts — typically 2 to 8 chapters for " +
            "a full meeting."

    fun ask(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        transcript: String,
        notes: String,
        summary: String,
        attendees: List<String>,
        /** The questions asked before this one, failed ones included: only answers are sent. */
        history: List<QaEntry>,
        question: String,
        /** OutputLanguage.clause for an answer; "" leaves the prompt as it was. */
        languageClause: String = "",
        /** The screen that asks; see LocalLlm.chat. */
        reader: String? = null
    ): String {
        // On-device the whole transcript is the map-reduce payload (cached per
        // transcript, so follow-up questions skip the condensing).
        val body = transcriptFor(transcript, 40_000, engine)
        val messages = askMessages(
            engine.onDevice, body, notes, summary, attendees, history, question, languageClause
        )
        return chat(baseUrl, apiKey, model, messages, localOnly, engine, payload = body, reader = reader)
    }

    /**
     * The messages of [ask], with the transcript as [body] in the first one
     * and everything that changes from question to question after it, so
     * that the on-device engine can reuse what it read for the last one.
     * Pure; unit-tested.
     */
    internal fun askMessages(
        onDevice: Boolean,
        body: String,
        notes: String,
        summary: String,
        attendees: List<String>,
        history: List<QaEntry>,
        question: String,
        languageClause: String
    ): JSONArray {
        // Held shorter on-device: they share a far smaller window with the
        // transcript, or with the notes condensed from it.
        val sideChars = if (onDevice) 3_000 else 6_000
        val systemPrompt = buildString {
            append(
                "You answer questions about one specific meeting, using ONLY the meeting " +
                    "content below. If the answer is not in the meeting, say so briefly. " +
                    "Be concise." + languageClause + "\n\n"
            )
            if (attendees.isNotEmpty()) {
                append("Attendees: ").append(attendees.joinToString(", ")).append("\n\n")
            }
            if (summary.isNotBlank()) {
                append("Summary:\n").append(summary.take(sideChars)).append("\n\n")
            }
            append("Transcript (lines may be prefixed with the speaker's name):\n")
            append(body)
            if (notes.isNotBlank()) {
                append("\n\nUser's notes:\n").append(notes.take(sideChars))
            }
        }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
        for (entry in history.filter { it.isAnswer }.takeLast(3)) {
            messages.put(JSONObject().put("role", "user").put("content", entry.question))
            messages.put(JSONObject().put("role", "assistant").put("content", entry.answer))
        }
        return messages.put(JSONObject().put("role", "user").put("content", question))
    }

    /**
     * Answers a question against several meetings at once. Each context block
     * is (label, content) where the label carries the meeting title + date;
     * the model is instructed to cite which meeting each claim came from.
     */
    fun askLibrary(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        contextBlocks: List<Pair<String, String>>,
        question: String,
        /** The screen that asks; see LocalLlm.chat. */
        reader: String? = null
    ): String {
        val instructions =
            "You answer questions using ONLY the meeting records below. " +
                "Cite the meeting (by its title and date) for every claim, " +
                "e.g. (Team sync, Jul 3). If the records don't contain the " +
                "answer, say so briefly. Be concise.\n"
        val perBlock = perBlockChars(
            contextBlocks, instructions.length + question.length, 30_000, 4_000, engine
        )
        val systemPrompt = instructions + records(contextBlocks) { blockText(it, perBlock, engine) }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", question))
        return chat(baseUrl, apiKey, model, messages, localOnly, engine, reader = reader)
    }

    /**
     * The records of a multi-meeting prompt (Ask your library, the brief,
     * the digest): each of [blocks] under its "=== MEETING: label ===" line,
     * its content cut by [cut].
     *
     * A label is put on one line, and label and content go through
     * [recordText], so the only lines that read as a record's label are the
     * ones written here: a title or a transcript line cannot open what the
     * model would take for another meeting's record and have its words
     * cited to that meeting. Pure; unit-tested.
     */
    internal fun records(
        blocks: List<Pair<String, String>>,
        cut: (String) -> String
    ): String = buildString {
        for ((label, content) in blocks) {
            append("\n=== MEETING: ").append(recordText(PlainLine.clean(label))).append(" ===\n")
            append(recordText(cut(content))).append('\n')
        }
    }

    /**
     * [text] as it goes inside a multi-meeting prompt. In a run of three or
     * more "=" (or of the characters that pass for it, with or without
     * characters that are not seen between them) every second one becomes a
     * space, so nothing in it reads "===". The text never gets longer, so a
     * record cut to its share of the window still fits it. Pure; unit-tested.
     */
    internal fun recordText(text: String): String = MARKER_RUN.replace(text) { run ->
        val out = StringBuilder(run.value.length)
        var count = 0
        for (ch in run.value) {
            if (ch !in MARKER_CHARS) continue
            out.append(if (count % 2 == 0) ch else ' ')
            count++
        }
        out
    }

    /** "=" and its look-alikes: fullwidth, small, box-drawing double line. */
    private const val MARKER_CHARS = "=\uFF1D\uFE66\u2550"
    private val MARKER_RUN = Regex("(?:[$MARKER_CHARS]\\p{Cf}*){3,}")

    /**
     * Granola-style note enhancement: expands the user's rough in-meeting
     * notes into complete notes, using the transcript for the details the
     * user didn't have time to type. The user's structure and voice win;
     * the transcript only fills in.
     */
    fun enhanceNotes(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        notes: String,
        transcript: String,
        /** OutputLanguage.clause for notes; "" leaves the prompt as it was. */
        languageClause: String = ""
    ): String {
        val systemPrompt =
            "You polish a user's rough meeting notes into complete notes, using the " +
                "meeting transcript as context. Keep the user's structure, ordering, " +
                "and voice — expand their bullets, never replace them with your own " +
                "outline. Complete half-sentences, expand abbreviations, and fill in " +
                "the specifics the transcript provides (names, numbers, dates, " +
                "decisions). Where the transcript adds real substance to one of the " +
                "user's points, add a short indented sub-bullet. Keep Markdown " +
                "formatting; preserve checklist lines (- [ ] / - [x]) as checklists. " +
                "Never invent content found in neither the notes nor the transcript. " +
                "Reply with ONLY the enhanced notes." + languageClause
        // Only the transcript is condensable: the user's notes are what is
        // being enhanced, and must reach the final pass verbatim.
        val body = transcriptFor(transcript, NETWORK_TRANSCRIPT_CHARS, engine)
        val userContent = buildString {
            append("My rough notes:\n")
            append(notes.take(8_000))
            append("\n\nMeeting transcript (lines may be prefixed with the speaker's name):\n")
            append(body)
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userContent))
        return chat(baseUrl, apiKey, model, messages, localOnly, engine, payload = body)
    }

    /**
     * Live "catch me up": a terse mid-meeting summary a late joiner can scan.
     * Map-reduce is off and the input pre-trimmed to the most recent stretch,
     * so the on-device engine answers in one pass — this runs while the
     * meeting is still happening and latency matters more than coverage.
     */
    fun catchUp(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        transcript: String
    ): String {
        val systemPrompt =
            "A meeting is in progress and the user needs to catch up fast. From the " +
                "transcript so far, reply with 4-8 short bullets: the CURRENT topic " +
                "first, then key decisions, open questions, and action items so far. " +
                "Terse lines, no preamble, no headings."
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(
                JSONObject().put("role", "user").put(
                    "content",
                    "Transcript so far (most recent last):\n" + transcript.takeLast(9_000)
                )
            )
        return chat(baseUrl, apiKey, model, messages, localOnly, engine, allowMapReduce = false)
    }

    /**
     * Pre-meeting brief for a recurring series: what happened last time and
     * what to walk in ready for. Blocks as in [askLibrary], newest first.
     */
    fun preBrief(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        seriesName: String,
        contextBlocks: List<Pair<String, String>>
    ): String {
        val instructions =
            "You prepare the user for the upcoming \"" +
                recordText(PlainLine.of(seriesName, 120)) +
                "\" meeting using records of its past occurrences below. " +
                "Structure the brief as:\n" +
                "LAST TIME — the key outcomes of the most recent occurrence.\n" +
                "OPEN ITEMS — unresolved action items and questions, grouped by owner.\n" +
                "SUGGESTED AGENDA — 3-5 concrete items to raise today.\n" +
                "Use only the records; be specific and concise.\n"
        val perBlock = perBlockChars(contextBlocks, instructions.length + 40, 28_000, 3_000, engine)
        val systemPrompt = instructions + records(contextBlocks) { blockText(it, perBlock, engine) }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(
                JSONObject().put("role", "user")
                    .put("content", "Write my pre-meeting brief.")
            )
        return chat(baseUrl, apiKey, model, messages, localOnly, engine)
    }

    /** Weekly digest across several meetings; blocks as in [askLibrary]. */
    fun digest(
        baseUrl: String,
        apiKey: String,
        model: String,
        localOnly: Boolean,
        engine: EngineRun,
        contextBlocks: List<Pair<String, String>>
    ): String {
        val instructions =
            "You write a concise weekly digest of the user's meetings from the " +
                "records below. Structure it as:\n" +
                "THEMES — the 2-4 threads that ran through the week.\n" +
                "DECISIONS — what was decided, citing the meeting title.\n" +
                "OPEN ACTION ITEMS — grouped by owner.\n" +
                "WORTH REVISITING — unresolved questions or follow-ups to schedule.\n" +
                "Use only the records; be specific and skip empty sections.\n"
        val perBlock = perBlockChars(contextBlocks, instructions.length + 40, 28_000, 3_000, engine)
        val systemPrompt = instructions + records(contextBlocks) { blockText(it, perBlock, engine) }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(
                JSONObject().put("role", "user")
                    .put("content", "Write my weekly meeting digest.")
            )
        return chat(baseUrl, apiKey, model, messages, localOnly, engine)
    }

    /**
     * Characters each meeting record may use in a multi-meeting prompt
     * (Ask Library, brief, digest).
     *
     * On-device these prompts are sent in ONE pass with every block cut to
     * fit, rather than map-reduced: condensing treated the instructions, the
     * "=== MEETING ===" labels and the required structure as transcript, so
     * citations and format were lost, and the passes cost minutes. Callers
     * put the densest material (matching moments, the summary) first, so a
     * block's head carries the most per character.
     * [fixedChars] is the instruction and question text sharing the window;
     * the margin allows for a transcript tokenizing worse than the estimate.
     */
    private fun perBlockChars(
        blocks: List<Pair<String, String>>,
        fixedChars: Int,
        networkTotal: Int,
        networkFloor: Int,
        engine: EngineRun
    ): Int = perBlockChars(
        blocks, fixedChars, networkTotal, networkFloor,
        if (engine.onDevice) LocalLlm.charBudget() else null
    )

    /**
     * [perBlockChars] given the on-device prompt budget [localCharBudget]
     * (the selected model's on this phone), or null for a network endpoint,
     * whose share depends only on [networkTotal] and [networkFloor].
     * Pure; unit-tested.
     */
    fun perBlockChars(
        blocks: List<Pair<String, String>>,
        fixedChars: Int,
        networkTotal: Int,
        networkFloor: Int,
        localCharBudget: Int?
    ): Int {
        val count = blocks.size.coerceAtLeast(1)
        if (localCharBudget == null) {
            return (networkTotal / count).coerceAtLeast(networkFloor)
        }
        val labels = blocks.sumOf { it.first.length + 20 }
        return ((localCharBudget * 85 / 100 - fixedChars - labels) / count)
            .coerceAtLeast(300)
    }

    /**
     * One record cut to [perBlock]. On-device the share is small, so it keeps
     * head AND tail: the head carries the summary, the tail the open action
     * items and highlights that a head-only cut would drop first.
     */
    private fun blockText(content: String, perBlock: Int, engine: EngineRun): String =
        if (engine.onDevice) PromptShaping.excerpt(content, perBlock)
        else content.take(perBlock)

    private fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        localOnly: Boolean,
        engine: EngineRun,
        allowMapReduce: Boolean = true,
        /** The transcript text inside [messages]; see LocalLlm.chat. */
        payload: String? = null,
        reader: String? = null
    ): String {
        // On-device: no endpoint, no socket. Returns before EndpointGuard
        // because llama.cpp answers over JNI and never opens one.
        if (engine.onDevice) {
            return LocalLlm.chat(messages, allowMapReduce, payload, reader)
        }
        return endpointChat(baseUrl, apiKey, model, messages, localOnly, engine)
    }

    /**
     * Stops a run whose endpoint is no longer the one chosen in Settings
     * (EngineRun.maySend), with a sentence that may be saved.
     */
    private fun requireStillChosen(engine: EngineRun, baseUrl: String) {
        if (engine.maySend(baseUrl)) return
        val text = EndpointTrust.text(R.string.endpoint_failed_changed)
        throw LlmEndpointException(text, text)
    }

    /**
     * One request to the configured endpoint.
     *
     * Everything that can go wrong after [EndpointGuard.vet] leaves as an
     * EndpointFailure, whose saved text is fixed wording with the host at
     * most (see EndpointFailure); the screens that save or notify use only
     * that. An error's own message, which can quote the API key, the
     * address in full or the server's words, never reaches a meeting.
     */
    private fun endpointChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        localOnly: Boolean,
        engine: EngineRun
    ): String {
        // Before anything else, a lookup of the host included.
        requireStillChosen(engine, baseUrl)
        val vetted = EndpointGuard.vet(baseUrl, localOnly)
        val host = vetted.host
        // What the handlers below need is declared here, before the try.
        // An https address on this phone or at a private IP literal can
        // carry a server certificate approved in Settings
        // (EndpointCertificate).
        val approvable = vetted.scheme == "https" && EndpointCertificate.approvable(host)
        var approved: X509Certificate? = null
        var pinned = vetted.pinned
        var constrained = pinned.isNotEmpty()
        val progress = Progress()
        // Made before the try, not in the handlers below: an
        // OutOfMemoryError is caught with the heap nearly full, and a
        // handler that allocates can throw a second one, which no caller's
        // catch stops.
        val tooLarge = EndpointTrust.text(R.string.endpoint_failed_too_large, host)
            .let { LlmEndpointException(it, it) }
        val unusable = EndpointTrust.text(R.string.endpoint_failed_other, host)
            .let { LlmEndpointException(it, it) }
        try {
            val origin = EndpointOrigin.parse(baseUrl) ?: throw unusable
            // Refusals leave here, before any socket.
            val admission = EndpointTrust.admit(origin, vetted, apiKey)
            // Null for any host but localhost or a private IP literal;
            // refused when a stored approval cannot be read.
            approved = EndpointTrust.approvedCertificate(origin)
            if (approved != null && pinned.isEmpty()) {
                // Local-only AI is off, so vet() pinned nothing. An approved
                // certificate is used only with the address pin, and the
                // addresses come from the host's text, with no lookup.
                pinned = EndpointCertificate.addressesOf(host)
                constrained = true
            }
            val bearer = if (admission.sendKey) apiKey else ""
            if (!EndpointApproval.isValidKey(bearer)) throw keyFailure()
            val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("temperature", 0.3)
            return exchange(
                endpoint, body, bearer, constrained, pinned, approved, vetted, admission, progress
            ) { requireStillChosen(engine, baseUrl) }
        } catch (e: Exception) {
            val expired = progress.expired
            val refused = if (expired || progress.verified) {
                null
            } else {
                certificateFailure(e, host, approvable, approved != null)
            }
            throw refused ?: typedFailure(e, host, expired, DEADLINE_MIN)
        } catch (_: OutOfMemoryError) {
            // An Error passes every caller's catch, and the process with a
            // recording in it would end with it. The connection, and with it
            // every buffer of the reply, was only in exchange's frame, gone
            // by now (see RequestDeadline.cancel). What this cannot stop:
            // the platform reads the status line, the headers and each
            // chunk-size line of a reply into one buffer with no limit of
            // its own, before any of this code sees a character, and while
            // that buffer grows another thread can be the one that runs out.
            throw tooLarge
        } catch (_: StackOverflowError) {
            throw unusable
        }
    }

    /** What [exchange] leaves for [endpointChat]'s handlers. */
    private class Progress {
        /**
         * The handshake, and for an approved certificate the check that it
         * is the one presented, passed: from here a failure no longer means
         * that nothing was sent.
         */
        @Volatile
        var verified = false

        /** The deadline ended the request. */
        @Volatile
        var expired = false
    }

    /**
     * Sends [body] to [endpoint] on a connection of its own and reads the
     * answer. The connection exists only in this frame and is disconnected
     * here, whatever happens, so once a failure has left nothing still
     * reaches the platform's buffers for it, the reply's included.
     * [beforeSending] is the last thing done before the body is written, and
     * throws when it must not be.
     */
    private fun exchange(
        endpoint: String,
        body: JSONObject,
        bearer: String,
        constrained: Boolean,
        pinned: List<java.net.InetAddress>,
        approved: X509Certificate?,
        vetted: EndpointGuard.Vetted,
        admission: EndpointTrust.Admission,
        progress: Progress,
        beforeSending: () -> Unit
    ): String {
        // A constrained endpoint (http, or https with Local-only on) was
        // vetted as private, so it is connected to DIRECTLY. Through the
        // system or Wi-Fi proxy, a cleartext request — transcript and API key
        // — went to the proxy host, which the guard never looked at; and
        // https failed outright, because the pin saw the proxy's address.
        // Cloud endpoints keep the proxy: corporate networks may need it.
        //
        // An https address on this phone or at a private IP literal can
        // carry a server certificate approved in Settings
        // (EndpointCertificate). A request with one is always constrained,
        // also with Local-only AI off.
        val conn = (
            if (constrained) URL(endpoint).openConnection(java.net.Proxy.NO_PROXY)
            else URL(endpoint).openConnection()
            ) as HttpURLConnection
        val watch = RequestDeadline(DEADLINE_MIN * 60_000L) {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
        try {
            // Send to the address the guard approved, not to whatever the name
            // resolves to a second time on the way to the socket. Hostname
            // verification is untouched, and so is certificate validation
            // except that an approved certificate is its only anchor — see
            // PinnedAddressSocketFactory and EndpointCertificate.
            //
            // https only. Plain HttpURLConnection exposes no socket factory,
            // so a cleartext endpoint still does its own lookup; what protects
            // it is that vet() re-resolved and refused unless every answer was
            // private, which narrows the window to the moment between that
            // check and the connect rather than closing it. Cleartext is
            // already confined to the private network by the guard's first
            // rule, and the common local setups (an Ollama box at
            // http://192.168.x.y or http://localhost) are IP literals that
            // never touch DNS and so have no window at all.
            //
            // EndpointCertificate.select pins as described here, unchanged
            // when no certificate is approved; with one, the connection
            // trusts that certificate alone and is always pinned.
            EndpointCertificate.select(conn, pinned, approved)
            conn.requestMethod = "POST"
            // EndpointGuard vets the URL that was configured; it cannot vet
            // one the server picks afterwards. HttpURLConnection follows
            // redirects by default, so an approved endpoint could 302 the
            // request — transcript and all — anywhere it liked, and "local
            // only" would silently stop meaning anything. A redirect is not
            // something a chat-completions endpoint needs.
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            // The request is not streamed, so nothing arrives until the whole
            // reply is written, and this bounds prompt evaluation plus
            // generation together. A CPU-only home server routinely needs
            // more than three minutes for a long meeting; a private endpoint
            // gets the time, while cloud endpoints keep the shorter limit.
            // It limits each read; the deadline above limits the request.
            conn.readTimeout = if (constrained) PRIVATE_READ_TIMEOUT_MS else 180_000
            conn.doOutput = true
            for ((name, value) in REQUEST_HEADERS) conn.setRequestProperty(name, value)
            if (bearer.isNotEmpty()) {
                try {
                    conn.setRequestProperty("Authorization", "Bearer $bearer")
                } catch (_: IllegalArgumentException) {
                    // The platform's message quotes the header, key and
                    // all; it is dropped on purpose.
                    throw keyFailure()
                }
            }
            watch.start()
            // Connected on its own, so a server never reached at all is told
            // apart from one that answered badly or slowly. On Android 17, for
            // a build targeting it, a local server can be out of reach for
            // want of a permission (LocalNetworkAccess); the screens say so.
            try {
                conn.connect()
            } catch (e: java.io.IOException) {
                if (!LocalNetworkAccess.isReachabilityFailure(e)) throw e
                throw EndpointUnreachableException(
                    vetted.host, LocalNetworkAccess.hostKind(vetted.host, vetted.pinned), e
                )
            }
            // Nothing of the request is written yet: the server must have
            // presented the approved certificate itself.
            approved?.let {
                EndpointCertificate.requireApproved(conn as javax.net.ssl.HttpsURLConnection, it)
            }
            // Connecting can take a while; nothing of the request is written yet.
            beforeSending()
            progress.verified = true
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            return readAnswer(conn, vetted.host, admission, watch)
        } finally {
            progress.expired = watch.expired
            watch.cancel()
            conn.disconnect()
        }
    }

    /** The answer in [connection]'s reply, read within [MAX_REPLY_CHARS]. */
    private fun readAnswer(
        connection: HttpURLConnection,
        host: String,
        admission: EndpointTrust.Admission,
        deadline: RequestDeadline
    ): String {
        val status = connection.responseCode
        if (status !in 200..299) {
            // Only the first 300 characters are ever shown; the rest of an
            // error body is not even read.
            val excerpt = ReplyReader.read(
                connection.errorStream, MAX_ERROR_CHARS, truncate = true
            ) { deadline.expired }
            val saved = if ((status == 401 || status == 403) && admission.keyWithheld) {
                EndpointTrust.text(R.string.endpoint_failed_status_no_key, host, status)
            } else {
                EndpointTrust.text(R.string.endpoint_failed_status, host, status)
            }
            throw LlmEndpointException(
                "LLM endpoint returned HTTP $status: ${excerpt.take(EndpointFailures.MAX_DETAIL_CHARS)}",
                saved
            )
        }
        val response = ReplyReader.read(
            connection.inputStream, MAX_REPLY_CHARS, truncate = false
        ) { deadline.expired }
        return answerFrom(response, host)
    }

    /**
     * The answer in a chat-completions [response]: its first choice's
     * content without a reasoning block, refused when it is unusable or
     * longer than [MAX_ANSWER_CHARS]. [host] names the endpoint in the
     * saved text of a refusal. Pure; unit-tested.
     */
    internal fun answerFrom(response: String, host: String): String {
        val unusable = EndpointTrust.text(R.string.endpoint_failed_other, host)
        // The platform's parser takes a call per level of nesting.
        if (!JsonNesting.within(response)) {
            throw LlmEndpointException("Unexpected response (nested too deeply)", unusable)
        }
        val json = try {
            JSONObject(response)
        } catch (e: org.json.JSONException) {
            // Android's message ends with the whole input.
            throw LlmEndpointException(
                (e.message ?: unusable).take(EndpointFailures.MAX_DETAIL_CHARS), unusable, e
            )
        }
        val choices = json.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw LlmEndpointException(
                "Unexpected response (no choices): " +
                    response.take(EndpointFailures.MAX_DETAIL_CHARS),
                unusable
            )
        }
        val content = replyContent(choices.optJSONObject(0) ?: JSONObject())
        // Reasoning models behind some servers put their <think> block
        // in the content itself. Stripped here as on the device path, or
        // the deliberation becomes the saved summary or meeting title.
        if (PromptShaping.thinkingRanOver(content)) {
            throw LlmEndpointException(
                "The model spent its whole reply reasoning and never answered", unusable
            )
        }
        val answer = PromptShaping.stripThinking(content)
        if (answer.isBlank()) {
            throw LlmEndpointException("LLM returned an empty response", unusable)
        }
        // Nothing a summary, an answer or a title needs comes near this; a
        // longer reply would be saved into the meeting and parsed again
        // after this returns, outside the deadline.
        if (answer.length > MAX_ANSWER_CHARS) {
            val text = EndpointTrust.text(R.string.endpoint_failed_too_large, host)
            throw LlmEndpointException(text, text)
        }
        return answer
    }

    /**
     * [e], thrown inside an endpoint request to [host], as one of the
     * endpoint's own failures: the deadline's or the size limit's sentence
     * when that is why, the failure itself when it is already typed, and
     * otherwise a fixed sentence with at most a transport or parse error's
     * text, cut short, for screens that only show it. Pure; unit-tested.
     */
    internal fun typedFailure(e: Exception, host: String, expired: Boolean, minutes: Int): Exception =
        when {
            expired -> EndpointTrust.text(R.string.endpoint_failed_deadline, host, minutes).let {
                LlmEndpointException(it, it, e)
            }
            e is ReplyReader.TooLarge ->
                EndpointTrust.text(R.string.endpoint_failed_too_large, host).let {
                    LlmEndpointException(it, it)
                }
            EndpointFailures.isTyped(e) -> e
            else -> EndpointTrust.text(R.string.endpoint_failed_other, host).let {
                LlmEndpointException(EndpointFailures.detail(e) ?: it, it, e)
            }
        }

    /**
     * The fixed sentence for a failed TLS handshake with an https address
     * that can carry an approved certificate ([approvable]: localhost or a
     * private IP literal), with one approved ([approved]) or not; null for
     * any other failure or host, which keeps [typedFailure]'s sentence. The
     * caller asks only before anything was written: both sentences say that
     * nothing was sent. Pure; unit-tested.
     */
    internal fun certificateFailure(
        e: Exception,
        host: String,
        approvable: Boolean,
        approved: Boolean
    ): Exception? {
        if (!approvable || !EndpointCertificate.isTlsFailure(e)) return null
        val text = EndpointTrust.text(
            if (approved) R.string.endpoint_cert_failed else R.string.endpoint_tls_unverified, host
        )
        return LlmEndpointException(text, text, e)
    }

    /** A key a header cannot carry: nothing is sent, and nothing quotes it. */
    private fun keyFailure(): LlmEndpointException {
        val text = EndpointTrust.text(R.string.endpoint_failed_key)
        return LlmEndpointException(text, text)
    }

    /**
     * The text of a chat-completions choice, "" when its message or the
     * message's content is missing or JSON null.
     *
     * Servers do send `"content": null`: a refusal, or a reasoning model
     * behind a server that splits its reasoning out, which spent the whole
     * reply thinking. Android's org.json gives the four letters "null" for
     * that from optString (JSONObject.NULL.toString()), not the fallback,
     * and "null" was saved as the summary, the meeting title or the answer.
     * Empty, it gets the "empty response" error instead.
     */
    internal fun replyContent(choice: JSONObject): String {
        val message = choice.optJSONObject("message") ?: return ""
        if (message.isNull("content")) return ""
        return message.optString("content", "")
    }

    private const val PRIVATE_READ_TIMEOUT_MS = 15 * 60 * 1000

    /**
     * What every request asks for besides its body and key.
     *
     * No compression: without this header the platform asks for gzip and
     * inflates the reply itself, and reads the gzip header's file name and
     * comment fields with no limit. Uncompressed, the character limit of
     * [ReplyReader] also limits the bytes of the body.
     *
     * A connection for this request only: the platform keeps a connection
     * for the next request to the same server, and when a kept connection
     * fails after the request was written it sends the request again on a
     * new one, opened on whatever network is current then, without the
     * check (EndpointTrust.admit) this request passed. On a connection used
     * once there is nothing it sends again.
     */
    internal val REQUEST_HEADERS = listOf(
        "Content-Type" to "application/json",
        "Accept-Encoding" to "identity",
        "Connection" to "close"
    )

    /**
     * Decoded characters read from a reply. The parsed tree, not the text,
     * is what costs memory: measured with the platform's parser at 15 to 37
     * bytes of heap per character of JSON, so roughly 20 to 45 MB for a
     * moment at this limit, text and builder included. A real reply is a
     * fraction of [MAX_ANSWER_CHARS]. It limits the body only: the status
     * line, the headers and chunk-size lines are read by the platform,
     * with no limit of its own (see endpointChat's OutOfMemoryError).
     */
    internal const val MAX_REPLY_CHARS = 1024 * 1024

    /** Characters read from an error body; only 300 are ever shown. */
    internal const val MAX_ERROR_CHARS = 16 * 1024

    /** Characters of answer kept: a detailed summary is about 10,000. */
    internal const val MAX_ANSWER_CHARS = 100_000

    /**
     * Minutes one request may take in all, for every endpoint. A private
     * endpoint has a 15 minute idle limit per read and gets that with a
     * margin; a cloud one has three minutes per read, and a slow provider
     * on a long meeting gets the same time in all.
     */
    internal const val DEADLINE_MIN = 20
}
