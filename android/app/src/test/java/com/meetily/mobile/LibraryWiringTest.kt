package com.meetily.mobile

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The library's rules are tested on directories in LibraryReadTest; this
 * checks the places that need a Context or a screen to call them, which no
 * unit test can run.
 */
class LibraryWiringTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun moduleFile(path: String): File {
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun source(name: String): String =
        moduleFile("src/main/java/com/meetily/mobile/$name").readText()

    /** The body of the function that starts with [header], indented by [indent]. */
    private fun body(source: String, header: String, indent: String = "    "): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n$indent}\n")
    }

    @Test
    fun theStoresDeletesDropTheCardAfterTheFile() {
        val store = source("data/MeetingStore.kt")
        for (header in listOf("fun delete(id: String)", "fun deleteReturning(id: String, fields: Set<String>)")) {
            val delete = body(store, header)
            val removed = delete.indexOf("file.delete()")
            val forgot = delete.indexOf("forgetCard(file)")
            assertTrue(delete, removed >= 0)
            assertTrue(delete, forgot > removed)
            // After the write lock, not inside it.
            assertTrue(delete, forgot > delete.lastIndexOf("\n        }\n"))
        }
        val forget = body(store, "private fun forgetCard(file: File)")
        assertTrue(forget, "LibraryCards.shared.forget(file.name, cardsCache)" in forget)
    }
}
