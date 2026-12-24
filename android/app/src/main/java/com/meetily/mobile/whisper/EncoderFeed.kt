package com.meetily.mobile.whisper

/**
 * The audio handed to [MeetingAudioWriter]'s encoder, kept until it has
 * come out encoded. An encoder that dies takes what it still held with it,
 * so the one opened after it is fed that again ([rewind]).
 *
 * How far the output has got is counted in frames, and an encoder's first
 * frames are its own lead-in, up to [leadInSamples] of it. That much is
 * always taken as not out yet: a new encoder repeats at most that, a
 * fraction of a second, and leaves nothing out. Pure, so it is unit-tested.
 */
internal class EncoderFeed(private val leadInSamples: Int) {

    private val chunks = ArrayDeque<ShortArray>()

    /** The chunk being fed, and how much of it has been. */
    private var at = 0
    private var offsetInChunk = 0

    /** Where the first chunk starts, in samples fed to this encoder. */
    private var start = 0L

    /** Samples' worth of frames this encoder has given back. */
    private var out = 0L

    /** Nothing left to feed. */
    val isEmpty: Boolean get() = at == chunks.size

    /** The chunk to feed next, from [offset] on. */
    val chunk: ShortArray get() = chunks[at]
    val offset: Int get() = offsetInChunk

    fun add(pcm: ShortArray) {
        if (pcm.isNotEmpty()) chunks.addLast(pcm)
    }

    /** The encoder took [count] samples of [chunk]. */
    fun fed(count: Int) {
        offsetInChunk += count
        if (offsetInChunk >= chunks[at].size) {
            at++
            offsetInChunk = 0
        }
    }

    /** A frame of [samples] came out. */
    fun cameOut(samples: Int) {
        out += samples
        forgetFinished()
    }

    private fun forgetFinished() {
        while (at > 0 && start + chunks.first().size <= out - leadInSamples) {
            start += chunks.removeFirst().size
            at--
        }
    }

    /** A new encoder takes over: whatever may not have come out is fed again. */
    fun rewind() {
        forgetFinished()
        val fedOfFirst = if (at > 0) chunks.first().size else offsetInChunk
        val done = (out - leadInSamples - start).coerceIn(0L, fedOfFirst.toLong()).toInt()
        at = 0
        offsetInChunk = done
        start = -done.toLong()
        out = 0L
    }

    /** The encoder said that everything fed has come out. */
    fun clear() {
        chunks.clear()
        at = 0
        offsetInChunk = 0
        start = 0L
        out = 0L
    }
}
