package com.meetily.mobile.data

/**
 * The rules for what reaches the import screen from outside it: which
 * launches are Recap's own, which file addresses it takes, when a launch is
 * refused whole, when the user may be asked and which extras of a launch are
 * dropped. Pure, so it is unit-tested; ImportActivity acts on it, and
 * MainActivity on the last. The rule for addresses holds for every other
 * file a picker hands back as well (PickedFile, ExportFile).
 */
object ImportIntake {

    /**
     * Recap's own launch names the real class. Anything else is a launch
     * from outside: the share alias, no component at all, a name this code
     * does not know.
     */
    fun isOwnLaunch(componentClass: String?, ownClass: String): Boolean = componentClass == ownClass

    /**
     * Only the content address of another app's provider. Not a web link, a
     * file path or a resource (what would be opened is then decided by the
     * sender, with Recap's own access), and not one of Recap's own providers
     * ([ownPackage] is Context.getPackageName(); every provider in the
     * package is named after it, and the manifest test pins that). The part
     * of an authority before "@" is a user id, which Android drops before it
     * looks the provider up, so it is dropped here too.
     */
    fun isAcceptable(scheme: String?, authority: String?, ownPackage: String): Boolean {
        if (scheme != "content") return false
        val host = authority?.substringAfterLast('@')?.trim().orEmpty()
        if (host.isEmpty()) return false
        if (host.equals(ownPackage, ignoreCase = true)) return false
        if (host.startsWith("$ownPackage.", ignoreCase = true)) return false
        return true
    }

    enum class Verdict {
        ACCEPT,

        /** No file at all. */
        NOTHING,

        /** What was handed over could not be read. */
        UNREADABLE,

        /** One address or more is not a file of another app. */
        NOT_FILES,

        /** More files than a launch from outside may bring. */
        TOO_MANY
    }

    /**
     * What to do with a launch: whether its intent could be read
     * ([readable]), whether it came from outside ([outside]) and, for each
     * address in it, whether [isAcceptable] took it. One address that is not
     * acceptable refuses the whole launch. The count is checked first and
     * only for a launch from outside; Recap's own picker keeps its rule that
     * what does not fit in the queue is listed as left out.
     */
    fun verdict(
        readable: Boolean,
        outside: Boolean,
        acceptable: List<Boolean>,
        maxFiles: Int = ImportBatch.MAX_FILES
    ): Verdict = when {
        !readable -> Verdict.UNREADABLE
        acceptable.isEmpty() -> Verdict.NOTHING
        outside && acceptable.size > maxFiles -> Verdict.TOO_MANY
        acceptable.any { !it } -> Verdict.NOT_FILES
        else -> Verdict.ACCEPT
    }

    /**
     * Whether the question "Add these files?" may be shown, and its answer
     * taken, now: only for a launch from outside that has not been answered
     * yet, and never while the app lock is engaged ([locked]).
     */
    fun mayAsk(outside: Boolean, confirmed: Boolean, locked: Boolean): Boolean =
        outside && !confirmed && !locked

    /**
     * Whether a launch may go on with its files, without a question, now:
     * one of Recap's own, or one from outside that was agreed to, and never
     * while the app lock is engaged ([locked]).
     */
    fun mayStart(outside: Boolean, confirmed: Boolean, locked: Boolean): Boolean =
        (!outside || confirmed) && !locked

    /**
     * How long Add stays greyed out each time the question comes into view,
     * in ms. The app that sent the files is the one in front when the
     * question appears, and could time it so that a tap the user was about
     * to make on that app lands on Add.
     */
    const val ADD_DELAY_MS = 500L

    /**
     * Extras Android itself acts on in a screen's launch intent when the
     * screen finishes, stops or starts another one: an autofill service's
     * token for bringing its Save prompt back. On Android 8.1 and 9, and up
     * to 12L on a phone without an autofill service, a value there that is
     * not such a token makes that step throw, outside any handler of
     * Recap's, which ends the process and a recording running in it. Recap
     * is never opened from an autofill Save prompt, so nothing is lost when
     * they go. These are the platform's own names; its constants for them
     * are not public.
     */
    val PLATFORM_EXTRAS = listOf(
        "android.view.autofill.extra.RESTORE_SESSION_TOKEN",
        "android.view.autofill.extra.RESTORE_CROSS_ACTIVITY"
    )

    /**
     * What a screen another app can start does with its launch intent right
     * after it has unpacked the extras under [guarded], as a step of its own
     * so that it runs however the unpack ended. [unpacked]: whether that
     * worked. When it did, [drop] removes each of [PLATFORM_EXTRAS]. When it
     * did not, [dropAll] removes the extras whole: what failed to unpack is
     * left half read, possibly with one of those in the half, or fails again
     * each time it is looked at, the platform's own look included. A launch
     * like that carries nothing the screen uses. Nothing thrown here leaves.
     */
    inline fun dropPlatformExtras(unpacked: Boolean, dropAll: () -> Unit, drop: (String) -> Unit) {
        guarded(Unit) {
            if (unpacked) PLATFORM_EXTRAS.forEach(drop) else dropAll()
        }
    }

    /**
     * [block]'s value, or [fallback] when it throws anything at all.
     *
     * Throwable on purpose, which is unusual in this code. What runs inside
     * handles data another app wrote: the extras of a launch intent, a
     * provider's answers, a caption file. Reading those can end in a
     * BadParcelableException or a ClassCastException, and just as well in an
     * OutOfMemoryError or a StackOverflowError from a made-up size or
     * nesting. Each leaves the process healthy once caught, and none may
     * reach the default handler: that ends the process, and a recording
     * running in it.
     */
    inline fun <T> guarded(fallback: T, block: () -> T): T =
        try {
            block()
        } catch (_: Throwable) {
            fallback
        }
}
