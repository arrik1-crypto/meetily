package com.meetily.mobile.data

/** What an imported recording is dated by. Pure, so it is unit-tested. */
object ImportDate {

    /**
     * When a recording that reads as having just ended, at [nowMs], began:
     * the length its file states ([lengthMs]) earlier. Null when the file
     * states none, or one longer than [SubtitleImport.MAX_BACKDATE_MS], the
     * limit for a caption file too: the library's order and the clean-up
     * rules (Retention) go by this date, and a file must not place itself
     * among much older meetings. The meeting is then dated at its import; a
     * recording that really is longer loses nothing else.
     */
    fun startedAt(nowMs: Long, lengthMs: Long): Long? =
        if (lengthMs in 1L..SubtitleImport.MAX_BACKDATE_MS) nowMs - lengthMs else null
}
