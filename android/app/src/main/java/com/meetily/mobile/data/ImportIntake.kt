package com.meetily.mobile.data

/**
 * The rules for what reaches the import screen from outside it: which
 * launches are Recap's own, which file addresses it takes, when a launch is
 * refused whole and when the user may be asked. Pure, so it is unit-tested;
 * ImportActivity acts on it.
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
