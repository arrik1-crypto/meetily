package com.meetily.mobile

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * How other apps reach the import screen, pinned in the manifest and in the
 * sources: only through an exported alias, which the screen tells from
 * Recap's own launches; every screen another app can start unpacks its
 * launch intent's extras under a guard before anything else; and the import
 * screen never takes a second intent.
 */
class ImportEntryTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val real = "com.meetily.mobile.ImportActivity"
    private val alias = "com.meetily.mobile.ShareImportActivity"

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun source(path: String): File {
        val candidates = listOf("src/main/$path", "app/src/main/$path", "android/app/src/main/$path")
        return candidates.map(::File).firstOrNull { it.isFile }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private val application: Element by lazy {
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(source("AndroidManifest.xml")).documentElement
        manifest.children("application").single()
    }

    /** Direct children only. */
    private fun Element.children(tag: String): List<Element> {
        val out = mutableListOf<Element>()
        var node = firstChild
        while (node != null) {
            if (node is Element && node.tagName == tag) out.add(node)
            node = node.nextSibling
        }
        return out
    }

    private fun Element.attr(name: String): String = getAttributeNS(androidNs, name)

    /** ".MainActivity" and "com.meetily.mobile.MainActivity" are the same class. */
    private fun className(name: String): String =
        if (name.startsWith(".")) "com.meetily.mobile$name" else name

    private fun sourceOf(className: String): String =
        source("java/" + className.replace('.', '/') + ".kt").readText()

    // --- The manifest --------------------------------------------------------

    @Test
    fun theImportScreenItselfIsClosedToOtherApps() {
        val activity = application.children("activity").single { className(it.attr("name")) == real }
        assertEquals("false", activity.attr("exported"))
        assertTrue(activity.children("intent-filter").isEmpty())
    }

    @Test
    fun otherAppsComeInThroughOneAliasThatCarriesTheFilters() {
        val entry = application.children("activity-alias").single()
        // Both written in full: the application id is not the code's package.
        assertEquals(alias, entry.attr("name"))
        assertEquals(real, entry.attr("targetActivity"))
        assertEquals("true", entry.attr("exported"))
        assertFalse(entry.hasAttributeNS(androidNs, "permission"))

        val filters = entry.children("intent-filter")
        val actions = filters.map { f -> f.children("action").map { it.attr("name") }.toSet() }
        assertEquals(
            setOf(
                setOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE"),
                setOf("android.intent.action.VIEW")
            ),
            actions.toSet()
        )
        assertEquals(2, filters.size)
        for (filter in filters) {
            assertEquals(
                listOf("android.intent.category.DEFAULT"),
                filter.children("category").map { it.attr("name") }
            )
            val types = filter.children("data").map { it.attr("mimeType") }.filter { it.isNotEmpty() }
            assertEquals(setOf("audio/*", "video/*", "text/vtt", "application/x-subrip"), types.toSet())
        }
        // "Open with" is offered for content addresses only.
        val view = filters.single { f ->
            f.children("action").any { it.attr("name") == "android.intent.action.VIEW" }
        }
        val schemes = view.children("data").map { it.attr("scheme") }.filter { it.isNotEmpty() }
        assertEquals(listOf("content"), schemes)
    }

    @Test
    fun theAliasComesAfterTheActivityItTargets() {
        val order = mutableListOf<String>()
        var node = application.firstChild
        while (node != null) {
            if (node is Element && (node.tagName == "activity" || node.tagName == "activity-alias")) {
                order.add(className(node.attr("name")))
            }
            node = node.nextSibling
        }
        assertTrue(order.indexOf(real) >= 0)
        assertTrue(order.indexOf(alias) > order.indexOf(real))
    }

    @Test
    fun theScreenTellsTheAliasFromItsOwnClassByName() {
        // What ImportIntake.isOwnLaunch is given: the launch's component and
        // this class's own name, which is the real component's and not the
        // alias's. (Read from the source: a unit test cannot load a screen.)
        val text = sourceOf(real)
        assertTrue(text.contains("\npackage com.meetily.mobile\n") || text.startsWith("package com.meetily.mobile\n"))
        assertTrue(text.contains("\nclass ImportActivity : AppCompatActivity() {"))
        assertTrue(text.contains("incoming?.component?.className, ImportActivity::class.java.name"))
        assertTrue(text.contains("val outside = !ImportIntake.isOwnLaunch("))
    }

    /**
     * The entry check refuses Recap's own providers by their name: every one
     * starts with the application id and a dot (ImportIntake.isAcceptable).
     */
    @Test
    fun everyProviderIsNamedAfterTheApplicationAndClosed() {
        val providers = application.children("provider")
        assertTrue(providers.isNotEmpty())
        for (provider in providers) {
            for (authority in provider.attr("authorities").split(';')) {
                assertTrue(authority, authority.startsWith("\${applicationId}."))
            }
            assertEquals("false", provider.attr("exported"))
        }
    }

    // --- Every screen another app can start ----------------------------------

    /** The classes of the exported activities, an exported alias counting as its target. */
    private fun exportedScreens(): List<String> {
        val direct = application.children("activity")
            .filter { it.attr("exported") == "true" }
            .map { className(it.attr("name")) }
        val aliased = application.children("activity-alias")
            .filter { it.attr("exported") == "true" }
            .map { className(it.attr("targetActivity")) }
        return (direct + aliased).distinct()
    }

    @Test
    fun theScreensOtherAppsCanStartAreTheHomeScreenAndTheImportScreen() {
        // A screen added here needs the same care as these two: see below.
        assertEquals(
            setOf("com.meetily.mobile.MainActivity", real),
            exportedScreens().toSet()
        )
        // No activity leaves "exported" to a default.
        for (activity in application.children("activity") + application.children("activity-alias")) {
            assertTrue(activity.attr("name"), activity.attr("exported") in setOf("true", "false"))
        }
    }

    /**
     * Up to Android 12L the platform unpacks a launch intent's extras itself
     * when a screen finishes, stops or starts another one, and extras another
     * app built can make that throw with no handler of ours around it. So
     * each such screen unpacks them first thing in onCreate, inside
     * ImportIntake.guarded, with a call on the intent itself.
     */
    @Test
    fun everyScreenAnotherAppCanStartUnpacksItsExtrasUnderTheGuardFirst() {
        val call = "hasExtra(Intent.EXTRA_STREAM)"
        for (screen in exportedScreens()) {
            val text = sourceOf(screen)
            assertTrue("$screen never makes the call", text.contains(call))
            val onCreate = text.substringAfter("override fun onCreate(savedInstanceState: Bundle?) {", "")
            assertTrue("$screen has no onCreate", onCreate.isNotEmpty())
            val beforeSuper = onCreate.substringBefore("super.onCreate(")
            assertTrue(
                "$screen must unpack the extras before super.onCreate",
                beforeSuper.contains(call) || beforeSuper.contains("readIncoming()")
            )
            // The call sits directly inside the guard.
            val guardAt = text.lastIndexOf("ImportIntake.guarded(", text.indexOf(call))
            assertTrue("$screen makes the call outside the guard", guardAt >= 0)
            val between = text.substring(guardAt, text.indexOf(call))
            assertEquals("$screen: $between", 1, between.count { it == '{' })
            assertEquals("$screen: $between", 0, between.count { it == '}' })
            // An exported screen that took a later intent as its own would
            // have to unpack that one the same way; none does.
            assertFalse("$screen replaces its intent", text.contains("setIntent("))
        }
    }

    /** Index just past the block that opens at the first '{' from [from]. */
    private fun blockEnd(text: String, from: Int): Int {
        var depth = 0
        var i = text.indexOf('{', from)
        assertTrue("no block after $from", i >= 0)
        while (i < text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return i + 1
            }
            i++
        }
        fail("the block from $from never closes")
        throw IllegalStateException()
    }

    /**
     * On Android 8.1 and 9 the platform hands an autofill extra of the launch
     * intent to the autofill service when a screen finishes or stops, in a
     * call that a made-up value makes throw outside any handler. Each screen
     * another app can start drops those extras before super.onCreate, and all
     * of them when the unpack failed. That is a step of its own after the
     * unpack's guard: inside it, a throwing unpack would skip the step while
     * the half-read extras keep what was read before the failure.
     */
    @Test
    fun everyScreenAnotherAppCanStartDropsTheExtrasThePlatformActsOn() {
        val call = "hasExtra(Intent.EXTRA_STREAM)"
        val drop = "ImportIntake.dropPlatformExtras("
        for (screen in exportedScreens()) {
            val text = sourceOf(screen)
            val at = text.indexOf(drop)
            assertTrue("$screen never drops them", at >= 0)
            assertEquals("$screen drops them in two places", at, text.lastIndexOf(drop))
            val unpackAt = text.indexOf(call)
            val guardEnd = blockEnd(text, text.lastIndexOf("ImportIntake.guarded(", unpackAt))
            assertTrue("$screen drops them inside the unpack's guard or before it", at > guardEnd)
            val args = text.substring(at, text.indexOf(")\n", at))
            assertTrue(args, args.contains("dropAll = { intent?.replaceExtras(Bundle()) }"))
            assertTrue(args, args.contains("drop = { intent?.removeExtra(it) }"))

            val onCreate = text.substringAfter("override fun onCreate(savedInstanceState: Bundle?) {", "")
            val beforeSuper = onCreate.substringBefore("super.onCreate(")
            if (!beforeSuper.contains(drop)) {
                // The import screen: in readIncoming, which onCreate calls
                // before super.onCreate.
                assertTrue("$screen drops them after super.onCreate", beforeSuper.contains("readIncoming()"))
                val body = text.substringAfter("private fun readIncoming(): Incoming =", "")
                    .substringBefore("\n    private fun ")
                assertTrue("$screen drops them outside readIncoming", body.contains(drop))
            }
        }
    }

    /**
     * Add is greyed out for a moment each time the question comes into view:
     * when it is shown, and when the screen comes back with it still up. It
     * becomes tappable only when that moment is over.
     */
    @Test
    fun addIsHeldOffEachTimeTheQuestionComesIntoView() {
        val text = sourceOf(real)
        val show = text.substringAfter("private fun showConfirmWhenAllowed() {", "")
            .substringBefore("\n    }\n")
        assertTrue(show.isNotEmpty())
        val build = show.indexOf("AlertDialog.Builder(")
        assertTrue(build >= 0)
        // Already up: held off again, and no second question.
        val again = show.substring(0, build).substringAfter("confirmDialog?.let {", "")
        assertTrue(again, again.contains("holdAdd(it)") && again.contains("return"))
        // Just shown: held off.
        val shown = show.substringAfter(".showSecure()", "")
        assertTrue(shown, shown.contains("holdAdd(it)"))

        val hold = text.substringAfter("private fun holdAdd(dialog: AlertDialog) {", "")
            .substringBefore("\n    }\n")
        val off = hold.indexOf("add.isEnabled = false")
        val later = hold.indexOf("add.postDelayed(")
        assertTrue(hold, off >= 0 && later > off)
        assertTrue(hold, hold.indexOf("add.isEnabled = true") > later)
        assertTrue(hold, hold.contains("ImportIntake.ADD_DELAY_MS)"))
        // Nothing else turns Add back on.
        assertEquals(1, Regex("""isEnabled = true""").findAll(hold).count())
        assertEquals(2, Regex("""add\.isEnabled""").findAll(text).count())
    }

    @Test
    fun theImportScreenReadsTheCallersExtrasInOnePlaceAfterUnpackingThem() {
        val text = sourceOf(real)
        val body = text.substringAfter("private fun readIncoming(): Incoming =", "")
            .substringBefore("\n    private fun ")
        assertTrue(body.isNotEmpty())
        val unpack = body.indexOf("hasExtra(Intent.EXTRA_STREAM)")
        assertTrue(unpack >= 0)
        for (read in listOf(".data", ".action", "getParcelableExtra", "getParcelableArrayListExtra", ".component")) {
            val at = body.indexOf(read)
            assertTrue("$read is not read there", at >= 0)
            assertTrue("$read is read before the extras are unpacked", at > unpack)
        }
        // Nowhere else, and nothing that reads them by another route.
        val code = text.replace(body, "").lines().filterNot {
            val t = it.trim()
            t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
        }.joinToString("\n")
        for (read in listOf(
            "getParcelableExtra", "getParcelableArrayListExtra", "getStringExtra", "getBooleanExtra",
            "getIntExtra", "getLongExtra", ".extras", "getExtras", "clipData", "getClipData",
            "referrer", "getReferrer", "getBundleExtra", "getSerializableExtra", "hasExtra"
        )) {
            assertFalse("$read outside readIncoming", code.contains(read))
        }
    }

    /**
     * The launch's origin and files are read from the intent the screen was
     * created with. A second intent delivered to a screen that is up must
     * change neither, so the screen does not take one.
     */
    @Test
    fun theImportScreenNeverTakesASecondIntent() {
        val text = sourceOf(real)
        assertFalse(text.contains("override fun onNewIntent"))
        assertFalse(text.contains("setIntent("))
    }

    private fun function(text: String, header: String): String {
        assertTrue(header, text.contains(header))
        return text.substringAfter(header).substringBefore("\n    }\n")
    }

    @Test
    fun aLaunchFromOutsideAsksBeforeItClassifiesAnything() {
        val onCreate = sourceOf(real)
            .substringAfter("override fun onCreate(savedInstanceState: Bundle?) {")
            .substringBefore("\n    private fun refuse(")
        assertFalse(onCreate.contains("classifyAndStart("))
        // Every file onCreate leaves to be gone on with is behind a check
        // that the launch is Recap's own, or was agreed to.
        val starts = Regex("""awaitingStart = uris""").findAll(onCreate).map { it.range.first }.toList()
        assertEquals(2, starts.size)
        for (at in starts) {
            val before = onCreate.substring(0, at)
            val guard = maxOf(
                before.lastIndexOf("if (external && !confirmed) {"),
                before.lastIndexOf("if (external) {")
            )
            assertTrue(guard >= 0)
            val between = before.substring(guard)
            assertTrue(between, between.contains("askToAdd(uris)") && between.contains("return"))
            assertFalse(between, between.contains("awaitingStart ="))
        }
    }

    /**
     * Recap's picker is another app's screen, and a file can come from it
     * while Recap is still locked. Files are gone on with in two places: when
     * the user taps Add, and from onResume, which runs again after the
     * unlock. Both ask the app lock first, and neither goes on twice.
     */
    @Test
    fun noFileIsGoneOnWithWhileRecapIsLocked() {
        val text = sourceOf(real)
        // The two calls, and the function itself.
        assertEquals(3, Regex("""classifyAndStart\(""").findAll(text).count())

        assertTrue(function(text, "override fun onResume() {").contains("\n        startWhenAllowed()"))
        val start = function(text, "private fun startWhenAllowed() {")
        val steps = listOf(
            "val uris = awaitingStart ?: return",
            "if (isFinishing || isDestroyed) return",
            "if (!ImportIntake.mayStart(external, confirmed, AppLock.shouldLock(this))) return",
            "awaitingStart = null",
            "classifyAndStart(uris, permissionRequested = awaitingPermission)"
        )
        assertEquals(steps.map { start.indexOf(it) }.sorted(), steps.map { start.indexOf(it) })
        assertTrue(start, start.contains(steps.first()))
        assertEquals(2, Regex("""startWhenAllowed\(\)""").findAll(text).count())

        val added = function(text, "private fun onConfirmed(")
        val asked = added.indexOf(
            "if (!ImportIntake.mayAsk(external, confirmed, AppLock.shouldLock(this))) return"
        )
        assertTrue(added, asked >= 0 && added.indexOf("classifyAndStart(uris, ") > asked)
    }

    /**
     * The question about files from outside is shown only while Recap is
     * unlocked. When the lock comes back it goes from the screen, which is
     * no answer: the files keep waiting, and the next unlock asks again.
     */
    @Test
    fun theQuestionIsShownOnlyWhileRecapIsUnlocked() {
        val show = function(sourceOf(real), "private fun showConfirmWhenAllowed() {")
        val locked = "if (!ImportIntake.mayAsk(external, confirmed, AppLock.shouldLock(this))) {"
        assertTrue(show, show.indexOf(locked) in 0 until show.indexOf("confirmDialog?.let {"))
        val gone = show.substringAfter(locked).substringBefore("\n        }\n")
        assertTrue(gone, gone.contains("\n            confirmDialog?.dismiss()\n            return"))
        assertFalse(gone, gone.contains("awaitingConfirm") || gone.contains("finish()"))
        assertTrue(show, show.contains(".setOnDismissListener { confirmDialog = null }"))
        val back = function(sourceOf(real), "override fun onResume() {")
        assertTrue(back, back.contains("\n        showConfirmWhenAllowed()\n"))
    }

    /**
     * Whether a launch came from outside is taken from the launch alone, and
     * whether it was agreed to from the tap on Add, kept across a
     * re-creation. Files that still wait for the unlock then were not
     * started: the next screen waits with them again.
     */
    @Test
    fun whereALaunchCameFromAndWhatWasAgreedToIsNotGuessed() {
        val text = sourceOf(real)
        assertTrue(text.contains("\n        external = incoming.external\n"))
        assertEquals(1, Regex("""\n +external = """).findAll(text).count())

        val restored = "confirmed = savedInstanceState?.getBoolean(STATE_CONFIRMED, false) ?: false"
        assertTrue(text.contains("\n        $restored\n"))
        assertTrue(function(text, "private fun onConfirmed(").contains("\n        confirmed = true\n"))
        assertEquals(2, Regex("""\n +confirmed = """).findAll(text).count())

        val kept = function(text, "override fun onSaveInstanceState(outState: Bundle) {")
        assertTrue(kept, kept.contains("outState.putBoolean(STATE_CONFIRMED, confirmed)"))
        assertTrue(kept, kept.contains("outState.putBoolean(STATE_STARTED, started && !queueing)"))
        assertTrue(
            text.contains("val handedOn = savedInstanceState?.getBoolean(STATE_STARTED, true) ?: false")
        )
    }

    /**
     * A screen re-created while Android asks whether Recap may show
     * notifications gets the answer to that. It does not ask once more.
     */
    @Test
    fun theQuestionAboutNotificationsIsPutOnce() {
        val text = sourceOf(real)
        val state = "STATE_AWAITING_PERMISSION"
        val kept = function(text, "override fun onSaveInstanceState(outState: Bundle) {")
        assertTrue(kept, kept.contains("outState.putBoolean($state, awaitingPermission)"))
        val back = text.substringAfter(
            "awaitingPermission = savedInstanceState.getBoolean($state, false)", ""
        )
        assertTrue(back.trimStart().startsWith("awaitingStart = uris"))
        for (asking in listOf("private fun resumePreStart(", "private fun startBatch(")) {
            val body = function(text, asking)
            assertTrue(
                body, body.contains(
                    "if (!permissionRequested) {\n                notificationPermission.launch("
                )
            )
        }
        val classify = function(text, "private fun classifyAndStart(")
        assertTrue(classify, classify.contains("resumePreStart(only, permissionRequested)"))
        assertTrue(classify, classify.contains("startBatch(files, permissionRequested)"))
    }

    /**
     * Whatever the answer, the import goes on: at once when the file is
     * known by then, and otherwise as soon as it is.
     */
    @Test
    fun theAnswerAboutNotificationsStopsNoImport() {
        val text = sourceOf(real)
        val one = function(text, "private fun resumePreStart(")
        assertTrue(
            one, one.contains(
                "if (permissionAnswered) {\n                beginImport(file, downloaded)\n" +
                    "                return\n            }\n" +
                    "            pendingStart = { beginImport(file, downloaded) }\n" +
                    "            awaitingPermission = true\n"
            )
        )
        val several = function(text, "private fun startBatch(")
        assertTrue(several, several.contains(" &&\n            !permissionAnswered\n        ) {"))
        assertTrue(
            several, several.contains(
                "pendingStart = { chooseBatchModel(files, downloaded) }\n" +
                    "            awaitingPermission = true\n"
            )
        )
        val answered = text.substringAfter("private val notificationPermission =", "")
            .substringBefore("\n    private fun ")
        assertTrue(answered, answered.contains(") { _ ->\n"))
        val steps = listOf(
            "val start = pendingStart\n", "pendingStart = null\n", "awaitingPermission = false\n",
            "permissionAnswered = true\n", "if (!isFinishing && !isDestroyed) start?.invoke()\n"
        )
        for (step in steps) assertTrue(step, answered.contains(step))
    }
}
