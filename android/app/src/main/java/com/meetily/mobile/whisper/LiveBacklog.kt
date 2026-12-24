package com.meetily.mobile.whisper

/**
 * How far live transcription may fall behind, in samples waiting to be
 * decoded, and whether it has stopped for good.
 *
 * It cannot be allowed to fall arbitrarily far behind: every queued chunk is
 * a FloatArray on the Java heap (64 KB a second), and a model slower than
 * realtime grows that for the whole meeting until the process runs out of
 * memory. When the audio is being kept, the words are not lost by stopping
 * — the saved file is transcribed afterwards — so the cap ([keptCap]) is
 * short. When it is not, dropping a chunk loses its words for good, so the
 * cap ([unkeptCap]) only has to keep the heap safe, and live goes on.
 *
 * The audio thread asks [admits], and the main thread says when the audio
 * is no longer kept after all ([audioLost]). The two are one step each
 * against the other: live never stops trusting a file that has stopped
 * growing. Pure, so it is unit-tested.
 */
internal class LiveBacklog(
    private var audioKept: Boolean,
    private val keptCap: Long,
    private val unkeptCap: Long
) {
    private var fellBehind = false

    /**
     * True when live transcription has stopped for good because it fell
     * behind and the saved audio will be transcribed instead.
     */
    val suspended: Boolean
        @Synchronized get() = fellBehind && audioKept

    /** Whether a chunk of [size] samples may join the [queued] ones. */
    @Synchronized
    fun admits(queued: Long, size: Int): Boolean {
        if (suspended) return false
        if (queued + size <= if (audioKept) keptCap else unkeptCap) return true
        fellBehind = true
        return false
    }

    /**
     * The audio is not being kept any more. False when live had already
     * stopped for the saved audio's sake: it stays stopped, and that audio
     * is all there is of the meeting since.
     */
    @Synchronized
    fun audioLost(): Boolean {
        if (suspended) return false
        audioKept = false
        return true
    }
}
