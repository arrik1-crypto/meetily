package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Play bundle is built for a release only, so a build file that can no
 * longer make one would show on the day of the upload. What it depends on is
 * held here: no ABI splits, which the build tool refuses for a bundle, and
 * the processor types named instead. That also keeps out the 32-bit
 * libraries another library brings.
 */
class PlayBundleTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun text(path: String): String =
        listOf("../../$path", "../$path", path).map(::File).first { it.isFile }.readText()

    /** The build file without the lines that are only comment. */
    private val gradle = text("android/app/build.gradle.kts").lines()
        .filterNot { it.trimStart().startsWith("//") }.joinToString("\n")

    private val release = text(".github/workflows/release-android.yml")

    private val engineAbis = Regex(""""([^"]+)"""").findAll(gradle.substringAfter("\nval engineAbis = ").substringBefore("\n"))
        .map { it.groupValues[1] }.toList()

    @Test
    fun aBundleIsBuiltWithoutSplitsAndNamesItsProcessorTypes() {
        assertEquals(listOf("arm64-v8a", "x86_64"), engineAbis)
        val splits = gradle.substringAfter("\n    splits {\n").substringBefore("\n    }\n")
        assertTrue(splits, "isEnable = !playBundle\n" in splits)
        assertTrue(splits, "include(*engineAbis.toTypedArray())\n" in splits)
        val defaults = gradle.substringAfter("\n    defaultConfig {\n").substringBefore("\n    }\n")
        val named = defaults.substringAfter("if (playBundle) {\n", "").lines().take(3).map { it.trim() }
        assertEquals(listOf("ndk {", "abiFilters += engineAbis", "}"), named)
        assertEquals("one place names them", 1, Regex("abiFilters").findAll(gradle).count())
        assertTrue("useLegacyPackaging = !playBundle\n" in gradle)
    }

    /** By the property the release workflow gives, and by the task of a build by hand. */
    @Test
    fun theReleaseBuildsTheBundleAndTheApksInRunsOfTheirOwn() {
        val decided = gradle.substringAfter("\nval playBundle = ").substringBefore("\n\n")
        val property = Regex("""^project\.hasProperty\("(\w+)"\) \|\|\n""").find(decided)?.groupValues?.get(1)
        assertTrue(decided, property != null)
        assertTrue(decided, """gradle.startParameter.taskNames.any { it.substringAfterLast(':').startsWith("bundle") }""" in decided)
        val runs = release.lines().map { it.trim() }.filter { it.startsWith("./gradlew ") && "Release" in it }
        assertEquals(
            listOf("./gradlew --no-daemon -P$property bundleRelease", "./gradlew --no-daemon assembleRelease"), runs
        )
    }

    /** What the release checks in the bundle and the APKs is what is built. */
    @Test
    fun theReleaseChecksTheProcessorTypesThatAreBuilt() {
        val checks = release.split("python3 android/scripts/check_16kb_alignment.py").drop(1).filterNot { it.startsWith(" --self-test") }
        assertEquals(2, checks.size)
        for (check in checks) {
            val asked = Regex("""--abi (\S+)""").findAll(check.substringBefore("\n\n")).map { it.groupValues[1] }.toList()
            assertEquals(engineAbis, asked)
        }
        assertTrue(release.substringAfter("python3 android/scripts/check_jni_exports.py").substringBefore("\n\n").let {
            "android/app/build/outputs/bundle/release/*.aab" in it && "android/app/build/outputs/apk/release/*.apk" in it
        })
    }
}
