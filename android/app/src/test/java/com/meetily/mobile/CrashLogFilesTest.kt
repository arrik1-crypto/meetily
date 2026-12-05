package com.meetily.mobile

import com.meetily.mobile.diag.CrashLog
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CrashLogFilesTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("crashlogs").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun touch(name: String) = File(dir, name).apply { writeText(name) }

    @Test
    fun onlyTextReportsCountAndTheyListOldestFirst() {
        touch("crash-1732000000300-exit.tombstone1.pb")
        touch("crash-1732000000300-exit.txt")
        touch("crash-1732000000100.txt")
        touch("crash-1732000000200.txt")
        touch("notes.tmp")
        assertEquals(
            listOf(
                "crash-1732000000100.txt",
                "crash-1732000000200.txt",
                "crash-1732000000300-exit.txt"
            ),
            CrashLog.reports(dir).map { it.name }
        )
    }

    @Test
    fun pruneKeepsRoomForOneMoreAndTakesAttachmentsAlong() {
        touch("crash-1732000000100-exit.txt")
        touch("crash-1732000000100-exit.tombstone1.pb")
        touch("crash-1732000000200.txt")
        touch("crash-1732000000300-exit.txt")
        touch("crash-1732000000300-exit.tombstone1.pb")
        touch("crash-1732000000300-exit.tombstone2.pb")
        touch("stray.bin")
        CrashLog.prune(dir)
        assertEquals(
            setOf(
                "crash-1732000000200.txt",
                "crash-1732000000300-exit.txt",
                "crash-1732000000300-exit.tombstone1.pb",
                "crash-1732000000300-exit.tombstone2.pb"
            ),
            dir.list()!!.toSet()
        )
    }

    @Test
    fun aReportAndTheFilesBesideItShareTheTimeInTheirNames() {
        assertEquals(1732000000300L, CrashLog.timeOf("crash-1732000000300.txt"))
        assertEquals(1732000000300L, CrashLog.timeOf("crash-1732000000300-exit.txt"))
        assertEquals(1732000000300L, CrashLog.timeOf("crash-1732000000300-exit.tombstone1.pb"))
        assertEquals(null, CrashLog.timeOf("stray.bin"))
        assertEquals(null, CrashLog.timeOf("crash-.txt"))
        assertEquals(null, CrashLog.timeOf("crash-99999999999999999999999.txt"))
    }

    @Test
    fun expireTakesAReportAndItsTombstoneTogetherAtThirtyDays() {
        val day = 24L * 60 * 60 * 1000
        val now = 1_800_000_000_000L
        val old = now - 30 * day
        val young = now - 30 * day + 1
        touch("crash-$old-exit.txt")
        touch("crash-$old-exit.tombstone1.pb")
        touch("crash-$young.txt")
        touch("crash-${now + day}.txt")
        touch("stray.bin").setLastModified(now - day)
        assertEquals(2, CrashLog.expire(dir, now))
        assertEquals(
            setOf("crash-$young.txt", "crash-${now + day}.txt", "stray.bin"),
            dir.list()!!.toSet()
        )
    }

    @Test
    fun aReportDatedThirtyDaysOrMoreAheadExpiresWithItsTombstone() {
        // Written while the clock was ahead, then the clock was put right:
        // it would otherwise stay, and stay the newest, for as long again.
        val day = 24L * 60 * 60 * 1000
        val now = 1_800_000_000_000L
        val ahead = now + 30 * day
        val soon = now + 30 * day - 1
        touch("crash-$ahead-exit.txt")
        touch("crash-$ahead-exit.tombstone1.pb")
        touch("crash-$soon.txt")
        touch("stray.bin").setLastModified(now + 31 * day)
        assertEquals(3, CrashLog.expire(dir, now))
        assertEquals(setOf("crash-$soon.txt"), dir.list()!!.toSet())
    }

    @Test
    fun expireGoesByFileTimeForAnyOtherName() {
        val day = 24L * 60 * 60 * 1000
        val now = 1_800_000_000_000L
        touch("stray.bin").setLastModified(now - 31 * day)
        touch("recent.bin").setLastModified(now - day)
        assertEquals(1, CrashLog.expire(dir, now))
        assertEquals(setOf("recent.bin"), dir.list()!!.toSet())
    }

    @Test
    fun expireLeavesAFolderThatIsNotThere() {
        assertEquals(0, CrashLog.expire(File(dir, "missing"), System.currentTimeMillis()))
    }

    @Test
    fun exitReportsAreToldApartByName() {
        assertTrue(CrashLog.isExitReport(File("crash-1732000000300-exit.txt")))
        assertFalse(CrashLog.isExitReport(File("crash-1732000000300.txt")))
        assertFalse(CrashLog.isExitReport(File("crash-1732000000300-exit.tombstone1.pb")))
        val base = CrashLog.newExitReportBase()
        assertTrue(base, base.matches(Regex("crash-\\d{13}-exit")))
        assertFalse(base.contains('.'))
    }
}
