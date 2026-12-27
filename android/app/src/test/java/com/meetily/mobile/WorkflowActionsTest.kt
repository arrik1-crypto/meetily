package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The steps of others that the workflows building, signing and publishing
 * Recap run: each is named by its commit, which nobody can move, with its
 * version beside it for the reader.
 */
class WorkflowActionsTest {

    private val names = listOf("build-android.yml", "sign-android.yml", "release-android.yml")

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun text(name: String): String =
        listOf("../../.github/workflows/$name", "../.github/workflows/$name", ".github/workflows/$name")
            .map(::File).first { it.isFile }.readText()

    /** What each `uses:` line of a workflow names, with its comment. */
    private fun steps(name: String): List<String> = text(name).lines()
        .mapNotNull { Regex("""^\s*(?:- )?uses:\s*(.+)$""").find(it)?.groupValues?.get(1)?.trim() }

    @Test
    fun everyStepOfOthersIsNamedByItsCommit() {
        for (name in names) {
            val steps = steps(name)
            assertTrue(name, steps.isNotEmpty())
            for (step in steps) {
                // The repository's own workflow is taken from the same commit.
                if (step == "./.github/workflows/sign-android.yml") continue
                assertTrue("$name: $step", Regex("""[\w./-]+@[0-9a-f]{40} # v\d+\.\d+\.\d+""").matches(step))
            }
        }
    }

    /**
     * The jobs that sign and publish unpack what the build job made. Versions
     * of the step before 7 could be made to write outside their folder, and
     * versions before 8 only warn about an archive that is not the one
     * uploaded.
     */
    @Test
    fun theBuildsFilesAreUnpackedByAVersionThatKeepsThemInTheirFolder() {
        val used = names.associateWith { name -> steps(name).filter { "/download-artifact@" in it } }
        assertEquals(mapOf("build-android.yml" to 1, "sign-android.yml" to 1, "release-android.yml" to 0), used.mapValues { it.value.size })
        for (step in used.values.flatten()) {
            assertTrue(step, step.substringAfterLast("# v").substringBefore('.').toInt() >= 8)
        }
        // An error is what they do unless told otherwise.
        for (name in names) {
            for (said in Regex("""digest-mismatch:[ \t]*(\S*)""").findAll(text(name))) {
                assertEquals("$name lets an altered archive through", "error", said.groupValues[1])
            }
        }
    }
}
