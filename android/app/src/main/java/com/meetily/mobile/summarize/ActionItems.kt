package com.meetily.mobile.summarize

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.PlainLine
import com.meetily.mobile.data.TranscriptSegment
import org.json.JSONArray

/**
 * Structured action-item extraction. The LLM is asked to append a
 * machine-readable JSON tail to its summary; when that is missing or
 * malformed we fall back to pattern-matching transcript segments, using
 * speaker tags as owners.
 */
object ActionItems {

    const val MARKER = "ACTION_ITEMS_JSON:"

    val LLM_INSTRUCTIONS =
        " At the very end of your response, add a line containing exactly '$MARKER' " +
            "followed by a JSON array where each element is an object with keys " +
            "\"task\" (string) and \"owner\" (string or null, using attendee names). " +
            // Said explicitly because models do all three: asked for a marker
            // after several numbered markdown headings, they turn it into one
            // more heading ("4. Action Items JSON") and fence the array. The
            // parser copes with that now, but not producing it is better.
            "This line is a plain marker, not a section: do not number it, do " +
            "not make it a heading, and do not wrap the array in a code fence. " +
            "Output nothing after the JSON array."

    /**
     * The shared output rules ask the model to write "None identified" under
     * a heading it found nothing for. That belongs in the summary body — it
     * shows the heading was considered — but the model repeats it in the JSON
     * tail too, where it would become a checkable to-do. Exact matches only,
     * so a real task that merely starts with "no" survives.
     */
    private val PLACEHOLDER_TASKS = setOf(
        "none",
        "none identified",
        "none identified at this time",
        "none at this time",
        "none noted",
        "none found",
        "none listed",
        "none mentioned",
        "none specified",
        "none required",
        "none yet",
        "no action items",
        "no action items identified",
        "no actions",
        "no actions identified",
        "no action required",
        "no follow-up required",
        "no follow up required",
        "no follow-ups",
        "no follow ups",
        "nothing identified",
        "nothing noted",
        "nothing to report",
        "n/a",
        "na",
        "not applicable",
        // What a JSON null reads as on Android.
        "null",
        // Languages written without spaces, where the short-phrase rule
        // below cannot find a first word.
        "なし",
        "特になし",
        "无",
        "暂无",
        "없음",
        "нет"
    )

    /**
     * "None" in English and the commonest languages a summary is written
     * in (OutputLanguage). A model asked for German writes "Keine
     * identifiziert", French "Aucun identifié": a short phrase that opens
     * with one of these is the same placeholder in another language.
     */
    private val NONE_WORDS = setOf(
        "none", "nothing",
        "keine", "kein", "keiner",
        "aucun", "aucune",
        "ninguno", "ninguna", "nada",
        "nessuno", "nessuna",
        "geen",
        "ingen",
        "nenhum", "nenhuma",
        "brak"
    )

    /**
     * Most items taken from one reply, in its order: more than a meeting
     * gives. Each is a row of its own on the meeting's page, and a model
     * caught in a loop fills a reply with thousands.
     */
    internal const val MAX_ITEMS = 100

    /** Longest task kept from a reply, its "…" included. */
    internal const val MAX_TASK_CHARS = 500

    /** Longest owner kept from a reply: room for the full names of several people. */
    internal const val MAX_OWNER_CHARS = 200

    /** Longest phrase [NONE_WORDS] can open and still be a placeholder. */
    private const val MAX_NONE_PHRASE_WORDS = 3

    private val SPACES = Regex("\\s+")

    /** True when [text] is a not-found placeholder rather than a real task. */
    fun isPlaceholderTask(text: String): Boolean {
        val cleaned = text
            .trim()
            .trim('-', '•', '*', '·', '–', '—', '+', ' ', '\t')
            .trim()
            .trimEnd('.', '!', ',', ';', ':')
            .trim()
            .lowercase()
        if (cleaned.isEmpty() || cleaned in PLACEHOLDER_TASKS) return true
        // Three words at most, so a real task that opens with "none of" or
        // "keine Angst" is left alone.
        val words = cleaned.split(SPACES)
        return words.size <= MAX_NONE_PHRASE_WORDS &&
            words.first().trimEnd(',', ':', ';') in NONE_WORDS
    }

    /**
     * The marker as models actually write it.
     *
     * We ask for a line containing exactly ACTION_ITEMS_JSON:, and a matching
     * exact-string search is what the split used to do. Models do not
     * cooperate that precisely: a local model asked for a structured tail
     * after a set of numbered markdown headings will happily turn the marker
     * into one more heading — "4. Action Items JSON", title-cased, spaces
     * instead of underscores, no colon, sometimes bolded or prefixed with #.
     * None of that matched, so the split silently did not happen and a raw
     * JSON array was rendered into the summary the user reads.
     *
     * Matching the words rather than the exact token costs nothing and covers
     * every one of those shapes.
     */
    private val MARKER_PATTERN =
        Regex("""ACTION[_ \-]?ITEMS[_ \-]?JSON[ \t]*:?""", RegexOption.IGNORE_CASE)

    /**
     * A fenced block, capturing its body. The language tag and the spaces
     * after it are matched possessively: on an unclosed fence followed by
     * letters, backtracking into them made every attempt quadratic (a
     * minute for a 200,000-character reply), and since the rest of the
     * pattern accepts any text, giving characters back never changes what
     * matches.
     */
    private val FENCED_BLOCK =
        Regex("""```[a-zA-Z]*+[ \t]*+\r?\n?([\s\S]*?)```""")

    /**
     * Splits an LLM response into the human summary and the parsed action
     * items. Returns null items when no valid JSON tail is present.
     *
     * Whatever happens to the parsing, the returned summary never contains a
     * JSON array of tasks: if one cannot be consumed it is removed anyway.
     * Failing to extract action items degrades to pattern-matching the
     * transcript, which is survivable; showing the user a code block in the
     * middle of their meeting summary is not.
     */
    fun splitLlmOutput(text: String): Pair<String, List<ActionItem>?> {
        val marker = lastMarker(text)
        if (marker != null) {
            // Cut from the START of the marker's line, so a "## " or "4. "
            // heading prefix goes with it instead of being left dangling.
            val lineStart = text.lastIndexOf('\n', marker.first).let {
                if (it < 0) 0 else it + 1
            }
            val body = tidy(text.substring(0, lineStart))
            val items = parseItems(unfence(text.substring(marker.last + 1)))
            return body to items
        }
        // No marker at all. The array may still be sitting in a fenced block
        // the model produced under a heading of its own invention.
        val (rest, array) = stripTaskArrays(text)
        return tidy(rest) to array?.let { parseItems(unfence(it)) }
    }

    /**
     * Where the last marker in [text] is, or null. With one matcher, here
     * and in [stripTaskArrays]: Regex.findAll makes another for every match,
     * and on Android each of them copies the whole text.
     */
    private fun lastMarker(text: String): IntRange? {
        val markers = MARKER_PATTERN.toPattern().matcher(text)
        var last: IntRange? = null
        while (markers.find()) last = markers.start() until markers.end()
        return last
    }

    /**
     * The array out of whatever the model wrapped it in.
     *
     * Rather than peeling off known decorations one at a time — fences, bold
     * markers, a stray colon, a language tag — take everything between the
     * first '[' and the last ']'. There is only ever one array in this tail,
     * and anything outside it is punctuation by definition.
     */
    private fun unfence(raw: String): String {
        val open = raw.indexOf('[')
        val close = raw.lastIndexOf(']')
        if (open < 0 || close <= open) return raw.trim()
        return raw.substring(open, close + 1)
    }

    /**
     * The tasks in [json], at most [MAX_ITEMS], or null when it is not a
     * usable array. Nesting deeper than JsonNesting allows is refused before
     * parsing, and a StackOverflowError caught as well: the platform's parser
     * takes a call per level, and an Error passes every caller's catch.
     *
     * A task and an owner are kept as plain lines (PlainLine): a line break
     * in a task read as one more task in a shared list. An owner longer than
     * [MAX_OWNER_CHARS] is no owner.
     */
    private fun parseItems(json: String): List<ActionItem>? = if (!JsonNesting.within(json)) {
        null
    } else try {
        val arr = JSONArray(json)
        val items = mutableListOf<ActionItem>()
        for (i in 0 until arr.length()) {
            if (items.size == MAX_ITEMS) break
            val obj = arr.optJSONObject(i) ?: continue
            val task = PlainLine.clean(obj.optString("task", ""))
            if (task.isBlank() || isPlaceholderTask(task)) continue
            val owner = PlainLine.clean(obj.optString("owner", ""))
            val cleanOwner = owner.takeIf {
                it.isNotBlank() && it.length <= MAX_OWNER_CHARS &&
                    !it.equals("null", true) && !it.equals("unknown", true)
            }
            items.add(ActionItem(shortened(task), cleanOwner))
        }
        items
    } catch (_: Exception) {
        null
    } catch (_: StackOverflowError) {
        null
    }

    /** [task] whole, or as much of it as [MAX_TASK_CHARS] allows, with "…" for the rest. */
    private fun shortened(task: String): String =
        if (task.length <= MAX_TASK_CHARS) task else PlainLine.of(task, MAX_TASK_CHARS - 1) + "…"

    /**
     * What a run's tasks are matched to the meeting's by: [task] as a reply's
     * is kept, whatever its case. A version before those limits kept a task
     * as the model wrote it, and the same task must still find its tick and
     * its reminder.
     */
    fun matchKey(task: String): String = shortened(PlainLine.clean(task)).lowercase()

    /** True when a fenced block's body is the task array rather than real content. */
    private fun looksLikeTaskArray(body: String): Boolean {
        val trimmed = body.trim()
        if (!trimmed.startsWith("[")) return false
        // As in parseItems: nesting the parser cannot take is not ours.
        if (!JsonNesting.within(trimmed)) return false
        return try {
            val arr = JSONArray(trimmed)
            // An empty array is still ours to remove; a non-empty one has to
            // look like tasks, so a summary that legitimately quotes some
            // other JSON survives.
            (0 until arr.length()).all { arr.optJSONObject(it)?.has("task") == true }
        } catch (_: Exception) {
            false
        } catch (_: StackOverflowError) {
            false
        }
    }

    /**
     * [text] without its fenced task arrays and the heading immediately above
     * each, and the last of those arrays, null when there is none.
     */
    private fun stripTaskArrays(text: String): Pair<String, String?> {
        val out = StringBuilder()
        var array: String? = null
        // The text before this is in out already, or was removed.
        var done = 0
        val blocks = FENCED_BLOCK.toPattern().matcher(text)
        while (blocks.find()) {
            val body = blocks.group(1).orEmpty()
            if (!looksLikeTaskArray(body)) continue
            array = body
            var lineStart = blocks.start()
            while (lineStart > done && text[lineStart - 1] != '\n') lineStart--
            if (lineStart > done) {
                // Drop a lone heading line directly above the block — otherwise
                // removing the JSON leaves "Action Items JSON" pointing at nothing.
                val headingStart = headingLineStartAbove(text, lineStart)
                if (headingStart > done) out.append(text, done, headingStart)
            }
            done = blocks.end()
        }
        return out.append(text, done, text.length).toString() to array
    }

    private fun headingLineStartAbove(text: String, blockStart: Int): Int {
        var cursor = blockStart
        // Step back over blank lines, then over one heading-ish line.
        while (cursor > 0) {
            val prevEnd = cursor - 1
            val prevStart = text.lastIndexOf('\n', prevEnd - 1).let {
                if (it < 0) 0 else it + 1
            }
            val line = text.substring(prevStart, prevEnd).trim()
            if (line.isEmpty()) {
                cursor = prevStart
                continue
            }
            val bare = line.trim('#', '*', ' ', '\t', ':').trim()
            val isJsonHeading = MARKER_PATTERN.containsMatchIn(bare) ||
                bare.replace(Regex("""^\d+[.)]\s*"""), "")
                    .equals("action items json", ignoreCase = true)
            return if (isJsonHeading) prevStart else cursor
        }
        return cursor
    }

    /**
     * Trailing markdown left behind once the tail is removed — a lone "**" or
     * a stray fence, which render as literal characters at the end of the
     * summary. Seen in the wild directly under a stripped JSON block.
     */
    private fun tidy(body: String): String = body
        .trimEnd()
        .lines()
        .dropLastWhile { line ->
            val t = line.trim()
            // Emphasis characters only. Backticks are deliberately NOT in this
            // set: a lone trailing fence means a code block the summary still
            // needs, and dropping it would corrupt content rather than tidy it.
            t.isEmpty() || (t.isNotEmpty() && t.all { it == '*' || it == '_' })
        }
        .joinToString("\n")
        .trim()

    /**
     * Whether a summary run leaves the meeting's action items as they are.
     *
     * True when a model wrote the summary ([modelWrote]) but its item list
     * never arrived ([parsed] null: no marker, or an array the reply limit
     * cut off) and the meeting already has items. The model did look for
     * tasks; [fromMeetingContent]'s regex guesses (nothing at all for a
     * meeting in another language) are no stand-in for its list, and taking
     * them as the new one dropped every other item with its tick and its
     * reminder. A meeting with no items still gets the guesses, and a list
     * that did arrive, even an empty one, is the run's answer.
     */
    fun keepExisting(
        modelWrote: Boolean,
        parsed: List<ActionItem>?,
        existing: List<ActionItem>
    ): Boolean = modelWrote && parsed == null && existing.isNotEmpty()

    /**
     * Offline fallback: action-flavored segments become items, speaker tag = owner.
     *
     * The action phrases are English, so with [englishHeuristics] false (a
     * meeting known to be in another language; see
     * MeetingLanguage.englishHeuristics) this finds nothing rather than
     * turning false matches into to-dos: German "will" is "wants". The
     * notes are skipped as well, since they are written in the meeting's
     * language too as a rule.
     */
    fun fromMeetingContent(
        segments: List<TranscriptSegment>,
        notes: String,
        englishHeuristics: Boolean = true
    ): List<ActionItem> {
        if (!englishHeuristics) return emptyList()
        val items = mutableListOf<ActionItem>()
        for (segment in segments) {
            val text = segment.text.trim()
            if (ExtractiveSummarizer.isActionSentence(text) && !isPlaceholderTask(text)) {
                items.add(ActionItem(text, segment.speaker))
            }
        }
        for (line in notes.split('\n')) {
            val trimmed = line.trim().trimStart('-', '•', '*', ' ')
            if (trimmed.length > 8 &&
                ExtractiveSummarizer.isActionSentence(trimmed) &&
                !isPlaceholderTask(trimmed)
            ) {
                items.add(ActionItem(trimmed))
            }
        }
        return items.distinctBy { it.task.lowercase() }.take(30)
    }
}
