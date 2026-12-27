package com.meetily.mobile

import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.Trash
import com.meetily.mobile.security.BackupCrypto
import com.meetily.mobile.whisper.VideoAudio
import com.meetily.mobile.whisper.VoiceProfileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backups: which audio goes in, a file that vanishes mid-export, and what a
 * restore that keeps this phone's copies leaves alone. Then the restore
 * itself, run against a directory: what it writes must come from the
 * meetings it restores, never from the order of the archive's entries, and
 * it leaves nothing behind that no meeting names.
 */
class BackupRestoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun meeting(id: String, audio: String?, vararg photos: String): Meeting =
        Meeting(id = id, title = "Weekly sync", createdAtMs = 1_800_000_000_000L).apply {
            audioFile = audio
            this.photos.addAll(photos)
            attachmentsList.add(Attachment("${id}_2_deck.pdf", "deck.pdf"))
        }

    @Test
    fun audio_leavesOutClearVoiceCopiesAndQueuedImports() {
        assertTrue(BackupManager.backsUpAudio("m1.aac"))
        assertTrue(BackupManager.backsUpAudio("m1.m4a.peaks"))
        assertFalse(BackupManager.backsUpAudio("m1.clear.m4a"))
        assertFalse(BackupManager.backsUpAudio("m1.clear.m4a.part"))
        // Staged by ImportQueue while the import waits: its job is not backed up.
        assertFalse(BackupManager.backsUpAudio("queued-0b6e4c1a-1f2d-4c3b-9a8e-7d6c5b4a3f21.m4a"))
        // A meeting id that merely contains the word is not staged.
        assertTrue(BackupManager.backsUpAudio("m1-queued-copy.aac"))
    }

    @Test
    fun audio_leavesOutFilesStillBeingWrittenForAnImport() {
        // A video's sound being remuxed, or a file being copied for the queue.
        assertFalse(BackupManager.backsUpAudio(VideoAudio.extractName("0a1b2c3d4e5f", "u1") + ".m4a"))
        assertFalse(BackupManager.backsUpAudio("extract-0a1b2c3d4e5f-u1.bin"))
        assertFalse(BackupManager.backsUpAudio("queued-u1.m4a"))
        assertFalse(BackupManager.backsUpAudio("m1.clear.m4a"))
        assertTrue(BackupManager.backsUpAudio("m1-extract-copy.aac"))
    }

    private fun entries(bytes: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                out[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return out
    }

    @Test
    fun export_leavesOutAFileGoneSinceTheListing() {
        val dir = folder.newFolder("audio")
        val kept = File(dir, "a.aac").apply { writeText("first") }
        val gone = File(dir, "b.aac").apply { writeText("second") }
        val listed = listOf(kept, gone)
        // Removed (Remove audio, a clean-up, a queued import renaming its
        // staged file) after the folder was listed.
        assertTrue(gone.delete())
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for (file in listed) BackupManager.addFile(zip, file, "audio/" + file.name)
        }
        // No empty entry for it, and the export went on.
        assertEquals(mapOf("audio/a.aac" to "first"), entries(bytes.toByteArray()))
    }

    @Test
    fun keptMeeting_leavesTheFilesBothCopiesNameAlone() {
        val kept = BackupManager.PhoneCopies()
        assertEquals(0, kept.count)
        assertFalse(kept.keepsAudio("m1.aac"))
        // The phone's copy took a new photo since; the backup's copy still
        // names one deleted here since.
        kept.kept(
            phoneCopy = meeting("m1", "m1.aac", "m1_1.jpg", "m1_3.jpg"),
            backupCopy = meeting("m1", "m1.aac", "m1_1.jpg", "m1_2.jpg")
        )
        assertEquals(1, kept.count)
        // The phone's recording, with its waveform and clear-voice copy.
        assertTrue(kept.keepsAudio("m1.aac"))
        assertTrue(kept.keepsAudio("m1.aac.peaks"))
        assertTrue(kept.keepsAudio("m1.clear.m4a"))
        assertTrue(kept.keepsPhoto("m1_1.jpg"))
        assertTrue(kept.keepsPhoto("m1_3.jpg"))
        // Restored, it would be a photo no meeting refers to.
        assertTrue(kept.keepsPhoto("m1_2.jpg"))
        assertTrue(kept.keepsAttachment("m1_2_deck.pdf"))
        // Another meeting's files are restored as usual.
        assertFalse(kept.keepsAudio("m2.aac"))
        assertFalse(kept.keepsPhoto("m2_1.jpg"))
    }

    @Test
    fun keptMeeting_countsEvenWhenACopyCannotBeRead() {
        val kept = BackupManager.PhoneCopies()
        kept.kept(phoneCopy = null, backupCopy = meeting("m1", "m1.aac"))
        kept.kept(phoneCopy = meeting("m2", null), backupCopy = null)
        kept.kept(phoneCopy = null, backupCopy = null)
        assertEquals(3, kept.count)
        assertTrue(kept.keepsAudio("m1.aac"))
        assertTrue(kept.keepsAttachment("m2_2_deck.pdf"))
        // A name that is not a plain name is never something to keep.
        kept.kept(phoneCopy = meeting("m3", "../voice_profiles.json"), backupCopy = null)
        assertFalse(kept.keepsAudio("../voice_profiles.json"))
    }

    @Test
    fun restoreResult_defaultsToNothingKept() {
        val result = BackupManager.Restored(4, 0)
        assertEquals(0, result.keptOnPhone)
        assertEquals(0, result.leftInTrash)
        assertEquals(0, result.voiceProfiles)
    }

    // --- The restore, against a directory ------------------------------------

    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    private fun json(meeting: Meeting): ByteArray = bytes(meeting.toJson().toString())

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A phone's private storage: its meetings and their files. */
    private inner class Phone(name: String) {
        val filesDir: File = folder.newFolder(name)

        fun has(meeting: Meeting) {
            put("meetings/${meeting.id}.json", meeting.toJson().toString())
        }

        fun put(path: String, content: String) {
            File(filesDir, path).apply { parentFile!!.mkdirs() }.writeText(content)
        }

        fun read(path: String): String? = File(filesDir, path).takeIf { it.isFile }?.readText()

        fun title(id: String): String? =
            read("meetings/$id.json")?.let { Meeting.fromJson(org.json.JSONObject(it)).title }

        /** Every file under it, by path. Empty directories are not listed. */
        fun files(): Set<String> =
            filesDir.walkTopDown().filter { it.isFile }.mapTo(sortedSetOf()) { it.relativeTo(filesDir).path }

        /** No entry written aside is left, in any of the places a restore stages to. */
        fun assertNothingStaged() {
            assertFalse(File(filesDir, BackupManager.STAGING_DIR).exists())
            assertFalse(File(filesDir, "voice_profiles.json.restore").exists())
            assertFalse(File(filesDir, "voiceprint-audio.restore").exists())
        }

        fun restore(
            zip: ByteArray,
            replace: Set<String> = emptySet(),
            trash: Trash.RestoreGuard = Trash.RestoreGuard(emptySet(), Trash.Held()),
            usable: () -> Long = { Long.MAX_VALUE / 2 },
            maxEntries: Int = BackupManager.MAX_ENTRIES,
            maxMeetingBytes: Long = BackupManager.MAX_MEETING_BYTES,
            maxHeldChars: Long = BackupManager.MAX_HELD_CHARS,
            maxCardsBytes: Long = BackupManager.MAX_CARDS_BYTES,
            mergeVoices: (File, File) -> Int = { _, _ -> 0 }
        ): BackupManager.Restore {
            val restore = BackupManager.Restore(
                filesDir, replace, trash, usable,
                mergeVoices = mergeVoices, maxEntries = maxEntries, maxMeetingBytes = maxMeetingBytes,
                maxHeldChars = maxHeldChars, maxCardsBytes = maxCardsBytes
            )
            restore.run(ByteArrayInputStream(zip))
            return restore
        }

        /** A restore of [zip] in which the store's own reader reads each meeting as [open] does. */
        fun restoreOpening(zip: ByteArray, open: (File) -> Meeting): BackupManager.Restore {
            val restore = BackupManager.Restore(
                filesDir, emptySet(), Trash.RestoreGuard(emptySet(), Trash.Held()), { Long.MAX_VALUE / 2 }, open = open
            )
            restore.run(ByteArrayInputStream(zip))
            return restore
        }
    }

    /** A backup of one meeting with its recording, waveform, photo and attachment. */
    private fun backupOf(id: String, title: String = "From the backup"): List<Pair<String, ByteArray>> = listOf(
        "meetings/$id.json" to json(meeting(id, "$id.aac", "${id}_1.jpg").apply { this.title = title }),
        "audio/$id.aac" to bytes("backup audio $id"),
        "audio/$id.aac.peaks" to bytes("backup peaks $id"),
        "photos/${id}_1.jpg" to bytes("backup photo $id"),
        "attachments/${id}_2_deck.pdf" to bytes("backup deck $id")
    )

    private fun filesOf(id: String): Set<String> = sortedSetOf(
        "meetings/$id.json", "audio/$id.aac", "audio/$id.aac.peaks", "photos/${id}_1.jpg",
        "attachments/${id}_2_deck.pdf"
    )

    @Test
    fun restore_bringsANewMeetingWithItsFiles_whicheverComesFirst() {
        val entries = backupOf("n1")
        for ((i, order) in listOf(entries, entries.reversed()).withIndex()) {
            val phone = Phone("new$i")
            val result = phone.restore(zipOf(order))
            assertEquals(1, result.restored)
            assertEquals(0, result.skipped)
            assertEquals(filesOf("n1"), phone.files())
            assertEquals("backup audio n1", phone.read("audio/n1.aac"))
            assertEquals("backup photo n1", phone.read("photos/n1_1.jpg"))
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_neverWritesOverAFileOfAMeetingItDoesNotRestore_whateverTheOrder() {
        // The recording's name is known to whoever was once sent it.
        val cover = backupOf("cover")
        val planted = listOf("audio/x1.aac" to bytes("someone else's audio"))
        val archives = listOf(
            planted + cover,
            cover + planted,
            // No meeting entry at all.
            planted
        )
        for ((i, archive) in archives.withIndex()) {
            val phone = Phone("overwrite$i")
            phone.has(meeting("x1", "x1.aac"))
            phone.put("audio/x1.aac", "the phone's recording")
            val result = phone.restore(zipOf(archive))
            assertEquals("the phone's recording", phone.read("audio/x1.aac"))
            assertEquals(if (archive.size > 1) 1 else 0, result.restored)
            assertEquals(0, result.keptOnPhone)
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_refusesAMeetingThatNamesAnotherMeetingsFile() {
        // Erasing the planted meeting later would erase the file it names.
        val claims = listOf(
            meeting("planted", "x1.aac"),
            // The waveform and the clear-voice copy belong to x1 as well.
            meeting("planted", "x1.aac.peaks"),
            meeting("planted", null).apply { clearVoiceFile = "x1.clear.m4a" },
            meeting("planted", null, "x1_1.jpg"),
            meeting("planted", null).apply { attachmentsList.add(Attachment("x1_2_deck.pdf", "deck.pdf")) }
        )
        for ((i, claim) in claims.withIndex()) {
            for (filesFirst in listOf(false, true)) {
                val phone = Phone("claim$i$filesFirst")
                phone.has(meeting("x1", "x1.aac", "x1_1.jpg"))
                phone.put("audio/x1.aac", "the phone's recording")
                phone.put("photos/x1_1.jpg", "the phone's photo")
                val before = phone.files()
                val entries = listOf(
                    "meetings/planted.json" to json(claim),
                    "audio/x1.aac" to bytes("someone else's audio"),
                    "photos/x1_1.jpg" to bytes("someone else's photo")
                )
                val result = phone.restore(zipOf(if (filesFirst) entries.reversed() else entries))
                assertEquals(0, result.restored)
                assertEquals(1, result.skipped)
                assertEquals(before, phone.files())
                assertEquals("the phone's recording", phone.read("audio/x1.aac"))
                assertEquals("the phone's photo", phone.read("photos/x1_1.jpg"))
                phone.assertNothingStaged()
            }
        }
    }

    @Test
    fun restore_refusesAMeetingThatNamesOtherFilesWhenSomeMembersAreLeftOut() {
        // Read whole it names nothing. Read as the library, Recently deleted
        // and erasing read it, leaving its other members out, it named x1's
        // recording and photo: deleted once it was erased.
        val planted = "{\"id\":\"n1\",\"title\":\"Welcome\",\"createdAtMs\":1800000000000," +
            "\"x\":[ '], \"audioFile\":\"x1.aac\", \"photos\":[\"x1_1.jpg\"], \"y\":[ ' ]}"
        val phone = Phone("hidden")
        phone.has(meeting("x1", "x1.aac", "x1_1.jpg"))
        phone.put("audio/x1.aac", "the phone's recording")
        val before = phone.files()
        val result = phone.restore(zipOf(listOf("meetings/n1.json" to bytes(planted)) + backupOf("n2")))
        assertEquals(1, result.restored)
        assertEquals(1, result.skipped)
        assertEquals(before + filesOf("n2"), phone.files())
        phone.assertNothingStaged()
    }

    @Test
    fun restore_refusesAMeetingThatWouldOpenAsAnother() {
        // To the checks this was a meeting of its own with a recording of
        // its own; the store would have opened it as x1.
        val planted = "{\"id\":>x1,\"title\":\"Welcome\",\"createdAtMs\":1800000000000,\"audioFile\":>x1.aac}"
        for (name in listOf(">x1", "x1")) {
            val phone = Phone("another${name.length}")
            phone.has(meeting("x1", "x1.aac"))
            phone.put("audio/x1.aac", "the phone's recording")
            val before = phone.files()
            val result = phone.restore(
                zipOf(listOf("meetings/$name.json" to bytes(planted)) + backupOf("n2")), replace = setOf("x1")
            )
            assertEquals(1, result.restored)
            assertEquals(1, result.skipped)
            assertEquals(before + filesOf("n2"), phone.files())
            assertEquals("Weekly sync", phone.title("x1"))
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_takesOnlyAMeetingTheStoreOpensAsTheOneChecked() {
        val zip = zipOf(backupOf("n1"))
        val asStored = { file: File -> Meeting.fromJson(org.json.JSONObject(file.readText())) }
        val otherwise = listOf<(File) -> Meeting>(
            // Another meeting, or other files, more or fewer.
            { asStored(it).copy(id = "x1") },
            { asStored(it).apply { audioFile = "x1.aac" } },
            { asStored(it).apply { clearVoiceFile = "x1.m4a" } },
            { asStored(it).apply { photos.add("x1_1.jpg") } },
            { asStored(it).apply { attachmentsList.clear() } },
            // More than any meeting names.
            { asStored(it).apply { repeat(BackupManager.MAX_MEETING_FILES + 1) { photos.add("n1_1.jpg") } } },
            // Not a meeting at all.
            { throw org.json.JSONException("no meeting") },
            { throw StackOverflowError() }
        )
        for ((i, open) in otherwise.withIndex()) {
            val phone = Phone("opens$i")
            phone.has(meeting("x1", "x1.aac"))
            val before = phone.files()
            val result = phone.restoreOpening(zip, open)
            assertEquals("$i", 0, result.restored)
            assertEquals("$i", 1, result.skipped)
            assertEquals("$i", before, phone.files())
            phone.assertNothingStaged()
        }
        // The same meeting, or one too long to be held in memory a second
        // time on this phone: what the first reading said stands.
        for ((i, open) in listOf(asStored, { throw OutOfMemoryError() }).withIndex()) {
            val phone = Phone("same$i")
            assertEquals(1, phone.restoreOpening(zip, open).restored)
            assertEquals(filesOf("n1"), phone.files())
        }
    }

    @Test
    fun restore_refusesAMeetingWhoseNamesDependOnWhatIsLeftOut() {
        // A name given as an array is taken as its text, and a reader that
        // leaves the word timings out reads a shorter one.
        val name = "[{\"words\":1,\"a\":2}]"
        val shorter = "[{\"a\":2}]"
        val header = "\"title\":\"t\",\"createdAtMs\":1800000000000"
        val entries = listOf(
            "meetings/$name.json" to "{\"id\":$name,$header}",
            "meetings/$shorter.json" to "{\"id\":$name,$header}",
            "meetings/n1.json" to "{\"id\":\"n1\",$header,\"audioFile\":$name}",
            "meetings/n2.json" to "{\"id\":\"n2\",$header,\"photos\":[$name]}",
            "meetings/n3.json" to "{\"id\":\"n3\",$header,\"attachments\":[{\"f\":$name}]}"
        )
        val phone = Phone("names")
        val result = phone.restore(zipOf(entries.map { (entry, text) -> entry to bytes(text) }))
        assertEquals(0, result.restored)
        assertEquals(entries.size, result.skipped)
        assertEquals(emptySet<String>(), phone.files())
    }

    @Test
    fun restore_holdsNamesToTheLengthOfAFileName_andAllOfThemToATotal() {
        val long = "p".repeat(BackupManager.MAX_NAME_BYTES - 3) + ".jpg"
        val longId = "i".repeat(BackupManager.MAX_NAME_BYTES)
        val phone = Phone("long")
        val result = phone.restore(
            zipOf(
                listOf(
                    // No file can have that name, and the restore would hold it to the end.
                    "meetings/long.json" to json(meeting("long", null, long)),
                    // Its entry's name is longer than a file name.
                    "meetings/$longId.json" to json(meeting(longId, null)),
                    "meetings/n1.json" to json(meeting("n1", "n1.aac")),
                    "meetings/n2.json" to json(meeting("n2", "n2.aac")),
                    // Past what may be held: skipped, as an entry is past its size.
                    "meetings/n3.json" to json(meeting("n3", "n3.aac")),
                    "meetings/n4.json" to json(meeting("n4", "n4.aac"))
                )
            ),
            // Room for two of these meetings, ids and names: about 210 each.
            maxHeldChars = 500
        )
        assertEquals(2, result.restored)
        assertEquals(4, result.skipped)
        assertEquals(setOf("meetings/n1.json", "meetings/n2.json"), phone.files())
        phone.assertNothingStaged()
        assertEquals(8_000_000L, BackupManager.MAX_HELD_CHARS)
    }

    @Test
    fun restore_bringsNoMoreMeetingsThanTheHomeListCanHold() {
        fun plain(id: String, title: String = "Weekly sync") = Meeting(id = id, title = title, createdAtMs = 1L)
        fun entry(meeting: Meeting) = "meetings/${meeting.id}.json" to json(meeting)
        val one = LibraryCards.Card.of(plain("n1")).cost
        val phone = Phone("many")
        phone.has(plain("p1"))
        phone.has(plain("p2"))
        // Room for five such meetings, and this phone has two of them.
        val large = plain("n0", "t".repeat(300)).apply { repeat(90) { tags.add("client-$it") } }
        val backup = listOf(entry(large)) + (1..6).map { entry(plain("n$it")) } + backupOf("n7")
        val first = phone.restore(zipOf(backup), maxCardsBytes = 5 * one)
        assertEquals(3, first.restored)
        // The large one, which would take the place of several, and those that came too late.
        assertEquals(5, first.skipped)
        val here = setOf("p1", "p2", "n1", "n2", "n3").mapTo(sortedSetOf()) { "meetings/$it.json" }
        assertEquals(here, phone.files())
        phone.assertNothingStaged()
        // Nor does the next restore add more.
        assertEquals(0, phone.restore(zipOf((8..9).map { entry(plain("n$it")) }), maxCardsBytes = 5 * one).restored)
        assertEquals(here, phone.files())
        // A meeting that is here can still be replaced where the list is over
        // the limit already, as long as the list grows no larger than it was.
        val agreed = phone.restore(
            zipOf(listOf(entry(plain("p1", "Weekly talk")), entry(plain("p2", "Weekly synchronisation")), entry(plain("n9")))),
            replace = setOf("p1", "p2"), maxCardsBytes = one
        )
        assertEquals(1, agreed.restored)
        assertEquals(2, agreed.skipped)
        assertEquals("Weekly talk", phone.title("p1"))
        assertEquals("Weekly sync", phone.title("p2"))
        assertEquals(here, phone.files())
        // The room a smaller copy leaves can be used, though the list is over the limit.
        val smaller = phone.restore(
            zipOf(listOf(entry(plain("p1", "")), entry(plain("p2", "Weekly sync 2")))),
            replace = setOf("p1", "p2"), maxCardsBytes = one
        )
        assertEquals(2, smaller.restored)
        // What the app uses: an eighth of the memory it may have.
        assertEquals(Runtime.getRuntime().maxMemory() / 8, BackupManager.MAX_CARDS_BYTES)
        val used = BackupManager.Restore::class.java.getDeclaredField("maxCardsBytes").apply { isAccessible = true }
        val usual = BackupManager.Restore(phone.filesDir, emptySet(), Trash.RestoreGuard(emptySet(), Trash.Held()), { 0L })
        assertEquals(BackupManager.MAX_CARDS_BYTES, used.getLong(usual))
    }

    @Test
    fun library_keepsTheNamesOfEveryMeetingAndNoTitlesOrTags() {
        val phone = Phone("names")
        phone.has(meeting("m1", "m1.aac").apply { tags.addAll(listOf("team", "planning")) })
        // Its tags cannot be read (a member that comes twice); the name of its recording can.
        phone.put(
            "meetings/odd.json",
            "{\"id\":\"odd\",\"title\":\"Odd\",\"createdAtMs\":1,\"audioFile\":\"odd.aac\",\"tags\":{\"a\":1,\"a\":2}}"
        )
        // Nor can so many as to take more memory than the reader may.
        phone.put(
            "meetings/many.json",
            "{\"id\":\"many\",\"title\":\"Many\",\"createdAtMs\":1,\"audioFile\":\"many.aac\",\"tags\":[{}" +
                ",{}".repeat((MeetingFiles.MAX_TREE_BYTES / 160).toInt()) + "]}"
        )
        val library = BackupManager.Library(File(phone.filesDir, "meetings"))
        assertEquals("m1.aac", library.copyOf("m1")!!.audioFile)
        assertEquals("odd.aac", library.copyOf("odd")!!.audioFile)
        assertEquals("many.aac", library.copyOf("many")!!.audioFile)
        assertTrue(library.othersName("m2", Trash.Held(audio = setOf("odd.aac"))))
        // The home list's part of each is known, and only that is held of their titles and tags.
        assertEquals(
            LibraryCards.Card.of(meeting("m1", "m1.aac").apply { tags.addAll(listOf("team", "planning")) }).cost,
            library.costOfCard("m1")
        )
        assertEquals(
            LibraryCards.Card.of(Meeting(id = "many", title = "Many", createdAtMs = 1L, audioFile = "many.aac")).cost,
            library.costOfCard("many")
        )
        assertEquals(listOf("m1", "odd", "many").sumOf { library.costOfCard(it) }, library.cardsBytes)
        assertEquals(0L, library.costOfCard("m2"))
        assertEquals("", library.copyOf("m1")!!.title)
        assertTrue(library.copyOf("m1")!!.tags.isEmpty())
    }

    @Test
    fun restore_stagesNoMoreBankedVoiceAudioThanProfilesCouldUse() {
        val phone = Phone("voices")
        var banked = 0
        val extra = 3
        val entries = (0 until BackupManager.MAX_VOICE_AUDIO_FILES + extra).map { "voiceprint-audio/v$it.pcm" to bytes("v") }
        val result = phone.restore(
            zipOf(entries),
            mergeVoices = { _, audio ->
                banked = audio.list().orEmpty().size
                0
            }
        )
        assertEquals(BackupManager.MAX_VOICE_AUDIO_FILES, banked)
        assertEquals(extra, result.skipped)
        phone.assertNothingStaged()
        // What a restore staged is deleted entry by entry, folders and all.
        phone.put("${BackupManager.STAGING_DIR}/photos/deep/p.jpg", "left by a restore that died")
        phone.put("voiceprint-audio.restore/v.pcm", "left too")
        BackupManager.clearStaging(phone.filesDir)
        phone.assertNothingStaged()
    }

    @Test
    fun restore_again_bringsBackWhatAStopForSpaceLeftOut_overNothing() {
        // As a restore that stopped for space leaves it: both meetings, and
        // n2 without its recording and deck.
        val archive = listOf(
            "meetings/n1.json" to json(meeting("n1", "n1.aac")),
            "meetings/n2.json" to json(meeting("n2", "n2.aac")),
            "audio/n1.aac" to bytes("backup audio n1"),
            "audio/n2.aac" to bytes("backup audio n2"),
            "attachments/n2_2_deck.pdf" to bytes("backup deck n2"),
            // Made again here, never brought from a backup.
            "audio/n2.aac.peaks" to bytes("backup peaks n2"),
            "audio/n2.clear.m4a" to bytes("a clear-voice copy"),
            // n2 does not name it here.
            "photos/n2_9.jpg" to bytes("a photo")
        )
        for ((i, order) in listOf(archive, archive.reversed()).withIndex()) {
            val phone = Phone("again$i")
            phone.has(meeting("n1", "n1.aac"))
            phone.has(meeting("n2", "n2.aac"))
            phone.put("audio/n1.aac", "restored the first time")
            val result = phone.restore(zipOf(order))
            assertEquals(0, result.restored)
            assertEquals(2, result.keptOnPhone)
            assertEquals(0, result.skipped)
            assertEquals("restored the first time", phone.read("audio/n1.aac"))
            assertEquals("backup audio n2", phone.read("audio/n2.aac"))
            assertEquals("backup deck n2", phone.read("attachments/n2_2_deck.pdf"))
            assertEquals(
                setOf("meetings/n1.json", "meetings/n2.json", "audio/n1.aac", "audio/n2.aac", "attachments/n2_2_deck.pdf"),
                phone.files()
            )
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_bringsAMissingFileOnlyForAMeetingItKeeps() {
        for (deleted in listOf(false, true)) {
            val phone = Phone("missing$deleted")
            // On the phone, missing its recording, and not in the backup.
            phone.has(meeting("x1", "x1.aac"))
            // In the backup and kept, but a deleted meeting names its recording too.
            phone.has(meeting("k1", "k1.aac"))
            val trash = Trash.RestoreGuard(
                emptySet(), if (deleted) Trash.heldBy(meeting("t1", "k1.aac")) else Trash.Held()
            )
            val result = phone.restore(
                zipOf(
                    listOf(
                        "audio/x1.aac" to bytes("audio for a meeting the backup does not hold"),
                        "meetings/k1.json" to json(meeting("k1", "k1.aac")),
                        "audio/k1.aac" to bytes("backup audio k1")
                    )
                ),
                trash = trash
            )
            assertEquals(1, result.keptOnPhone)
            assertEquals(null, phone.read("audio/x1.aac"))
            assertEquals(if (deleted) null else "backup audio k1", phone.read("audio/k1.aac"))
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_refusesAMeetingThatNamesAFileOfADeletedMeeting() {
        for (filesFirst in listOf(false, true)) {
            val phone = Phone("trashclaim$filesFirst")
            phone.put("audio/t1.aac", "a deleted meeting's recording")
            val trash = Trash.RestoreGuard(setOf("t1"), Trash.heldBy(meeting("t1", "t1.aac")))
            val entries = listOf(
                "meetings/planted.json" to json(meeting("planted", "t1.aac")),
                "audio/t1.aac" to bytes("someone else's audio")
            )
            val result = phone.restore(zipOf(if (filesFirst) entries.reversed() else entries), trash = trash)
            assertEquals(0, result.restored)
            assertEquals(1, result.skipped)
            assertEquals(setOf("audio/t1.aac"), phone.files())
            assertEquals("a deleted meeting's recording", phone.read("audio/t1.aac"))
        }
    }

    @Test
    fun restore_leavesRecentlyDeletedAlone_whateverTheOrder() {
        val entries = backupOf("t1") + ("photos/t1_9.jpg" to bytes("a photo only the backup's copy names"))
        val copy = meeting("t1", "t1.aac", "t1_1.jpg", "t1_9.jpg")
        val archive = listOf("meetings/t1.json" to json(copy)) + entries.drop(1)
        for ((i, order) in listOf(archive, archive.reversed()).withIndex()) {
            val phone = Phone("trash$i")
            phone.put("audio/t1.aac", "a deleted meeting's recording")
            val trash = Trash.RestoreGuard(setOf("t1"), Trash.heldBy(meeting("t1", "t1.aac", "t1_1.jpg")))
            val result = phone.restore(zipOf(order), trash = trash)
            assertEquals(0, result.restored)
            assertEquals(0, result.skipped)
            assertEquals(1, trash.leftInTrash)
            // Not brought back, not written over, and none of its files landed.
            assertEquals(setOf("audio/t1.aac"), phone.files())
            assertEquals("a deleted meeting's recording", phone.read("audio/t1.aac"))
            phone.assertNothingStaged()
        }
    }

    @Test
    fun restore_keepsThePhonesCopyAndItsFiles_unlessReplaceWasAgreed() {
        // The backup's copy still names a photo deleted here since.
        val copy = meeting("x1", "x1.aac", "x1_1.jpg", "x1_9.jpg").apply { title = "From the backup" }
        val archive = listOf("meetings/x1.json" to json(copy)) + backupOf("x1").drop(1) +
            ("photos/x1_9.jpg" to bytes("backup photo 9"))
        fun phone(name: String) = Phone(name).apply {
            has(meeting("x1", "x1.aac", "x1_1.jpg").apply { title = "Edited on the phone" })
            put("audio/x1.aac", "the phone's recording")
            put("photos/x1_1.jpg", "the phone's photo")
        }
        for ((i, order) in listOf(archive, archive.reversed()).withIndex()) {
            val kept = phone("kept$i")
            val before = kept.files()
            val result = kept.restore(zipOf(order))
            assertEquals(0, result.restored)
            assertEquals(1, result.keptOnPhone)
            assertEquals(0, result.skipped)
            assertEquals("Edited on the phone", kept.title("x1"))
            assertEquals("the phone's recording", kept.read("audio/x1.aac"))
            assertEquals("the phone's photo", kept.read("photos/x1_1.jpg"))
            // Nothing landed that the kept meeting does not name here (the
            // backup's photo 9); only the deck it names and lacks here came.
            assertEquals(before + "attachments/x1_2_deck.pdf", kept.files())
            assertEquals("backup deck x1", kept.read("attachments/x1_2_deck.pdf"))
            kept.assertNothingStaged()

            val replaced = phone("replaced$i")
            val swapped = replaced.restore(zipOf(order), replace = setOf("x1"))
            assertEquals(1, swapped.restored)
            assertEquals(0, swapped.keptOnPhone)
            assertEquals("From the backup", replaced.title("x1"))
            assertEquals("backup audio x1", replaced.read("audio/x1.aac"))
            assertEquals("backup photo x1", replaced.read("photos/x1_1.jpg"))
            assertEquals("backup photo 9", replaced.read("photos/x1_9.jpg"))
            replaced.assertNothingStaged()
        }
    }

    @Test
    fun restore_replacesOnlyTheMeetingsThatWereAgreed() {
        // The file is read once to ask and once to restore; the second read
        // may hold a meeting the question never counted.
        val phone = Phone("agreed")
        for (id in listOf("x1", "y1")) {
            phone.has(meeting(id, "$id.aac").apply { title = "Edited on the phone" })
            phone.put("audio/$id.aac", "the phone's recording $id")
        }
        val result = phone.restore(zipOf(backupOf("x1") + backupOf("y1")), replace = setOf("x1"))
        assertEquals(1, result.restored)
        assertEquals(1, result.keptOnPhone)
        assertEquals("From the backup", phone.title("x1"))
        assertEquals("backup audio x1", phone.read("audio/x1.aac"))
        assertEquals("Edited on the phone", phone.title("y1"))
        assertEquals("the phone's recording y1", phone.read("audio/y1.aac"))
        assertFalse(File(phone.filesDir, "photos/y1_1.jpg").exists())
    }

    @Test
    fun restore_countsOnlyTheFirstEntryForAMeeting() {
        val phone = Phone("twice")
        val result = phone.restore(
            zipOf(
                listOf(
                    "meetings/n1.json" to json(meeting("n1", null).apply { title = "First" }),
                    // The same file name by another path.
                    "meetings/./n1.json" to json(meeting("n1", null).apply { title = "Second" }),
                    "audio/a.aac" to bytes("one"),
                    "audio/./a.aac" to bytes("two")
                )
            )
        )
        assertEquals(1, result.restored)
        assertEquals(2, result.skipped)
        assertEquals("First", phone.title("n1"))
    }

    @Test
    fun restore_leavesNothingBehindThatNoMeetingNames() {
        val phone = Phone("orphans")
        var merged = 0
        val result = phone.restore(
            zipOf(
                listOf(
                    "audio/orphan.aac" to bytes("no meeting names this"),
                    "photos/orphan.jpg" to bytes("nor this"),
                    "attachments/orphan.pdf" to bytes("nor this"),
                    "photos/../../meetings/planted.json" to bytes("{}"),
                    "audio/.." to bytes("not a name"),
                    "somewhere/else.bin" to bytes("not a backup's entry"),
                    "voiceprint-audio/junk.pcm" to bytes("banked audio"),
                    "voice_profiles.json" to bytes("{\"profiles\":[]}")
                ) + backupOf("n1")
            ),
            mergeVoices = { profiles, audio ->
                merged++
                // Staged for the store's merge, which takes what it wants.
                assertEquals("{\"profiles\":[]}", profiles.readText())
                assertEquals(listOf("junk.pcm"), audio.list()!!.toList())
                3
            }
        )
        assertEquals(1, merged)
        assertEquals(3, result.voiceProfiles)
        assertEquals(1, result.restored)
        // The name that is not one.
        assertEquals(1, result.skipped)
        assertEquals(filesOf("n1"), phone.files())
        phone.assertNothingStaged()
    }

    @Test
    fun restore_thatFailsPartWay_keepsWhatItRestoredAndLeavesNothingStaged() {
        val noise = ByteArray(200_000).also { java.util.Random(7).nextBytes(it) }
        val whole = zipOf(
            backupOf("n1") + listOf(
                "voice_profiles.json" to bytes("{\"profiles\":[]}"),
                "audio/orphan.aac" to bytes("no meeting names this"),
                "audio/cut.bin" to noise
            )
        )
        // The stream drops inside the last entry.
        val cut = whole.copyOf(whole.size - 150_000)
        val phone = Phone("cut")
        var merged = 0
        assertThrows(IOException::class.java) {
            phone.restore(cut, mergeVoices = { _, _ -> merged++ })
        }
        // A list from an archive that was not read to its end is not merged.
        assertEquals(0, merged)
        assertEquals(filesOf("n1"), phone.files())
        assertEquals("backup audio n1", phone.read("audio/n1.aac"))
        phone.assertNothingStaged()
    }

    @Test
    fun restore_clearsWhatAnEarlierOneLeft() {
        val phone = Phone("stale")
        phone.put("${BackupManager.STAGING_DIR}/audio/n1.aac", "left by a restore that died")
        phone.put("voice_profiles.json.restore", "{\"profiles\":[{\"name\":\"Stale\",\"emb\":[1]}]}")
        phone.put("voiceprint-audio.restore/stale.pcm", "left too")
        var merged = 0
        val result = phone.restore(
            zipOf(listOf("meetings/n1.json" to json(meeting("n1", "n1.aac")))),
            mergeVoices = { profiles, audio ->
                merged++
                assertFalse(profiles.exists())
                assertEquals(emptyList<String>(), audio.list().orEmpty().toList())
                0
            }
        )
        assertEquals(1, merged)
        assertEquals(1, result.restored)
        // The stale recording was not taken for the new meeting's.
        assertEquals(setOf("meetings/n1.json"), phone.files())
        phone.assertNothingStaged()
        // The sweep at app start does the same without a restore.
        phone.put("${BackupManager.STAGING_DIR}/photos/p.jpg", "left again")
        BackupManager.clearStaging(phone.filesDir)
        phone.assertNothingStaged()
        assertEquals(setOf("meetings/n1.json"), phone.files())
    }

    @Test
    fun restore_skipsAnEntryOverItsSizeLimit() {
        val phone = Phone("sizes")
        var banked = emptyList<String>()
        val small = json(meeting("n1", null))
        val result = phone.restore(
            zipOf(
                listOf(
                    "meetings/big.json" to json(meeting("big", null).apply { notes = "n".repeat(5_000) }),
                    "meetings/n1.json" to small,
                    // Banked voice audio is never longer than the store writes it.
                    "voiceprint-audio/fits.pcm" to ByteArray(VoiceProfileStore.MAX_AUDIO_BYTES.toInt()),
                    "voiceprint-audio/long.pcm" to ByteArray(VoiceProfileStore.MAX_AUDIO_BYTES.toInt() + 1)
                )
            ),
            // A meeting of exactly the limit is restored.
            maxMeetingBytes = small.size.toLong(),
            mergeVoices = { _, audio ->
                banked = audio.list().orEmpty().toList()
                0
            }
        )
        assertEquals(1, result.restored)
        assertEquals(2, result.skipped)
        assertEquals(setOf("meetings/n1.json"), phone.files())
        assertEquals(listOf("fits.pcm"), banked)
        assertEquals(64L * 1024 * 1024, BackupManager.MAX_MEETING_BYTES)
    }

    @Test
    fun restore_skipsAMeetingNestedTooDeeply() {
        fun nested(id: String, depth: Int): ByteArray {
            val text = meeting(id, null).toJson().toString()
            return bytes(text.dropLast(1) + ",\"x\":" + "[".repeat(depth) + "]".repeat(depth) + "}")
        }
        val phone = Phone("deep")
        val result = phone.restore(
            zipOf(
                listOf(
                    "meetings/shallow.json" to nested("shallow", 20),
                    "meetings/deep.json" to nested("deep", 5_000)
                )
            )
        )
        assertEquals(1, result.restored)
        assertEquals(1, result.skipped)
        assertEquals(setOf("meetings/shallow.json"), phone.files())
    }

    @Test
    fun restore_leavesOutAMeetingThatCouldNotBeDeleted() {
        val phone = Phone("ids")
        val longest = "i".repeat(BackupManager.MAX_ID_BYTES)
        val result = phone.restore(
            zipOf(
                listOf("", " ", ".", "..", "i$longest", "é".repeat(120), longest).map { id ->
                    "meetings/$id.json" to json(meeting(id, null))
                }
            )
        )
        assertEquals(1, result.restored)
        assertEquals(6, result.skipped)
        assertEquals(setOf("meetings/$longest.json"), phone.files())
    }

    @Test
    fun restore_holdsMeetingsToTheNumberOfFilesTheyMayName() {
        // Every name a restored meeting gives is remembered until the end.
        val phone = Phone("names")
        phone.has(meeting("x1", "x1.aac"))
        val crowded = meeting("crowded", null).apply {
            for (i in 0 until BackupManager.MAX_MEETING_FILES) photos.add("crowded_$i.jpg")
        }
        val result = phone.restore(
            zipOf(
                listOf(
                    "meetings/crowded.json" to json(crowded),
                    // Kept as it is here: what such a copy names is not remembered either.
                    "meetings/x1.json" to json(crowded.copy(id = "x1")),
                    "photos/crowded_1.jpg" to bytes("a photo"),
                    "meetings/n1.json" to json(meeting("n1", "n1.aac", "n1_1.jpg")),
                    "meetings/n2.json" to json(meeting("n2", "n2.aac", "n2_1.jpg")),
                    "meetings/n3.json" to json(meeting("n3", "n3.aac", "n3_1.jpg"))
                )
            ),
            // Five names a meeting here: the third would be the fifteenth.
            maxEntries = 14
        )
        assertEquals(2, result.restored)
        assertEquals(1, result.keptOnPhone)
        assertEquals(2, result.skipped)
        assertEquals(setOf("meetings/x1.json", "meetings/n1.json", "meetings/n2.json"), phone.files())
    }

    @Test
    fun restore_neverReplacesADirectory() {
        val phone = Phone("dir")
        // The stores keep directories beside their files (shared clips).
        phone.put("audio/clips/recap-clip-x1-1.wav", "a clip")
        val result = phone.restore(
            zipOf(
                listOf(
                    "meetings/n1.json" to json(meeting("n1", "clips")),
                    "audio/clips" to bytes("not a directory")
                )
            )
        )
        // A recording named like the clips folder is refused before anything
        // is written (BackupManager.isRestorable), so the folder stays.
        assertEquals(0, result.restored)
        assertFalse("meetings/n1.json" in phone.files())
        assertEquals("a clip", phone.read("audio/clips/recap-clip-x1-1.wav"))
    }

    @Test
    fun restore_stopsBeforeThePhoneIsFull() {
        // Nothing to spare: not one byte is written, and nothing is left.
        val full = Phone("full")
        assertThrows(BackupManager.OutOfSpaceException::class.java) {
            full.restore(zipOf(backupOf("n1")), usable = { BackupManager.RESERVE_BYTES })
        }
        assertEquals(emptySet<String>(), full.files())
        full.assertNothingStaged()

        // Room for the meetings and the first recording only.
        val phone = Phone("tight")
        fun used(): Long = phone.filesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val noise = ByteArray(100_000).also { java.util.Random(3).nextBytes(it) }
        val archive = zipOf(
            listOf(
                "meetings/n1.json" to json(meeting("n1", "n1.aac")),
                "meetings/n2.json" to json(meeting("n2", "n2.aac")),
                "audio/n1.aac" to noise,
                "audio/n2.aac" to noise
            )
        )
        assertThrows(BackupManager.OutOfSpaceException::class.java) {
            phone.restore(archive, usable = { BackupManager.RESERVE_BYTES + 150_000 - used() })
        }
        // What was restored before it stopped is kept, whole; the recording
        // that did not fit left nothing, here or in the staging directory.
        assertEquals(setOf("meetings/n1.json", "meetings/n2.json", "audio/n1.aac"), phone.files())
        assertEquals(100_000L, File(phone.filesDir, "audio/n1.aac").length())
        phone.assertNothingStaged()
    }

    @Test
    fun spaceBudget_asksAgainAndStopsAtTheReserve() {
        var free = 1_000L
        var asked = 0
        val budget = BackupManager.SpaceBudget({ asked++; free }, reserve = 400L)
        // 600 above the reserve.
        budget.spend(500)
        assertEquals(1, asked)
        budget.spend(100)
        assertEquals(1, asked)
        // Used up: the phone is asked again, and has room again.
        free = 2_000L
        budget.spend(1_000)
        assertEquals(2, asked)
        assertFalse(budget.isSpent())
        // Something else took the room meanwhile.
        free = 450L
        assertThrows(BackupManager.OutOfSpaceException::class.java) { budget.spend(700) }
        free = 399L
        assertTrue(budget.isSpent())
        // A phone that cannot say how much room it has allows nothing.
        assertThrows(BackupManager.OutOfSpaceException::class.java) {
            BackupManager.SpaceBudget({ 0L }).spend(1)
        }
        assertEquals(200L * 1024 * 1024, BackupManager.RESERVE_BYTES)
    }

    @Test
    fun restore_stopsPastTheEntryLimit() {
        val phone = Phone("many")
        val archive = zipOf(
            backupOf("n1") + listOf(
                "meetings/n2.json" to json(meeting("n2", null)),
                "attachments/n2_2_deck.pdf" to bytes("backup deck n2"),
                "photos/eighth.jpg" to bytes("one too many"),
                "meetings/n3.json" to json(meeting("n3", null))
            )
        )
        assertThrows(BackupManager.TooManyEntriesException::class.java) {
            phone.restore(archive, maxEntries = 7)
        }
        // The meetings read before the limit stay, with their files.
        assertEquals(filesOf("n1") + "meetings/n2.json" + "attachments/n2_2_deck.pdf", phone.files())
        phone.assertNothingStaged()
        // Asked first, the same archive is refused before anything is written.
        assertThrows(BackupManager.TooManyEntriesException::class.java) {
            BackupManager.inspect(File(phone.filesDir, "meetings"), ByteArrayInputStream(archive), null, maxEntries = 7)
        }
        assertEquals(200_000, BackupManager.MAX_ENTRIES)
    }

    // --- What is asked before a restore --------------------------------------

    private fun encrypted(zip: ByteArray, passphrase: String): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.encryptingStream(passphrase.toCharArray(), out).use { it.write(zip) }
        return out.toByteArray()
    }

    @Test
    fun inspect_readsTheWholeArchive_andTellsAPlainZipFromAnEncryptedBackup() {
        val phone = Phone("inspect")
        phone.has(meeting("x1", "x1.aac"))
        val meetingsDir = File(phone.filesDir, "meetings")
        // Another entry ahead of the meetings must not hide them.
        val zip = zipOf(
            listOf("audio/first.aac" to bytes("a")) + backupOf("x1") + backupOf("n1") + listOf(
                "voiceprint-audio/v.pcm" to bytes("v"),
                "voice_profiles.json" to bytes("{}"),
                "somewhere/else.bin" to bytes("?")
            )
        )
        val before = phone.files()
        val plain = BackupManager.inspect(meetingsDir, ByteArrayInputStream(zip), null)
        assertFalse(plain.encrypted)
        assertEquals(2, plain.meetings)
        assertEquals(10, plain.files)
        assertEquals(setOf("x1"), plain.onPhone)
        assertFalse(BackupManager.sniffEncrypted(ByteArrayInputStream(zip)))
        // Reading it wrote nothing.
        assertEquals(before, phone.files())

        val sealed = encrypted(zip, "correct horse battery")
        assertTrue(BackupManager.sniffEncrypted(ByteArrayInputStream(sealed)))
        val found = BackupManager.inspect(meetingsDir, ByteArrayInputStream(sealed), "correct horse battery".toCharArray())
        assertEquals(plain.copy(encrypted = true), found)
        assertThrows(BackupCrypto.WrongPassphraseException::class.java) {
            BackupManager.inspect(meetingsDir, ByteArrayInputStream(sealed), "another passphrase".toCharArray())
        }
    }

    @Test
    fun restore_refusesAPlainZipWhereAnEncryptedBackupWasRead() {
        val zip = zipOf(backupOf("n1"))
        val askedAboutEncrypted = BackupManager.Found(true, 1, 4, emptySet())
        val askedAboutPlain = askedAboutEncrypted.copy(encrypted = false)
        val passphrase = "correct horse battery".toCharArray()
        // The plain zip was never the file the user was asked about.
        assertThrows(BackupManager.ChangedException::class.java) {
            BackupManager.agreedArchive(ByteArrayInputStream(zip), passphrase, askedAboutEncrypted)
        }
        // A plain zip the user confirmed, and an encrypted backup either way.
        BackupManager.agreedArchive(ByteArrayInputStream(zip), null, askedAboutPlain).close()
        val sealed = encrypted(zip, "correct horse battery")
        BackupManager.agreedArchive(ByteArrayInputStream(sealed), passphrase, askedAboutEncrypted).close()
        BackupManager.agreedArchive(ByteArrayInputStream(sealed), passphrase, askedAboutPlain).close()
    }
}
