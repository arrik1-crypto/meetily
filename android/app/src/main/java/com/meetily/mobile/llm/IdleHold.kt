package com.meetily.mobile.llm

/**
 * How long the loaded model waits, unused, before [timer] frees it.
 *
 * [shortMs] normally. But the screen that asked is usually still being read
 * when that runs out, and freeing the model drops all it has read: the next
 * question then reads the whole meeting again, minutes on a phone, where a
 * model still in place reads only the question. So while the screen the last
 * answer was for is in front of the user it waits [longMs], and [shortMs]
 * from when that screen goes. Not where its memory is wanted.
 *
 * Only this wait changes. Whatever frees the model at once (recording, an
 * import, memory pressure, another model) does not come through here.
 *
 * Screens are known by a key, never by reference, so none is kept alive.
 * Pure JVM; unit-tested.
 */
class IdleHold(
    private val timer: IdleReleaseTimer,
    private val shortMs: Long,
    private val longMs: Long
) {
    /** Screens that are started, by key; counted, since two of one meeting can overlap. */
    private val shown = HashMap<String, Int>()

    /** The screen the last answer was for, or null when nobody may keep the model longer. */
    private var reader: String? = null

    /** The model is in use: nothing is pending until [finished]. */
    fun busy() = timer.cancel()

    /**
     * The model has answered [reader]'s screen (null: another caller) and is
     * unused from now. [roomy] is false where its memory is wanted: on a
     * phone it is tight on, or beside a recording or another heavy job.
     */
    @Synchronized
    fun finished(reader: String?, roomy: Boolean) {
        this.reader = reader.takeIf { roomy }
        timer.schedule(waitMs())
    }

    /** The screen [key] is in front of the user (onStart). */
    @Synchronized
    fun shown(key: String) {
        val before = shown[key] ?: 0
        shown[key] = before + 1
        if (before == 0 && key == reader) timer.reschedule(waitMs())
    }

    /** The screen [key] has gone (onStop); once for every [shown]. */
    @Synchronized
    fun gone(key: String) {
        val left = (shown[key] ?: return) - 1
        if (left > 0) {
            shown[key] = left
            return
        }
        shown.remove(key)
        if (key == reader) timer.reschedule(waitMs())
    }

    private fun waitMs(): Long = if (reader != null && reader in shown) longMs else shortMs

    companion object {
        /** Ask in the meeting [id]. */
        fun meeting(id: String): String = "meeting:$id"

        /** Ask your library. */
        const val LIBRARY = "library"
    }
}
