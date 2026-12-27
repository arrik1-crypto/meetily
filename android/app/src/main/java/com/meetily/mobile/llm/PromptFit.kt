package com.meetily.mobile.llm

/**
 * Fits prompts into one loaded model's window by counting their tokens.
 *
 * The budgets in [PromptShaping] are characters divided by a guess, and the
 * guess is wrong both ways. English meetings run at about four characters a
 * token, so transcripts lost their middle although the whole would have
 * fitted. Chinese runs at under two, so long ones looked short enough for
 * one pass, were never condensed, and lost half their text; the sections
 * condensing made of longer ones did not fit either. Here a prompt is
 * counted first and sent whole when it fits, and what has to give way is
 * worked out from the count.
 *
 * What gives way is the bulk text (the transcript, or the notes condensed
 * from it), not the instructions, the user's notes or the question around
 * it, as long as those fit by themselves; where they do not, [shape] cuts
 * the longest message. The place of the cut does not depend on the question
 * or on how long the earlier answers are, short of a large step
 * ([reserveFor]): the engine reuses the prompt it read last up to the first
 * difference, so a cut that moved with every question made it read
 * everything after the cut again.
 *
 * Wherever [count] cannot tell, the estimate applies as it always did.
 * Pure; unit-tested with a stand-in tokenizer.
 */
internal class PromptFit(
    /** The loaded model's window, in tokens. */
    private val contextTokens: Int,
    /** Tokens a prompt costs, chat template included; 0 or less when it cannot be counted. */
    private val countTokens: (List<Pair<String, String>>) -> Int
) {

    /** [countTokens], or 0 for a prompt that is not to be counted ([tooLongToCount]). */
    private fun count(messages: List<Pair<String, String>>): Int =
        if (tooLongToCount(messages)) 0 else countTokens(messages)

    /**
     * Whether [messages] hold more than a day and a half of speech does: a
     * day of it has some 12,500 lines and 1.2 million characters, and a
     * caption file may have 200,000 lines. The Gemma 3 models take a text
     * apart at every line break, tab, run of spaces, HTML tag and
     * "[multimodal]" before they read it, in a time that grows with the
     * square of their number: 4 seconds for 20,000 on a computer, 19 for
     * 40,000. Nobody could stop it meanwhile, and a prompt is counted three
     * times before its first section is read. A single word of millions of
     * characters takes hundreds of megabytes for a moment, in any model.
     */
    private fun tooLongToCount(messages: List<Pair<String, String>>): Boolean {
        if (messages.sumOf { it.second.length.toLong() } > MAX_COUNTED_CHARS) return true
        var breaks = 0
        for ((_, text) in messages) {
            for (i in text.indices) {
                val takenApart = when (text[i]) {
                    '\n', '\t', '<' -> true
                    ' ' -> i > 0 && text[i - 1] == ' '
                    '[' -> text.startsWith("[multimodal]", i)
                    else -> false
                }
                if (takenApart) breaks++
            }
        }
        return breaks > MAX_COUNTED_BREAKS
    }

    /**
     * The most tokens a prompt may cost: the native clamp (n_ctx - reply -
     * 8), with a little more held back so we land under it rather than
     * exactly on it.
     */
    private fun limit(replyTokens: Int): Int = contextTokens - replyTokens - 64

    /** [messages], and the text inside one of them that gives way first; null when none is named. */
    class Prompt(val messages: List<Pair<String, String>>, val bulk: String?)

    /**
     * The prompt to [shape]: [messages] as they are, or, when they are too
     * long for one pass, with [payload] (the transcript in them) exchanged
     * for the notes [condense] makes of it. [condense] is null for a caller
     * that wants one pass whatever is lost, and may return null when there
     * is nothing to gain.
     */
    fun prepare(
        messages: List<Pair<String, String>>,
        payload: String?,
        replyTokens: Int,
        condense: ((String) -> String?)?
    ): Prompt {
        val bulk = payload?.takeIf { text ->
            text.isNotEmpty() && messages.any { it.second.contains(text) }
        }
        if (bulk == null || condense == null || !needsCondensing(messages, bulk, replyTokens)) {
            return Prompt(messages, bulk)
        }
        val condensed = condense(bulk) ?: return Prompt(messages, bulk)
        return Prompt(PromptShaping.replaceText(messages, bulk, condensed), condensed)
    }

    /**
     * True when [messages] are too long for one pass and trimming would cost
     * more than a tenth of [bulk]: it is condensed section by section
     * instead.
     */
    private fun needsCondensing(
        messages: List<Pair<String, String>>,
        bulk: String,
        replyTokens: Int
    ): Boolean {
        val limit = limit(replyTokens)
        val counted = if (limit > 0) count(messages) else 0
        if (counted in 1..limit) return false
        val room = if (counted > 0) roomFor(messages, bulk, counted, limit) else null
        if (room == null) {
            return PromptShaping.needsMapReduce(messages.sumOf { it.second.length }, contextTokens)
        }
        return (room.bulkTokens - room.keepTokens) * 10L > room.bulkTokens
    }

    /**
     * [messages] as they go to the model with [replyTokens] of reply: whole
     * when they fit, else cut to fit. [bulk] gives way first; without one,
     * or when that alone is not enough, the longest message loses its
     * middle.
     */
    fun shape(
        messages: List<Pair<String, String>>,
        bulk: String?,
        replyTokens: Int
    ): List<Pair<String, String>> {
        val limit = limit(replyTokens)
        val counted = if (limit > 0) count(messages) else 0
        if (counted <= 0) {
            return PromptShaping.budgetMessages(
                messages, PromptShaping.charBudget(contextTokens, replyTokens)
            )
        }
        if (counted <= limit) return messages
        return bulk?.let { cutBulk(messages, it, counted, limit) }
            ?: cutLongest(messages, counted, limit)
    }

    /**
     * [text] condensed into ordered section notes ([PromptShaping.condense]):
     * each of its [sections] through [generate], in a prompt that fits, with
     * the reply it may take ([sectionReply]).
     *
     * What goes to [generate] depends on [text], the model and its window,
     * never on the question or the history: LocalLlm keeps the notes under
     * those three.
     */
    fun condense(
        text: String,
        onSection: (Int, Int) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false },
        generate: (List<Pair<String, String>>, Int) -> String
    ): String? {
        val sections = sections(text)
        return PromptShaping.condense(
            content = text,
            charBudget = PromptShaping.charBudget(contextTokens),
            // Fitted like the final pass, should a section still be too
            // long: an overflowing one came back as "(section notes
            // unavailable)", which reads like the model failing rather than
            // the prompt never having fitted.
            generate = { messages, replyTokens ->
                generate(shape(messages, messages.last().second, replyTokens), replyTokens)
            },
            onSection = onSection,
            shouldStop = shouldStop,
            chunkChars = PromptShaping.mapChunkChars(contextTokens),
            sections = sections,
            replyTokens = sections?.let { sectionReply(it.size) } ?: PromptShaping.MAP_REPLY_TOKENS
        )
    }

    /**
     * The tokens each of [sections] may come back as: an even share of what
     * the final pass has room for, so that the notes of every section reach
     * it instead of the middle ones being cut.
     *
     * That room is two thirds of the final pass whatever is asked, since the
     * notes are kept for the next question. The third left over holds the
     * instructions, a summary of 600 tokens and an ordinary question. More
     * than [PromptShaping.MAP_REPLY_TOKENS] is never needed, and under
     * [MIN_SECTION_REPLY] notes say nothing: beyond about 38 sections of a
     * 4096-token window, over eight hours of English, the middle is cut
     * after all, and marked.
     */
    fun sectionReply(sections: Int): Int {
        val room = limit(PromptShaping.REPLY_TOKENS) * 2 / 3
        return (room / sections.coerceAtLeast(1) - SECTION_HEADER_TOKENS)
            .coerceIn(MIN_SECTION_REPLY, PromptShaping.MAP_REPLY_TOKENS)
    }

    /**
     * [text] cut into the sections to condense, each of which fits a pass of
     * its own, or null when tokens cannot be counted. One section when
     * condensing could not make it much shorter.
     */
    fun sections(text: String): List<String>? {
        val limit = limit(PromptShaping.MAP_REPLY_TOKENS)
        val around = count(PromptShaping.sectionPrompt("."))
        val tokens = count(PromptShaping.sectionPrompt(text)) - around
        if (around <= 0 || around >= limit || tokens <= 0) return null
        // Each section comes back as up to MAP_REPLY_TOKENS of notes.
        if (tokens < 4 * PromptShaping.MAP_REPLY_TOKENS) return listOf(text)
        val size = minOf(
            PromptShaping.mapChunkChars(contextTokens, text.length, tokens),
            (text.length + 1) / 2
        )
        fun cut(most: Int) =
            PromptShaping.splitIntoChunks(text, size, most).flatMap { fitting(it, limit) }
        val usual = cut(PromptShaping.MAP_MAX_CHUNKS)
        // As many as the text costs, at nine tenths of a pass each. Halving
        // the twelve that no longer fit made nearly twice that: more passes,
        // and more notes than the last one can read.
        val needed = (tokens * 10L / ((limit - around) * 9L)).toInt() + 1
        if (usual.size <= maxOf(needed, PromptShaping.MAP_MAX_CHUNKS)) return usual
        return listOf(usual, cut(needed)).minBy { it.size }
    }

    /**
     * [section], split further while it does not fit a pass: a part in
     * another script than the rest.
     */
    private fun fitting(section: String, limit: Int): List<String> {
        val tokens = count(PromptShaping.sectionPrompt(section))
        if (tokens <= limit || section.length <= MIN_SECTION_CHARS) return listOf(section)
        val size = (section.length.toLong() * limit / tokens * 9 / 10).toInt()
            .coerceIn(1, (section.length + 1) / 2)
        return PromptShaping.splitIntoChunks(section, size, Int.MAX_VALUE)
            .flatMap { fitting(it, limit) }
    }

    /** What a prompt over the window leaves for its bulk text. */
    private class Room(
        /** The messages up to the one with the bulk text: no history, no question. */
        val head: List<Pair<String, String>>,
        /** What [head] costs without the bulk text. */
        val aroundTokens: Int,
        val bulkTokens: Int,
        /** What the bulk text may cost; 0 or less when the rest alone is too long. */
        val keepTokens: Int
    )

    private fun roomFor(
        messages: List<Pair<String, String>>,
        bulk: String,
        counted: Int,
        limit: Int
    ): Room? {
        val at = messages.indexOfFirst { it.second.contains(bulk) }
        if (bulk.isEmpty() || at < 0) return null
        val upToBulk = messages.take(at + 1)
        // Chat templates want a user message; some drop a system message
        // that stands alone.
        val head = if (messages[at].first == "user") upToBulk else upToBulk + ("user" to "?")
        val headTokens = count(head)
        val around = count(PromptShaping.replaceText(head, bulk, "."))
        if (around <= 0 || headTokens <= around) return null
        val reserve = if (at == messages.lastIndex) 0 else reserveFor(counted - headTokens)
        return Room(head, around, headTokens - around, limit - reserve - around)
    }

    /**
     * Tokens held back for the history and the question, which cost [tokens]:
     * the next whole sixteenth of the window (512 tokens of 8192). A few
     * questions with short answers stay within the first.
     */
    private fun reserveFor(tokens: Int): Int {
        val step = (contextTokens / 16).coerceAtLeast(1)
        return (tokens.coerceAtLeast(1) + step - 1) / step * step
    }

    /**
     * [messages] with [bulk] cut in its middle until they fit, or null when
     * the rest leaves it too little. It keeps a whole number of 64ths of its
     * length, so that a word changed in the notes does not move the cut
     * either.
     */
    private fun cutBulk(
        messages: List<Pair<String, String>>,
        bulk: String,
        counted: Int,
        limit: Int
    ): List<Pair<String, String>>? {
        val room = roomFor(messages, bulk, counted, limit) ?: return null
        var parts = (CUT_PARTS.toLong() * room.keepTokens / room.bulkTokens)
            .coerceAtMost(CUT_PARTS.toLong()).toInt()
        while (parts > 0) {
            val chars = (bulk.length.toLong() * parts / CUT_PARTS).toInt()
            if (chars < MIN_BULK_CHARS) return null
            val excerpt = PromptShaping.excerpt(bulk, chars)
            val tokens = count(PromptShaping.replaceText(room.head, bulk, excerpt)) - room.aroundTokens
            if (tokens <= room.keepTokens) {
                val shaped = PromptShaping.replaceText(messages, bulk, excerpt)
                if (count(shaped) <= limit) return shaped
            }
            // The head and tail kept can cost more than the text's average.
            val scaled = if (tokens > 0) parts.toLong() * room.keepTokens / tokens else parts.toLong()
            parts = minOf(parts - 1L, scaled).toInt()
        }
        return null
    }

    /**
     * [messages] with the middle of the longest one dropped until they fit
     * (PromptShaping.budgetMessages), sized from what they [counted].
     *
     * Each pass scales the character budget by how far over the last one
     * was, with a 10% margin so a near-miss converges rather than
     * oscillating.
     */
    private fun cutLongest(
        messages: List<Pair<String, String>>,
        counted: Int,
        limit: Int
    ): List<Pair<String, String>> {
        var chars = messages.sumOf { it.second.length }
        var tokens = counted
        var shaped = messages
        repeat(5) {
            val next = PromptShaping.shrinkBudget(chars, tokens, limit)
            // budgetMessages has floors of its own, so a budget it cannot
            // honour would loop without shrinking anything. Stop and let the
            // native middle-clamp catch what is left.
            if (next >= chars) return shaped
            chars = next
            shaped = PromptShaping.budgetMessages(messages, chars)
            tokens = count(shaped)
            if (tokens <= limit) return shaped
        }
        return shaped
    }

    private companion object {
        /** The cut keeps this many-ths of the bulk text, a whole number of them. */
        const val CUT_PARTS = 64

        /** Less of the bulk text than this is not worth keeping instead of the rest. */
        const val MIN_BULK_CHARS = 600

        /** A section this short is not split again, whatever it counts. */
        const val MIN_SECTION_CHARS = 400

        /** Notes of fewer tokens than this are not worth a pass. */
        const val MIN_SECTION_REPLY = 60

        /** What the line above a section's notes costs, and its part of the one above them all. */
        const val SECTION_HEADER_TOKENS = 12

        /** The most characters a prompt that is counted may have; see [tooLongToCount]. */
        const val MAX_COUNTED_CHARS = 2_000_000L

        /** The most places at which a prompt that is counted may be taken apart; see [tooLongToCount]. */
        const val MAX_COUNTED_BREAKS = 20_000
    }
}
