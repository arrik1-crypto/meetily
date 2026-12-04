package com.meetily.mobile

import com.meetily.mobile.data.ImportBatch
import com.meetily.mobile.data.ImportIntake
import com.meetily.mobile.data.ImportIntake.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What reaches the import screen from outside it: which launches are Recap's
 * own, which addresses are taken, when a launch is refused whole, when the
 * user may be asked, and that reading what another app handed over can never
 * end the process.
 */
class ImportIntakeTest {

    private val real = "com.meetily.mobile.ImportActivity"
    private val pkg = "com.recap.mobile"

    // --- Whose launch --------------------------------------------------------

    @Test
    fun onlyTheRealClassIsRecapsOwnLaunch() {
        assertTrue(ImportIntake.isOwnLaunch(real, real))
        assertFalse(ImportIntake.isOwnLaunch("com.meetily.mobile.ShareImportActivity", real))
        assertFalse(ImportIntake.isOwnLaunch(null, real))
        assertFalse(ImportIntake.isOwnLaunch("", real))
        assertFalse(ImportIntake.isOwnLaunch("com.meetily.mobile.MainActivity", real))
        assertFalse(ImportIntake.isOwnLaunch("COM.MEETILY.MOBILE.IMPORTACTIVITY", real))
    }

    // --- Which addresses -----------------------------------------------------

    @Test
    fun aContentAddressOfAnotherAppIsTaken() {
        assertTrue(ImportIntake.isAcceptable("content", "com.android.providers.media.documents", pkg))
        assertTrue(ImportIntake.isAcceptable("content", "media", pkg))
        assertTrue(ImportIntake.isAcceptable("content", "0@com.android.externalstorage.documents", pkg))
        // Another app whose name only starts like Recap's.
        assertTrue(ImportIntake.isAcceptable("content", "com.recap.mobilex.files", pkg))
    }

    @Test
    fun anythingButAContentAddressIsRefused() {
        val authority = "com.android.providers.downloads.documents"
        for (scheme in listOf("file", "http", "https", "rtsp", "android.resource", "data", "", "CONTENT", "Content")) {
            assertFalse(scheme, ImportIntake.isAcceptable(scheme, authority, pkg))
        }
        assertFalse(ImportIntake.isAcceptable(null, authority, pkg))
    }

    @Test
    fun anAddressWithoutAProviderIsRefused() {
        assertFalse(ImportIntake.isAcceptable("content", null, pkg))
        assertFalse(ImportIntake.isAcceptable("content", "", pkg))
        assertFalse(ImportIntake.isAcceptable("content", "   ", pkg))
        assertFalse(ImportIntake.isAcceptable("content", "0@", pkg))
    }

    @Test
    fun recapsOwnProvidersAreRefusedHoweverTheyAreWritten() {
        for (authority in listOf(
            "com.recap.mobile",
            "com.recap.mobile.fileprovider",
            "com.recap.mobile.androidx-startup",
            "COM.RECAP.MOBILE.FILEPROVIDER",
            "0@com.recap.mobile.fileprovider",
            "10@com.recap.mobile.fileprovider",
            "a@b@com.recap.mobile.fileprovider",
            " com.recap.mobile.fileprovider "
        )) {
            assertFalse(authority, ImportIntake.isAcceptable("content", authority, pkg))
        }
    }

    // --- The whole launch ----------------------------------------------------

    private fun yes(n: Int) = List(n) { true }

    @Test
    fun aLaunchThatCouldNotBeReadIsRefusedBeforeAnythingElse() {
        assertEquals(Verdict.UNREADABLE, ImportIntake.verdict(false, true, emptyList()))
        assertEquals(Verdict.UNREADABLE, ImportIntake.verdict(false, true, yes(3)))
        assertEquals(Verdict.UNREADABLE, ImportIntake.verdict(false, false, listOf(true, false)))
        assertEquals(Verdict.UNREADABLE, ImportIntake.verdict(false, true, yes(500)))
    }

    @Test
    fun aLaunchWithNoFileHoldsNothing() {
        assertEquals(Verdict.NOTHING, ImportIntake.verdict(true, true, emptyList()))
        assertEquals(Verdict.NOTHING, ImportIntake.verdict(true, false, emptyList()))
    }

    @Test
    fun oneAddressThatIsNotAFileRefusesTheWholeLaunch() {
        assertEquals(Verdict.ACCEPT, ImportIntake.verdict(true, true, yes(3)))
        assertEquals(Verdict.NOT_FILES, ImportIntake.verdict(true, true, listOf(true, false, true)))
        assertEquals(Verdict.NOT_FILES, ImportIntake.verdict(true, false, listOf(false)))
        assertEquals(Verdict.NOT_FILES, ImportIntake.verdict(true, false, yes(60) + false))
    }

    @Test
    fun aShareMayBringFortyFilesAndNoMore() {
        assertEquals(40, ImportBatch.MAX_FILES)
        assertEquals(Verdict.ACCEPT, ImportIntake.verdict(true, true, yes(40)))
        assertEquals(Verdict.TOO_MANY, ImportIntake.verdict(true, true, yes(41)))
        // By count first: the addresses of an oversized share are not weighed.
        assertEquals(Verdict.TOO_MANY, ImportIntake.verdict(true, true, yes(40) + false))
        assertEquals(Verdict.TOO_MANY, ImportIntake.verdict(true, true, yes(3), maxFiles = 2))
    }

    @Test
    fun recapsOwnPickerIsNotHeldToTheCount() {
        // What does not fit in the queue is listed as left out, as before.
        assertEquals(Verdict.ACCEPT, ImportIntake.verdict(true, false, yes(41)))
        assertEquals(Verdict.ACCEPT, ImportIntake.verdict(true, false, yes(500)))
    }

    // --- When the user may be asked ------------------------------------------

    @Test
    fun theQuestionIsOnlyForAnUnansweredLaunchFromOutsideWhileUnlocked() {
        assertTrue(ImportIntake.mayAsk(outside = true, confirmed = false, locked = false))
        assertFalse(ImportIntake.mayAsk(outside = true, confirmed = false, locked = true))
        assertFalse(ImportIntake.mayAsk(outside = true, confirmed = true, locked = false))
        assertFalse(ImportIntake.mayAsk(outside = true, confirmed = true, locked = true))
        for (confirmed in listOf(false, true)) {
            for (locked in listOf(false, true)) {
                assertFalse(ImportIntake.mayAsk(outside = false, confirmed = confirmed, locked = locked))
            }
        }
    }

    // --- Nothing thrown gets out ---------------------------------------------

    @Test
    fun whateverIsThrownTheFallbackComesBack() {
        assertEquals("ok", ImportIntake.guarded("fallback") { "ok" })
        val thrown: List<Throwable> = listOf(
            RuntimeException("bad parcel"),
            ClassCastException(),
            IllegalStateException(),
            java.io.IOException(),
            OutOfMemoryError(),
            StackOverflowError(),
            NoClassDefFoundError(),
            AssertionError()
        )
        for (t in thrown) {
            assertEquals(t.toString(), "fallback", ImportIntake.guarded("fallback") { throw t })
        }
    }

    @Test
    fun aRealStackOverflowIsSurvived() {
        fun dive(n: Int): Int = dive(n + 1) + 1
        assertEquals(-1, ImportIntake.guarded(-1) { dive(0) })
    }
}
