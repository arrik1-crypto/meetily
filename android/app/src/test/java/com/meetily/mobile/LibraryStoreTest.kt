package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.CopyAside
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.PassageSwap
import com.meetily.mobile.data.SafeFiles
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The library's light listings, the path check every stored file name goes
 * through, and the restore gate built on it.
 */
class LibraryStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun sample(): Meeting =
        Meeting(id = "m1", title = "Team \"standup\" \\ 3/14", createdAtMs = 42L).apply {
            notes = "line one\nline two ünïcode"
            summary = "Summary {with} [brackets], and \"quotes\""
            tags.add("client-x")
            starred = true
            audioFile = "m1.aac"
            actionItems.add(ActionItem("Send deck", "Ana", false, 99L))
            segments.add(
                TranscriptSegment(
                    timestampMs = 1L,
                    text = "hello [world] {x}",
                    speaker = "Ana",
                    audioMs = 500L,
                    words = listOf(WordStamp(0L, "hello"), WordStamp(10L, "\"world\""))
                )
            )
            segments.add(TranscriptSegment(timestampMs = 2L, text = "no words here"))
        }

    @Test
    fun lightParse_keepsEverythingButTheWordTimings() {
        val meeting = sample()
        val light = Meeting.fromJson(
            LightJson.parse(meeting.toJson().toString(), null, setOf("words"))
        )
        // Word timings are the only difference from a full round trip.
        val expected = Meeting.fromJson(meeting.toJson())
        for (i in expected.segments.indices) {
            expected.segments[i] = expected.segments[i].copy(words = null)
        }
        assertEquals(expected.toJson().toString(), light.toJson().toString())
        assertNull(light.segments[0].words)
        assertEquals("hello [world] {x}", light.segments[0].text)
        assertEquals(500L, light.segments[0].audioMs)
    }

    @Test
    fun lightParse_withTopLevelFieldsReadsOnlyThose() {
        val light = Meeting.fromJson(
            LightJson.parse(
                sample().toJson().toString(),
                setOf("id", "title", "createdAtMs", "actionItems"),
                setOf("words")
            )
        )
        assertEquals("m1", light.id)
        assertEquals("Team \"standup\" \\ 3/14", light.title)
        assertEquals(42L, light.createdAtMs)
        assertEquals(99L, light.actionItems.single().remindAtMs)
        assertTrue(light.segments.isEmpty())
        assertEquals("", light.summary)
        assertFalse(light.starred)
    }

    @Test
    fun lightParse_rejectsTruncatedFilesLikeAFullParse() {
        val text = sample().toJson().toString()
        var failures = 0
        // Cut inside the word arrays, inside strings and at the very end.
        for (cut in listOf(text.length - 1, text.length / 2, text.indexOf("words") + 12)) {
            try {
                LightJson.parse(text.substring(0, cut), null, setOf("words"))
            } catch (_: org.json.JSONException) {
                failures++
            }
        }
        assertEquals(3, failures)
    }

    /** `{"id":"m1","<key>":[[…]]}` with [arrays] arrays inside one another. */
    private fun nested(key: String, arrays: Int): String =
        "{\"id\":\"m1\",\"$key\":" + "[".repeat(arrays) + "]".repeat(arrays) + ",\"title\":\"t\"}"

    private fun parses(text: String, drop: Set<String> = emptySet(), keep: Set<String>? = null): Boolean = try {
        LightJson.parse(text, keep, drop)
        true
    } catch (_: org.json.JSONException) {
        false
    }

    @Test
    fun lightParse_readsNoDeeperThanItsLimit() {
        assertEquals(64, LightJson.MAX_DEPTH)
        // The object is level 1, so its 63rd array is level 64.
        assertTrue(parses(nested("notes", LightJson.MAX_DEPTH - 1)))
        assertFalse(parses(nested("notes", LightJson.MAX_DEPTH)))
        // Far past any stack, and still a JSONException, not an Error.
        assertFalse(parses(nested("notes", 200_000)))
        // Objects count like arrays.
        val objects = "{\"a\":".repeat(LightJson.MAX_DEPTH) + "1" + "}".repeat(LightJson.MAX_DEPTH)
        assertTrue(parses(objects))
        assertFalse(parses("{\"a\":$objects}"))
    }

    @Test
    fun lightParse_holdsSkippedMembersToTheSameLimit() {
        // Left out by name, or by not being among the members asked for.
        assertTrue(parses(nested("words", LightJson.MAX_DEPTH - 1), drop = setOf("words")))
        assertFalse(parses(nested("words", LightJson.MAX_DEPTH), drop = setOf("words")))
        assertFalse(parses(nested("words", 200_000), drop = setOf("words")))
        val deep = nested("extra", 200_000)
        try {
            LightJson.parse(deep, setOf("id", "title"), emptySet())
            org.junit.Assert.fail("expected a JSONException")
        } catch (_: org.json.JSONException) {
        }
        // The header is read from the start and stops before the nesting.
        assertEquals("m1", LightJson.parseLeading(deep, setOf("id")).getString("id"))
        // A skipped string may hold brackets without counting as nesting.
        val brackets = "{\"id\":\"m1\",\"words\":[\"" + "[".repeat(500) + "\"]}"
        assertTrue(parses(brackets, drop = setOf("words")))
    }

    /** [text] read for the members that name files, as the library and Recently deleted read it. */
    private fun names(text: String): Meeting =
        Meeting.fromJson(LightJson.parse(text, com.meetily.mobile.data.Trash.ENTRY_FIELDS + "id", setOf("words")))

    @Test
    fun lightParse_aSkippedMemberReadsLikeAFullParse_orTheFileDoesNotRead() {
        // A single-quoted string holding ']': a full parse reads it as one
        // string, and a walk that knows only double quotes would end the
        // array there and take what follows for the meeting's own members.
        val quoted = "{\"id\":\"n1\",\"title\":\"t\",\"createdAtMs\":1," +
            "\"x\":[ '], \"audioFile\":\"x1.aac\", \"photos\":[\"x1_1.jpg\"], \"y\":[ ' ]}"
        val whole = Meeting.fromJson(LightJson.parse(quoted, null, emptySet()))
        assertNull(whole.audioFile)
        assertTrue(whole.photos.isEmpty())
        assertFalse(parses(quoted, keep = com.meetily.mobile.data.Trash.ENTRY_FIELDS + "id"))
        // Android's reader skips comments and reads a '"' inside an unquoted
        // word as part of it: neither is walked, whichever reader runs.
        val hidden = "\"audioFile\":\"x1.aac\", \"photos\":[\"x1_1.jpg\"], \"y\":["
        for (member in listOf("[ /* ] , $hidden */ ]", "[ # ] , $hidden\n ]", "[ a\"b\" ]", "[ 1 \"b\" ]")) {
            val text = "{\"id\":\"n1\",\"x\":$member}"
            assertFalse(member, parses(text, keep = setOf("id", "audioFile", "photos")))
            assertFalse(member, parses(text, drop = setOf("x")))
        }
        // Everything org.json writes still reads, whatever its strings hold.
        val awkward = sample().apply {
            notes = "it's /* not */ a # comment // at all, 'quoted' [x] {y} \"z\""
            segments.add(
                TranscriptSegment(
                    timestampMs = 3L, text = "a'b", speaker = "/#'",
                    words = listOf(WordStamp(0L, "'"), WordStamp(5L, "/*"), WordStamp(9L, "#\"]"))
                )
            )
        }
        val text = awkward.toJson().toString()
        assertEquals(awkward.audioFile, names(text).audioFile)
        val light = Meeting.fromJson(LightJson.parse(text, null, setOf("words")))
        assertEquals(awkward.notes, light.notes)
        assertEquals("/#'", light.segments.last().speaker)
        // Indented output too.
        assertEquals(awkward.audioFile, names(awkward.toJson().toString(2)).audioFile)
    }

    @Test
    fun orNull_costsOneUnreadableFileThatFileOnly() {
        assertEquals("m1", LightJson.orNull { LightJson.parse("{\"id\":\"m1\"}", null, emptySet()) }?.getString("id"))
        // Malformed, nested deeper than the stack, or too large to hold.
        assertNull(LightJson.orNull { LightJson.parse("{\"id\":", null, emptySet()) })
        assertNull(LightJson.orNull<String> { throw StackOverflowError() })
        assertNull(LightJson.orNull<String> { throw OutOfMemoryError() })
        // Any other Error is not this file's doing and is not swallowed.
        try {
            LightJson.orNull<String> { throw LinkageError("not caught") }
            org.junit.Assert.fail("expected the LinkageError")
        } catch (e: LinkageError) {
            assertEquals("not caught", e.message)
        }
    }

    @Test
    fun safeFiles_acceptsOnlyPlainNames() {
        assertTrue(SafeFiles.isPlainName("m1.json"))
        assertTrue(SafeFiles.isPlainName("abc_123.jpg"))
        assertFalse(SafeFiles.isPlainName(null))
        assertFalse(SafeFiles.isPlainName(""))
        assertFalse(SafeFiles.isPlainName("."))
        assertFalse(SafeFiles.isPlainName(".."))
        assertFalse(SafeFiles.isPlainName("../voice_profiles.json"))
        assertFalse(SafeFiles.isPlainName("a/b"))
        assertFalse(SafeFiles.isPlainName("a\\b"))
        assertFalse(SafeFiles.isPlainName("a\u0000b"))
    }

    @Test
    fun safeFiles_childNeverLeavesTheDirectory() {
        val dir = folder.newFolder("audio")
        assertEquals(File(dir, "m1.aac"), SafeFiles.child(dir, "m1.aac"))
        val escaped = SafeFiles.child(dir, "../voice_profiles.json")
        assertEquals(dir.canonicalPath, escaped.canonicalFile.parentFile!!.canonicalPath)
        assertFalse(escaped.exists())
    }

    @Test
    fun restore_rejectsMeetingsThatNameFilesOutsideTheirStores() {
        assertTrue(BackupManager.isRestorable(sample(), "m1.json"))
        // The id must be the file it arrived in.
        assertFalse(BackupManager.isRestorable(sample(), "other.json"))
        val badId = Meeting(id = "../voice_profiles", title = "x", createdAtMs = 1L)
        assertFalse(BackupManager.isRestorable(badId, "voice_profiles.json"))
        assertFalse(
            BackupManager.isRestorable(sample().apply { audioFile = "../voice_profiles.json" }, "m1.json")
        )
        assertFalse(
            BackupManager.isRestorable(sample().apply { photos.add("../llm-models/x.gguf") }, "m1.json")
        )
        assertFalse(
            BackupManager.isRestorable(
                sample().apply { attachmentsList.add(Attachment("..", "x")) }, "m1.json"
            )
        )
    }

    @Test
    fun restore_refusesARecordingNamedLikeAFolderInTheAudioFolder() {
        // A file of that name in the audio folder, restored before the
        // folder exists, would stop clips or passage removal working.
        for (folder in listOf(com.meetily.mobile.export.ClipExporter.CLIPS_DIR, PassageSwap.WORK_DIR)) {
            assertFalse(BackupManager.isRestorable(sample().apply { audioFile = folder }, "m1.json"))
            assertFalse(BackupManager.isRestorable(sample().apply { clearVoiceFile = folder }, "m1.json"))
        }
        // Names the app gives its own recordings still pass.
        assertTrue(
            BackupManager.isRestorable(
                sample().apply {
                    audioFile = "m1.m4a"
                    clearVoiceFile = "m1_clear.wav"
                },
                "m1.json"
            )
        )
    }

    @Test
    fun restore_refusesAPhotoOrAttachmentNamedLikeTheFolderCopiesGoIn() {
        // A file of that name in photos or attachments would stop every
        // later photo or file being added from a meeting page.
        assertEquals(".copying", CopyAside.DIR)
        assertFalse(
            BackupManager.isRestorable(sample().apply { photos.add(CopyAside.DIR) }, "m1.json")
        )
        assertFalse(
            BackupManager.isRestorable(
                sample().apply { attachmentsList.add(Attachment(CopyAside.DIR, "x")) }, "m1.json"
            )
        )
        // Names the app gives its own files still pass.
        assertTrue(
            BackupManager.isRestorable(
                sample().apply {
                    photos.add("m1_1732000000000.jpg")
                    attachmentsList.add(Attachment("m1_1732000000000_.copying", ".copying"))
                },
                "m1.json"
            )
        )
    }

    @Test
    fun restore_refusesNamesLongerThanAFileNameCanBe() {
        val longest = "a".repeat(BackupManager.MAX_NAME_BYTES - 4) + ".jpg"
        assertTrue(BackupManager.isFileName(longest))
        assertFalse(BackupManager.isFileName("a$longest"))
        assertFalse(BackupManager.isFileName(null))
        // Counted in UTF-8 bytes, as the filesystem counts them.
        assertTrue(BackupManager.isFileName("é".repeat(127) + "a"))
        assertFalse(BackupManager.isFileName("é".repeat(128)))
        val tooLong = "a$longest"
        assertTrue(BackupManager.isRestorable(sample().apply { photos.add(longest) }, "m1.json"))
        assertFalse(BackupManager.isRestorable(sample().apply { photos.add(tooLong) }, "m1.json"))
        assertFalse(BackupManager.isRestorable(sample().apply { audioFile = tooLong }, "m1.json"))
        assertFalse(BackupManager.isRestorable(sample().apply { clearVoiceFile = tooLong }, "m1.json"))
        assertFalse(
            BackupManager.isRestorable(sample().apply { attachmentsList.add(Attachment(tooLong, "x")) }, "m1.json")
        )
        // The id is held to its file's name, ".json" included.
        val id = "i".repeat(BackupManager.MAX_NAME_BYTES - 5)
        assertTrue(BackupManager.isRestorable(Meeting(id = id, title = "x", createdAtMs = 1L), "$id.json"))
        assertFalse(BackupManager.isRestorable(Meeting(id = "i$id", title = "x", createdAtMs = 1L), "i$id.json"))
        assertEquals(255, BackupManager.MAX_NAME_BYTES)
    }

    @Test
    fun atomicJson_countsWritesPerFile() {
        val dir = folder.root
        val file = File(dir, "g.json")
        val before = AtomicJson.generation(file)
        AtomicJson.write(dir, "g.json", "{}")
        val after = AtomicJson.generation(file)
        assertNotEquals(before, after)
        // A write to another file is not a write to this one.
        AtomicJson.write(dir, "h.json", "{}")
        assertEquals(after, AtomicJson.generation(file))
    }
}
