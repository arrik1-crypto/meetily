package com.meetily.mobile.whisper

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat

/**
 * The encoder [MeetingAudioWriter] feeds: 16 kHz mono PCM16 in, AAC-LC
 * frames out. An interface so that the writer runs on the JVM with one that
 * fails or hangs on demand; [PhoneAacEncoder] is the real one. Any call may
 * throw, and after one has only [release] is called. Writer thread only.
 */
internal interface AacEncoder {

    /**
     * Takes samples of [pcm] from [offset] on and says how many: 0 when it
     * has no room for any yet (after a short wait for some).
     */
    fun feed(pcm: ShortArray, offset: Int): Int

    /** Says that no more input follows; false when it could not be told yet. */
    fun endInput(): Boolean

    /** The next encoded frame, or null when none is ready after a short wait. */
    fun next(): ByteArray?

    /** The last frame after [endInput] has come out. */
    val drained: Boolean

    fun release()
}

/** The phone's own AAC encoder. */
internal class PhoneAacEncoder : AacEncoder {

    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private var presentationUs = 0L

    override var drained = false
        private set

    init {
        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, MeetingAudioWriter.SAMPLE_RATE, 1
            ).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (t: Throwable) {
            // Another one may be opened after this: not left to hold the codec.
            codec.release()
            throw t
        }
    }

    override fun feed(pcm: ShortArray, offset: Int): Int {
        val index = codec.dequeueInputBuffer(WAIT_US)
        if (index < 0) return 0
        val buffer = codec.getInputBuffer(index) ?: return 0
        buffer.order(java.nio.ByteOrder.nativeOrder())
        val count = minOf(buffer.remaining() / 2, pcm.size - offset)
        for (i in 0 until count) buffer.putShort(pcm[offset + i])
        codec.queueInputBuffer(index, 0, count * 2, presentationUs, 0)
        presentationUs += count * 1_000_000L / MeetingAudioWriter.SAMPLE_RATE
        return count
    }

    override fun endInput(): Boolean {
        val index = codec.dequeueInputBuffer(WAIT_US)
        if (index < 0) return false
        codec.queueInputBuffer(
            index, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
        )
        return true
    }

    override fun next(): ByteArray? {
        val index = codec.dequeueOutputBuffer(info, WAIT_US)
        if (index < 0) return null
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) drained = true
        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        var frame: ByteArray? = null
        if (info.size > 0 && !isConfig) {
            codec.getOutputBuffer(index)?.let { encoded ->
                encoded.position(info.offset)
                encoded.limit(info.offset + info.size)
                frame = ByteArray(info.size).also { encoded.get(it) }
            }
        }
        codec.releaseOutputBuffer(index, false)
        return frame
    }

    override fun release() {
        try {
            codec.stop()
        } catch (_: Throwable) {
        }
        codec.release()
    }

    private companion object {
        /** How long one call waits for a buffer. */
        const val WAIT_US = 10_000L

        /**
         * 64 kbps for a mono 8 kHz band — 4:1 against the 256 kbps PCM16 this
         * encodes from. The file is not what live transcription reads (Whisper
         * gets the float frames directly; this writer is a parallel tap), so
         * the bitrate only bounds a later accuracy check re-reading the saved
         * audio. 48 kbps was already comfortable there; the extra 16 buys the
         * fricative band above ~5 kHz — where lossy coding hurts ASR most —
         * for 7 MB an hour.
         *
         * Safe to change at any time: bitrate appears nowhere in the ADTS
         * header, so old recordings keep decoding and a single file may even
         * mix rates.
         */
        const val BIT_RATE = 64_000
    }
}
