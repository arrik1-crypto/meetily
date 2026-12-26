package com.meetily.mobile

import com.meetily.mobile.diag.BuildStamp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The version in a report names the build too: two builds can carry the same
 * version. The commit comes from CI's environment through a string resource
 * (app/build.gradle.kts), so a local build says nothing.
 */
class BuildStampTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun text(path: String): String =
        listOf(path, "app/$path", "android/app/$path").map(::File).first { it.isFile }.readText()

    private val sources = "src/main/java/com/meetily/mobile"

    @Test
    fun aCommitFollowsTheVersionAndNoCommitAddsNothing() {
        assertEquals(", build 1a2b3c4", BuildStamp.suffix("1a2b3c4"))
        assertEquals("", BuildStamp.suffix(""))
        assertEquals("", BuildStamp.suffix(" "))
    }

    @Test
    fun everyVersionLineCarriesIt() {
        assertTrue(
            "crash and bug reports",
            "append(\"App: Recap \$versionName (\$versionCode)\${BuildStamp.of(context)}\\n\")" in
                text("$sources/diag/CrashLog.kt")
        )
        assertTrue(
            "AI reports",
            "\"\${info.versionName ?: \"?\"} (\$code)\${BuildStamp.of(context)}\"" in
                text("$sources/AiReport.kt")
        )
        // Anything else that reads the version would have to name the build as well.
        val readers = listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
            .map(::File).first { it.isDirectory }.walkTopDown()
            .filter { it.extension == "kt" && ".versionName" in it.readText() }
            .map { it.name }.sorted().toList()
        assertEquals(listOf("AiReport.kt", "CrashLog.kt"), readers)
    }

    @Test
    fun onlyAFullCommitIdOfTheBuildEnvironmentIsUsed() {
        val gradle = text("build.gradle.kts")
        val value = gradle.substringAfter("\"build_commit\",").substringBefore("\n        )")
        assertTrue(value, "System.getenv(\"GITHUB_SHA\")" in value)
        val commit = Regex(Regex("""Regex\("([^"]+)"\)""").find(value)!!.groupValues[1])
        val length = Regex("""\.take\((\d+)\)""").find(value)!!.groupValues[1].toInt()
        val id = "1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d"
        assertTrue(id.matches(commit))
        assertEquals("1a2b3c4", id.take(length))
        for (other in listOf("", "1a2b3c4", id.dropLast(1), id + "0", "g" + id.drop(1), "$id\n", " $id")) {
            assertEquals(other, false, other.matches(commit))
        }
        // The workflows read the version from the first line that names it.
        assertTrue(
            gradle.lineSequence().first { "versionName" in it }.matches(Regex(""" +versionName = "[^"]+""""))
        )
    }
}
