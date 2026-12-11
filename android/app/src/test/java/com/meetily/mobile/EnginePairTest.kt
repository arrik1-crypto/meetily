package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The two engines are linked into one library over ONE ggml, llama.cpp's:
 * whisper.cpp reuses it and never compiles its own copy. So the whisper.cpp
 * commit pinned in CMakeLists.txt must carry the same ggml as the llama.cpp
 * one. CMakeLists.txt compares the two unpacked trees on every configure
 * (meetily_ggml_pair_files and the block after it) and, only when they
 * match, writes ggml-pair.txt into the build folder; in CI,
 * scripts/check_ggml_pair.py reads that file from every build folder of
 * both modules after the build. Neither runs here (no native build, no
 * network), so these tests keep the two halves from being dropped or
 * drifting apart unnoticed.
 */
class EnginePairTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun find(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() } ?: run {
            fail("${candidates.first()} not found from ${File(".").absolutePath}")
            throw IllegalStateException()
        }

    private fun cmake() = find(
        "src/main/cpp/CMakeLists.txt",
        "app/src/main/cpp/CMakeLists.txt",
        "android/app/src/main/cpp/CMakeLists.txt"
    ).readText()

    private fun script() = find(
        "../scripts/check_ggml_pair.py",
        "scripts/check_ggml_pair.py",
        "android/scripts/check_ggml_pair.py"
    ).readText()

    private fun workflow(name: String) = find(
        "../../.github/workflows/$name",
        "../.github/workflows/$name",
        ".github/workflows/$name"
    ).readText()

    /** The quoted strings of a Python tuple `NAME = ("a", "b")`, in order. */
    private fun pythonTuple(text: String, name: String): List<String> {
        val body = Regex("""(?m)^$name = \(([^)]*)\)""").find(text)?.groupValues?.get(1)
            ?: run {
                fail("check_ggml_pair.py has no $name tuple")
                throw IllegalStateException()
            }
        return Regex(""""([^"]+)"""").findAll(body).map { it.groupValues[1] }.toList()
    }

    @Test
    fun configureComparesTheTwoGgmlTreesAfterFetchingThem() {
        val text = cmake()
        val fetched = text.indexOf("FetchContent_MakeAvailable(llama_cpp whisper_cpp)")
        val listed = text.indexOf("meetily_ggml_pair_files(\"\${MEETILY_GGML_A}\"")
        val whisperListed = text.indexOf("meetily_ggml_pair_files(\"\${MEETILY_GGML_B}\"")
        val stop = text.indexOf("if (MEETILY_GGML_PROBLEMS)")
        val library = text.indexOf("add_library(\${NATIVE_LIB} SHARED")
        assertTrue("the engines are fetched", fetched >= 0)
        assertTrue("llama.cpp's ggml is listed after the fetch", listed > fetched)
        assertTrue("whisper.cpp's ggml is listed after the fetch", whisperListed > fetched)
        assertTrue("a difference stops the configure", stop > listed && stop > whisperListed)
        assertTrue(
            "the check comes before the library is defined",
            library > stop
        )
        assertTrue(
            "the stop is a FATAL_ERROR",
            text.indexOf("message(FATAL_ERROR", stop) in stop until library
        )
        assertTrue(
            "llama.cpp's tree is the one from FetchContent",
            text.contains("set(MEETILY_GGML_A \"\${llama_cpp_SOURCE_DIR}/ggml\")")
        )
        assertTrue(
            "whisper.cpp's tree is the one from FetchContent",
            text.contains("set(MEETILY_GGML_B \"\${whisper_cpp_SOURCE_DIR}/ggml\")")
        )
    }

    @Test
    fun onlyAPassingConfigureLeavesTheFileCiReadsFromBothModules() {
        val text = cmake()
        val path = text.indexOf("set(MEETILY_GGML_PAIR_FILE \"\${CMAKE_BINARY_DIR}/ggml-pair.txt\")")
        val removed = text.indexOf("file(REMOVE \"\${MEETILY_GGML_PAIR_FILE}\")")
        val compared = text.indexOf("meetily_ggml_pair_files(\"\${MEETILY_GGML_A}\"")
        val stop = text.indexOf("if (MEETILY_GGML_PROBLEMS)")
        val stopEnd = text.indexOf("endif()", stop)
        val written = text.indexOf("file(WRITE \"\${MEETILY_GGML_PAIR_FILE}\"")
        val library = text.indexOf("add_library(\${NATIVE_LIB} SHARED")
        assertTrue("the file goes into the CMake build folder", path >= 0)
        assertTrue("a stale copy is deleted before comparing", removed > path && compared > removed)
        assertTrue("the comparison can stop the configure", stop > compared && stopEnd > stop)
        assertTrue(
            "the FATAL_ERROR is inside that if",
            text.indexOf("message(FATAL_ERROR", stop) in stop until stopEnd
        )
        assertTrue("the file is written only past the stop", written > stopEnd)
        assertTrue("and before the library is defined", library > written)

        val write = text.substring(written, text.indexOf(")\n", written))
        val keys = Regex(""""([a-z0-9.-]+) \$\{""").findAll(write).map { it.groupValues[1] }.toList()
        val py = script()
        assertEquals("CMake writes the keys the script reads, in order", pythonTuple(py, "KEYS"), keys)
        assertEquals("the script reads both modules", listOf("app", "native-v82"), pythonTuple(py, "MODULES"))
        assertTrue("the script reads ggml-pair.txt", py.contains("NAME = \"ggml-pair.txt\""))
        assertTrue(
            "the script holds the files to both pinned commits",
            py.contains("MEETILY_LLAMA_CPP_COMMIT") && py.contains("MEETILY_WHISPER_CPP_COMMIT")
        )
    }

    @Test
    fun bothWorkflowsCheckThePairingAfterTheBuild() {
        for (name in listOf("build-android.yml", "release-android.yml")) {
            val text = workflow(name)
            val built = text.lastIndexOf("./gradlew --no-daemon assembleRelease")
            val selfTest = text.indexOf("python3 android/scripts/check_ggml_pair.py --self-test")
            val check = text.indexOf("python3 android/scripts/check_ggml_pair.py\n")
            assertTrue("$name builds with assembleRelease", built >= 0)
            assertTrue("$name runs the pair check's self-test", selfTest >= 0)
            assertTrue("$name runs the pair check over the build folders", check >= 0)
            assertTrue("$name checks the pairing after the build", check > built && selfTest > built)
        }
    }
}
