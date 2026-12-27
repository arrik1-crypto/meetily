package com.meetily.mobile

import com.meetily.mobile.data.Meeting

/**
 * What the meeting screen does about a save that could not be stored, on a
 * full phone say. The screen still holds the edit and its next save carries
 * it, but one that is closed or turned takes the edit with it. That used to
 * happen without a word, also when there was room again by then. So one more
 * save is asked for as the screen goes ([saveFailed]), and the user is told
 * what became of the edit.
 *
 * One per screen, used on its main thread only. Pure, so it is unit-tested.
 */
internal class UnsavedEdits {

    /** What to tell, the graver last. Each is said once until a save is stored. */
    enum class Tell {
        NOTHING,

        /** The screen stays and holds the edit: it can still be saved. */
        STILL_HERE,

        /** The screen goes, and the edit with it. */
        LOST
    }

    /** The last save had something to write and could not. */
    var saveFailed = false
        private set

    private var told = Tell.NOTHING

    /** A save was stored, or had nothing to write. */
    fun settled() {
        saveFailed = false
        told = Tell.NOTHING
    }

    /**
     * A save could not be stored. Returns what to tell: nothing about a copy
     * without an edit of the user's own ([byUser]), and nothing yet while
     * another save is to come ([again]), whose end decides. [going]: the
     * screen is being closed or turned.
     */
    fun failed(byUser: Boolean, again: Boolean, going: Boolean): Tell {
        saveFailed = true
        val tell = if (going) Tell.LOST else Tell.STILL_HERE
        if (!byUser || again || tell <= told) return Tell.NOTHING
        told = tell
        return tell
    }

    companion object {
        /**
         * Whether [ours], a copy that could not be stored, holds an edit of
         * the user's own over [base], what the store last gave the screen. A
         * title Recap gave by itself ([givenTitle]) and the text it read in
         * photos are none: the next visit works them out again.
         */
        fun byUser(ours: Meeting, base: Meeting, givenTitle: String?): Boolean =
            ours != base.copy(
                title = if (ours.title == givenTitle) ours.title else base.title,
                photoTexts = ours.photoTexts
            )
    }
}
