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
 * script to refusing them; nothing else runs it. Skipped where no python3
 * works (CI has one).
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

    /** Null where there is no python3 to start. */
    private fun python(vararg args: String): Run? {
        val out = folder.newFile()
        val err = folder.newFile()
        val process = try {
            ProcessBuilder("python3", *args).redirectOutput(out).redirectError(err).start()
        } catch (_: IOException) {
            return null
        }
        assertTrue("python3 did not end", process.waitFor(5, TimeUnit.MINUTES))
        // Python ends a line on Windows with \r\n.
        return Run(process.exitValue(), out.readText().replace("\r\n", "\n"), err.readText())
    }

    private fun run(vararg args: String): Run {
        // Windows without Python has a python3 that starts, says where to
        // get one and fails.
        Assume.assumeTrue("python3 is not available", python("--version")?.status == 0)
        return python("-I", script.path, *args)!!
    }

    @Test
    fun theSelfTestPasses() {
        val run = run("--self-test")
        assertEquals(run.out + run.err, 0, run.status)
    }

    @Test
    fun aFileWithoutACertificateEndsWithAStatus() {
        val file = File(folder.root, "unsigned.apk").apply { writeText("not a zip") }
        // With /, which the script goes by for the name, on Windows too.
        val run = run(file.invariantSeparatorsPath)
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
