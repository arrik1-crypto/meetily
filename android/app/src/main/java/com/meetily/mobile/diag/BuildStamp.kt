package com.meetily.mobile.diag

import android.content.Context
import com.meetily.mobile.R

/**
 * Names the commit a build was made from, after the version in crash, bug
 * and AI reports: two builds can carry the same version. Only a CI build
 * knows its commit (R.string.build_commit, set in app/build.gradle.kts);
 * any other adds nothing.
 */
object BuildStamp {

    /** What follows the version. Never throws: the crash handler asks for it too. */
    fun of(context: Context): String = try {
        suffix(context.getString(R.string.build_commit))
    } catch (_: Throwable) {
        ""
    }

    /** ", build 1a2b3c4" for a commit, "" without one. Pure. */
    internal fun suffix(commit: String): String =
        if (commit.isBlank()) "" else ", build $commit"
}
