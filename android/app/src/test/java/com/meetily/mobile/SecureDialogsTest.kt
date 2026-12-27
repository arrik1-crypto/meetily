package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * "Hide content from screenshots" reaches a dialog only when the dialog asks
 * for it, as it has a window of its own (SecureDialogs.kt). In Settings and
 * on a meeting, those that show something of the user's have to: a
 * passphrase or a name being typed, a person's name, a summary style, the
 * address of the user's AI server.
 */
class SecureDialogsTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun source(name: String): String {
        val path = "src/main/java/com/meetily/mobile/$name"
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** The body of the function that starts with [header], indented by [indent]. */
    private fun body(source: String, header: String, indent: String = "    "): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n$indent}\n")
    }

    /**
     * Every AlertDialog in [source]: the function it is made in, and the last
     * call on its builder, which is how it is shown. The calls stand on lines
     * of their own, indented alike; a dialog written otherwise counts as plain.
     */
    private fun dialogs(source: String): List<Pair<String, String>> {
        val lines = source.lines()
        val start = Regex("""^ {4}(?:\w+ )*fun (\w+)\(""")
        var function = ""
        return lines.mapIndexedNotNull { i, line ->
            start.find(line)?.let { function = it.groupValues[1] }
            if ("AlertDialog.Builder(" !in line) return@mapIndexedNotNull null
            val indent = lines[i + 1].takeWhile { it == ' ' }
            val calls = lines.drop(i + 1).takeWhile { it.isBlank() || it.startsWith(indent) }
                .filter { it.startsWith("$indent.") }
            function to (calls.lastOrNull() ?: line).trim()
        }
    }

    private fun isCovered(shown: String): Boolean = shown.startsWith(".showSecure()")

    @Test
    fun whatTheUserTypedOrNamedIsCovered() {
        val covered = mapOf(
            "SettingsActivity.kt" to listOf(
                "promptExportPassphrase", "promptRestorePassphrase",
                "startEnrollment", "recordEnrollment",
                "showVoicesDialog", "confirmDeleteVoice", "deleteVoice",
                // A headset is often named after its owner.
                "showMicDeviceDialog",
                // The address of the user's AI server, which the screen
                // behind them shows and hides.
                "askKeyMove", "confirmPlainHttp", "onCertificate", "askAutoSend", "commitSave",
                "confirmForgetCertificate", "confirmEndpointSummaries", "confirmEndpointTitles"
            ),
            "MeetingDetailActivity.kt" to listOf(
                "chooseTemplateAndSummarize", "showCustomTemplateMenu", "showNewTemplateDialog"
            ),
            "LocalNetworkUi.kt" to listOf("showPermissionDialog")
        )
        for ((file, functions) in covered) {
            val shown = dialogs(source(file)).groupBy({ it.first }, { it.second })
            for (function in functions) {
                val here = shown[function].orEmpty()
                assertEquals("$file $function $here", 1, here.size)
                assertTrue("$file $function $here", isCovered(here.single()))
            }
        }
        // The styles once more, for automatic summaries.
        val choice = body(source("SettingsActivity.kt"), "styleButton.setOnClickListener {", "        ")
        assertTrue(choice, "SummaryTemplates.allWithCustom(this)" in choice)
        assertTrue(choice, ".showSecure()" in choice)
    }

    @Test
    fun everyOtherDialogShowsNothingOfTheUsers() {
        // Looked at one by one: fixed texts, counts, dates, models. A new
        // dialog that shows more than that needs showSecure(); one that
        // does not is added here.
        val plain = mapOf(
            "SettingsActivity.kt" to setOf(
                "askKeepOrReplace", "askToAttachCrash", "beginSave", "confirmOfflineOff",
                "confirmSystemEngine", "doRestore", "runRestore",
                // When automatic summaries run; the styles are tested above.
                "setUpAutoWork",
                "showDiarizeModelDialog", "showExportChoice", "showMicTuningDialog"
            ),
            "MeetingDetailActivity.kt" to setOf(
                "confirmCheckAccuracy", "confirmDeletePhoto", "confirmDeleteSegment",
                "explainNoSubtitles", "maybeOfferCheckReview", "showExportDialog"
            )
        )
        for ((file, known) in plain) {
            val shown = dialogs(source(file)).filterNot { isCovered(it.second) }.map { it.first }
            assertTrue(file, shown.isNotEmpty())
            assertEquals(file, emptyList<String>(), shown.filterNot { it in known })
        }
    }

    /** The list a Spinner opens is a window of its own too, and nobody is handed it. */
    @Test
    fun theOpenListsOfThePassageDialogAreCovered() {
        val passage = source("PassageUi.kt")
        val row = body(
            passage, "override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {",
            "            "
        )
        // The list, not one of its rows: a row arrives after the window was set up.
        assertEquals(
            listOf("AppLock.secureWindowOf(parent)", "return super.getDropDownView(position, convertView, parent)"),
            row.trim().lines().map { it.trim() }
        )
        // The dialog that has the lists, and the one with the progress.
        assertEquals(2, passage.split("AppLock.secure(dialog)\n").size - 1)
        // All four lists are filled that way.
        val filled = Regex("""(\w+)\.adapter = (\w+)\(""").findAll(passage).toList()
        assertEquals(listOf("fromLine", "toLine", "spinner"), filled.map { it.groupValues[1] })
        assertEquals(setOf("adapter"), filled.map { it.groupValues[2] }.toSet())

        val secure = body(source("security/AppLock.kt"), "fun secureWindowOf(view: View) {")
        val steps = listOf(
            "if (!AppSettings(view.context).secureScreen) return\n",
            "view.doOnAttach {\n",
            "val root = it.rootView\n",
            "if (params.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return@doOnAttach\n",
            "params.flags = params.flags or WindowManager.LayoutParams.FLAG_SECURE\n",
            ".updateViewLayout(root, params)\n"
        ).map { secure.indexOf(it) }
        assertTrue("$steps in $secure", steps.first() >= 0)
        assertEquals(secure, steps.sorted(), steps)
    }

    /** Whatever else opens a list over a screen needs the same. There is nothing else so far. */
    @Test
    fun noOtherListOpensAWindowOfItsOwn() {
        val main = listOf("src/main", "app/src/main", "android/app/src/main").map(::File).first { it.isDirectory }
        fun naming(folder: String, what: Regex): Set<String> {
            val files = File(main, folder).walkTopDown().filter { it.isFile }.toList()
            assertTrue("$folder ${files.size}", files.size > 30)
            val comment = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
            return files.filter { what.containsMatchIn(it.readText().replace(comment, "")) }.map { it.name }.toSet()
        }
        val opening = Regex("""Spinner\b|AutoCompleteTextView|DropdownMenu|PopupMenu|PopupWindow""")
        assertEquals(setOf("passage_range_dialog.xml"), naming("res/layout", opening))
        assertEquals(setOf("PassageUi.kt"), naming("java", opening))
    }

    @Test
    fun aCoveredDialogIsSecuredBeforeItIsShown() {
        val show = body(source("SecureDialogs.kt"), "fun AlertDialog.Builder.showSecure()", "")
        val secured = show.indexOf("AppLock.secure(dialog)")
        assertTrue(show, secured > show.indexOf("val dialog = create()"))
        assertTrue(show, show.indexOf("dialog.show()") > secured)
    }
}
