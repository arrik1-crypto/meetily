package com.meetily.mobile

import com.meetily.mobile.llm.LocalLlmModels
import com.meetily.mobile.whisper.AlignerModels
import com.meetily.mobile.whisper.DiarizationModels
import com.meetily.mobile.whisper.NemoModels
import com.meetily.mobile.whisper.WhisperModels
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
 * scripts/model_hashes.py reads the model catalogues as text and compares
 * what upstream serves with their pins. These hold it to reading every
 * catalogue as the app does, and to the exit status its workflow goes by.
 * Nothing is looked up: Hugging Face and GitHub are stand-ins. Skipped where
 * no python3 works (CI has one).
 */
class ModelHashesScriptTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Unit tests run from the module directory; the others are fallbacks. */
    private val scripts: File = listOf("../scripts", "scripts", "android/scripts").map(::File)
        .first { File(it, "model_hashes.py").isFile }

    private class Run(val status: Int, val out: String, val err: String)

    /** Null where there is no python3 to start. */
    private fun python(vararg args: String): Run? {
        val out = folder.newFile()
        val err = folder.newFile()
        val process = try {
            ProcessBuilder("python3", *args).redirectOutput(out).redirectError(err).apply {
                // The script adds its table to a workflow run's page.
                environment().remove("GITHUB_STEP_SUMMARY")
            }.start()
        } catch (_: IOException) {
            return null
        }
        assertTrue("python3 did not end", process.waitFor(5, TimeUnit.MINUTES))
        // Python ends a line on Windows with \r\n.
        return Run(process.exitValue(), out.readText().replace("\r\n", "\n"), err.readText())
    }

    /** Runs [code] with the script imported as m, and [args] after it; -B leaves no cache beside it. */
    private fun run(code: String, vararg args: String): Run {
        // Windows without Python has a python3 that starts, says where to
        // get one and fails.
        Assume.assumeTrue("python3 is not available", python("--version")?.status == 0)
        val driver = folder.newFile().apply {
            writeText("import sys\nsys.path.insert(0, sys.argv.pop(1))\nimport model_hashes as m\n" + code)
        }
        return python("-I", "-B", driver.path, scripts.path, *args)!!
    }

    @Test
    fun itReadsEveryCatalogueAsTheAppDoes() {
        fun line(vararg parts: String?) = parts.joinToString(" ") { it ?: "-" }
        val expected =
            LocalLlmModels.ALL.map { line("llm/LocalLlmModels.kt", it.key, it.url, it.revision, it.sha256) } +
                WhisperModels.ALL.map {
                    line("whisper/WhisperModels.kt", it.key, it.copy(revision = null).url, it.revision, it.sha256)
                } +
                NemoModels.ALL.flatMap { m ->
                    m.files.map {
                        val url = m.copy(revision = null).urlFor(it)
                        line("whisper/NemoModels.kt", "${m.key}/${it.name}", url, m.revision, it.sha256)
                    }
                } +
                DiarizationModels.ALL.map {
                    line("whisper/DiarizationModels.kt", it.key, it.url, null, it.sha256)
                } +
                AlignerModels.ALL.map { line("whisper/AlignerModels.kt", it.key, it.url, null, it.sha256) }
        val run = run(
            """
            for rel in m.CATALOGUES:
                for e in m.catalogue_entries(rel):
                    print(rel, e["key"], e["url"], e["revision"] or "-", e["sha256"] or "-")
            """.trimIndent()
        )
        assertEquals(run.err, 0, run.status)
        assertEquals(expected.joinToString("\n"), run.out.trimEnd())
        // In a catalogue that is new here as well: no file without its SHA-256.
        for (row in run.out.trimEnd().lines()) {
            assertTrue(row, Regex("[0-9a-f]{64}").matches(row.substringAfterLast(' ')))
        }
    }

    @Test
    fun itKnowsEveryCatalogueThatPinsAFile() {
        val main = listOf("src/main", "app/src/main", "android/app/src/main")
            .map { File(it, "java/com/meetily/mobile") }.first { it.isDirectory }
        val catalogues = main.walkTopDown().filter { it.extension == "kt" && "val sha256: String" in it.readText() }
            .map { it.relativeTo(main).invariantSeparatorsPath }.toSortedSet()
        assertTrue("$catalogues", catalogues.size >= 5)
        val run = run("print(*sorted(m.CATALOGUES), sep='\\n')")
        assertEquals(run.err, catalogues.joinToString("\n"), run.out.trimEnd())
    }

    /**
     * The script's table and status when upstream has [replaced] files:
     * "hub" on Hugging Face's main branches, "github" in the releases, whose
     * files may also be "unreadable" (too large to hash). With "refused",
     * Hugging Face answers nothing.
     */
    private fun table(replaced: String, vararg args: String): Run = run(
        """
        replaced = sys.argv.pop(1)
        pins = {e["url"]: e["sha256"] or "0" * 64 for rel in m.CATALOGUES for e in m.catalogue_entries(rel)}
        other = "f" * 64

        def hub(repo, commit, directory):
            if replaced == "refused":
                raise OSError("HTTP Error 429: Too Many Requests")
            at = "https://huggingface.co/%s/resolve/main/" % repo
            moved = commit == "main" and replaced == "hub"
            return {url[len(at):]: {"lfs": {"oid": other if moved else sha, "size": 1}}
                    for url, sha in pins.items() if url.startswith(at)}

        def github(url, limit):
            return "-", {"github": other, "unreadable": "UNKNOWN"}.get(replaced, pins[url]), 1

        m.hf_commit = lambda repo, rev: rev
        m.hf_tree = hub
        m.lookup_other = github
        sys.exit(m.main())
        """.trimIndent(),
        replaced, *args
    )

    /** How many rows of the table end in [status]. */
    private fun Run.rows(status: String): Int =
        out.lines().count { it.startsWith("| ") && it.substringBeforeLast(" |").substringAfterLast("| ").startsWith(status) }

    @Test
    fun aFileThatIsNotThePinnedOneEndsWithAStatus() {
        val pinned = LocalLlmModels.ALL.size + WhisperModels.ALL.size + NemoModels.ALL.sumOf { it.files.size }
        val archive = AlignerModels.DEFAULT

        val same = table("nothing")
        assertEquals(same.out + same.err, 0, same.status)
        assertTrue(same.out, same.rows("ok") > pinned)
        assertEquals(same.out, 0, same.rows("MISMATCH") + same.rows("CHANGED") + same.rows("not checked"))

        // A release asset has only the one address, so its replacement is
        // what the app would be given, and refuse.
        val release = table("github")
        assertEquals(release.out + release.err, 1, release.status)
        assertEquals(release.out, pinned, release.rows("ok"))
        assertTrue(release.out, release.out.lines().any { archive.key in it && it.endsWith("| MISMATCH (${archive.sha256}) |") })
        assertTrue(release.out, "${release.rows("MISMATCH")} of " in release.out)
        assertTrue(release.out, "file(s) are not the pinned ones" in release.out)

        // One that could not be hashed was not compared.
        val unread = table("unreadable")
        assertEquals(unread.out + unread.err, 0, unread.status)
        assertTrue(unread.out, unread.rows("not checked") > 0)
        assertEquals(unread.out, 0, unread.rows("MISMATCH"))
    }

    @Test
    fun aLookupThatFailsIsNotTakenForAMatch() {
        val pinned = LocalLlmModels.ALL.size + WhisperModels.ALL.size + NemoModels.ALL.sumOf { it.files.size }
        for (args in listOf(emptyArray(), arrayOf("--latest"))) {
            val refused = table("refused", *args)
            assertEquals(refused.out + refused.err, 1, refused.status)
            assertEquals(refused.out, pinned, refused.rows("not checked"))
            assertTrue(refused.out, refused.rows("ok") > 0)
            assertEquals(refused.out, 0, refused.rows("MISMATCH") + refused.rows("CHANGED"))
            assertTrue(refused.err, "$pinned lookup(s) failed" in refused.err)
        }
    }

    /** Its workflow runs it for every change that can move a pin. */
    @Test
    fun aChangedCatalogueStartsTheComparison() {
        val workflow = File(scripts, "../../.github/workflows/model-hashes.yml").readText()
        val paths = workflow.substringAfter("    paths:\n", "").substringBefore("\n  workflow_dispatch:")
            .lines().map { it.trim() }.filter { it.startsWith("- ") }.map { it.removePrefix("- ").trim('\'') }
        assertTrue("$paths", "android/scripts/model_hashes.py" in paths)
        val glob = paths.single { "Models.kt" in it }
        val catalogues = run("print(*m.CATALOGUES, sep='\\n')")
        assertEquals(catalogues.err, 0, catalogues.status)
        for (name in catalogues.out.trim().lines()) {
            assertTrue("$name: $glob", name.endsWith("Models.kt"))
            // GitHub's ** stands for any number of directories, its * for a name.
            val pattern = glob.split("**/").joinToString("(?:.*/)?") { part ->
                part.split("*").joinToString("[^/]*") { Regex.escape(it) }
            }
            assertTrue("$name: $glob", Regex(pattern).matches("android/app/src/main/java/com/meetily/mobile/$name"))
        }
    }

    @Test
    fun aNewUploadShowsOnlyWithLatestAndIsNoError() {
        val pinned = LocalLlmModels.ALL.size + WhisperModels.ALL.size + NemoModels.ALL.sumOf { it.files.size }
        // The pinned commits go on serving the pinned files.
        val usual = table("hub")
        assertEquals(usual.out + usual.err, 0, usual.status)
        assertEquals(usual.out, 0, usual.rows("MISMATCH") + usual.rows("CHANGED"))

        val latest = table("hub", "--latest")
        assertEquals(latest.out + latest.err, 0, latest.status)
        assertEquals(latest.out, pinned, latest.rows("CHANGED"))
        assertFalse(latest.out, "MISMATCH" in latest.out)
        assertTrue(latest.out, "$pinned of " in latest.out)
        assertTrue(latest.out, "file(s) changed since they were pinned" in latest.out)

        val release = table("github", "--latest")
        assertEquals(release.out + release.err, 0, release.status)
        assertTrue(release.out, release.rows("CHANGED") > 0)
        assertEquals(release.out, pinned, release.rows("ok"))
    }
}
