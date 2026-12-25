package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * scripts/make_upload_key.sh ends by saying where the signing key's four
 * values go. They belong in the environment that the job that signs runs in
 * (PLAY_RELEASE.md, section 1), and in nothing the jobs that build the app
 * can be given, which run the build tools and the engines' sources.
 */
class UploadKeyScriptTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun text(vararg places: String): String =
        places.map(::File).first { it.isFile }.readText()

    /** What the script prints at the end, as one line. */
    private val said = text(
        "../scripts/make_upload_key.sh",
        "scripts/make_upload_key.sh",
        "android/scripts/make_upload_key.sh"
    ).substringAfterLast("cat <<EOF").replace(Regex("\\s+"), " ")

    private val signJob = text(
        "../../.github/workflows/sign-android.yml",
        "../.github/workflows/sign-android.yml",
        ".github/workflows/sign-android.yml"
    )

    @Test
    fun theFourValuesGoToTheEnvironmentOfTheSignJob() {
        val environment = Regex("""(?m)^ +environment: (\S+)$""").find(signJob)!!.groupValues[1]
        val place = said.indexOf("Settings → Environments → $environment → Environment secrets")
        val first = said.indexOf("ANDROID_KEYSTORE_BASE64")
        assertTrue(said, place >= 0 && first > place)
        for (name in listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")) {
            assertTrue(name, said.indexOf(" ANDROID_$name ") > first)
        }
    }

    @Test
    fun theyMustNotAlsoBeRepositorySecrets() {
        assertTrue(said, "must not also exist as repository secrets" in said)
        assertFalse(said, "New repository secret" in said)
    }
}
