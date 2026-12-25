package com.meetily.mobile

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * scripts/apk_cert.py prints the certificate an APK was signed with, and
 * people compare that line. Its self-test makes small files, one for each
 * way a file could be read as signed by someone it was not, and holds the
 * script to refusing them; nothing else runs it. Skipped where there is no
 * python3 (CI has it).
 */
class ApkCertScriptTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Unit tests run from the module directory; the others are fallbacks. */
    private val script: File = listOf(
        "../scripts/apk_cert.py",
        "scripts/apk_cert.py",
        "android/scripts/apk_cert.py"
    ).map(::File).first { it.isFile }

    private class Run(val status: Int, val out: String, val err: String)

    private fun run(vararg args: String): Run {
        val out = folder.newFile()
        val err = folder.newFile()
        val process = try {
            ProcessBuilder("python3", "-I", script.path, *args)
                .redirectOutput(out).redirectError(err).start()
        } catch (_: IOException) {
            null
        }
        Assume.assumeTrue("python3 is not available", process != null)
        assertTrue("apk_cert.py did not end", process!!.waitFor(5, TimeUnit.MINUTES))
        return Run(process.exitValue(), out.readText(), err.readText())
    }

    @Test
    fun theSelfTestPasses() {
        val run = run("--self-test")
        assertEquals(run.out + run.err, 0, run.status)
    }

    @Test
    fun aFileWithoutACertificateEndsWithAStatus() {
        val file = File(folder.root, "unsigned.apk").apply { writeText("not a zip") }
        val run = run(file.path)
        assertEquals("unsigned.apk\n  UNSIGNED (no EOCD)\n", run.out)
        assertEquals(1, run.status)
        assertEquals("a file that is not there", 2, run(File(folder.root, "none.apk").path).status)
        assertEquals("no file at all", 2, run().status)
    }

    @Test
    fun itSaysThatItDoesNotVerifyTheSignature() {
        val file = File(folder.root, "unsigned.apk").apply { writeText("not a zip") }
        val run = run(file.path)
        for (said in listOf(run.err, script.readText().substringBefore("import "))) {
            assertTrue(said, "does not verify the signature" in said)
            assertTrue(said, "apksigner verify --print-certs" in said)
        }
        // Beside the lines that are compared, not among them.
        assertFalse(run.out, "apksigner" in run.out)
    }
}
