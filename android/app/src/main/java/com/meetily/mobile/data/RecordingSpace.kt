package com.meetily.mobile.data

/**
 * How much free space a recording that keeps its audio needs, and what is
 * said when there is less. Recap's audio takes about 29 MB an hour (64 kbps
 * and the ADTS headers; see MeetingAudioWriter). A recording never looked:
 * on a full phone it ran to the end and saved nothing. Pure, so it is
 * unit-tested; RecordingService and MeetingAudioWriter ask for the numbers.
 */
object RecordingSpace {

    private const val MIB = 1024L * 1024L

    /** An audio-only recording is not started with less: about half an hour. */
    const val START_AT_LEAST_BYTES = 15 * MIB

    /** A recording started with less is warned about: about two hours. */
    const val LOW_BELOW_BYTES = 60 * MIB

    /** Warned about while recording: about an hour. */
    const val ALMOST_FULL_BELOW_BYTES = 30 * MIB

    /** How often the free space is looked at while recording. */
    const val LOOK_EVERY_MS = 60_000L

    enum class Level { ENOUGH, LOW, ALMOST_FULL }

    /**
     * Whether a session may start with [freeBytes] free. Only one that
     * records audio and nothing else ([audioOnly]) is refused: live words
     * are worth having without the audio. Space that cannot be read is 0
     * (File.getUsableSpace), so it is refused, not recorded blind.
     */
    fun mayStart(freeBytes: Long, audioOnly: Boolean): Boolean =
        !audioOnly || freeBytes >= START_AT_LEAST_BYTES

    /** What to say as a session that keeps its audio starts with [freeBytes] free. */
    fun atStart(freeBytes: Long): Level = when {
        freeBytes < ALMOST_FULL_BELOW_BYTES -> Level.ALMOST_FULL
        freeBytes < LOW_BELOW_BYTES -> Level.LOW
        else -> Level.ENOUGH
    }

    /**
     * What to say after a look during the recording, having said [current].
     * Falling below [ALMOST_FULL_BELOW_BYTES] is said once; what was said
     * is taken back only from [LOW_BELOW_BYTES] up, so that space going up
     * and down around one line does not repeat it.
     */
    fun whileRecording(current: Level, freeBytes: Long): Level = when {
        freeBytes < ALMOST_FULL_BELOW_BYTES -> Level.ALMOST_FULL
        freeBytes >= LOW_BELOW_BYTES -> Level.ENOUGH
        else -> current
    }

    /** Whether a failed write with [freeBytes] free is put down to a full phone. */
    fun isFull(freeBytes: Long): Boolean = freeBytes < START_AT_LEAST_BYTES
}
