package com.meetily.mobile

import com.meetily.mobile.whisper.VoiceProfile
import com.meetily.mobile.whisper.VoiceProfileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class VoiceProfilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun unit(axis: Int, dim: Int = 8): FloatArray =
        FloatArray(dim) { if (it == axis) 1f else 0f }

    private fun profile(name: String, axis: Int) =
        VoiceProfile(name, unit(axis), samples = 1)

    @Test
    fun matchFindsTheClosestProfileAboveThreshold() {
        val profiles = listOf(profile("Priya", 0), profile("Sam", 1))
        // Near Priya's axis: cosine ~0.98.
        val embedding = floatArrayOf(1f, 0.2f, 0f, 0f, 0f, 0f, 0f, 0f)
        assertEquals("Priya", VoiceProfileStore.match(profiles, embedding))
    }

    @Test
    fun matchRejectsBelowThreshold() {
        val profiles = listOf(profile("Priya", 0))
        // Orthogonal voice: cosine 0.
        assertNull(VoiceProfileStore.match(profiles, unit(2)))
    }

    @Test
    fun matchHandlesNullAndZeroVectors() {
        val profiles = listOf(profile("Priya", 0))
        assertNull(VoiceProfileStore.match(profiles, null))
        assertNull(VoiceProfileStore.match(profiles, FloatArray(8)))
    }

    @Test
    fun matchSkipsMismatchedDimensions() {
        val profiles = listOf(VoiceProfile("Old", unit(0, dim = 4), 1))
        assertNull(VoiceProfileStore.match(profiles, unit(0, dim = 8)))
    }

    @Test
    fun mergedStaysNormalizedAndLeansTowardHistory() {
        val old = unit(0)
        val sample = unit(1)
        val merged = VoiceProfileStore.merged(old, oldWeight = 3, sample = sample)
        // Unit length.
        var norm = 0.0
        for (v in merged) norm += v.toDouble() * v
        assertEquals(1.0, sqrt(norm), 1e-4)
        // History (axis 0) outweighs the single new sample (axis 1).
        assertTrue(merged[0] > merged[1])
        assertTrue(merged[1] > 0f)
    }

    @Test
    fun mergedWithEqualWeightSitsBetween() {
        val merged = VoiceProfileStore.merged(unit(0), oldWeight = 1, sample = unit(1))
        assertEquals(merged[0], merged[1], 1e-5f)
    }

    @Test
    fun matchSkipsProfilesFromAnotherModelEvenWithMatchingDimensions() {
        // Same 8-dim space, but tagged with a different speaker model:
        // cross-model cosine similarity is meaningless, never a match.
        val profiles = listOf(VoiceProfile("Priya", unit(0), 1, model = "resnet34-en"))
        assertNull(
            VoiceProfileStore.match(profiles, unit(0), model = "resnet293-en")
        )
        assertEquals(
            "Priya",
            VoiceProfileStore.match(profiles, unit(0), model = "resnet34-en")
        )
    }

    @Test
    fun matchAllowsLegacyUntaggedProfilesOnDimensionsAlone() {
        val profiles = listOf(VoiceProfile("Legacy", unit(0), 1, model = ""))
        assertEquals(
            "Legacy",
            VoiceProfileStore.match(profiles, unit(0), model = "resnet293-en")
        )
    }

    @Test
    fun matchWithoutModelKeepsOldBehaviour() {
        val profiles = listOf(VoiceProfile("Priya", unit(0), 1, model = "resnet34-en"))
        assertEquals("Priya", VoiceProfileStore.match(profiles, unit(0)))
    }

    // --- A backup's profiles folded into the phone's ---------------------------

    private fun backupList(vararg entries: String): org.json.JSONArray =
        org.json.JSONArray("[" + entries.joinToString(",") + "]")

    @Test
    fun restoredProfilesAreAddedOnlyUnderNamesThePhoneLacks() {
        val device = listOf(profile("Priya", 0), profile("Sam", 1))
        val merge = VoiceProfileStore.mergedWithBackup(
            device,
            backupList(
                // The phone's own wins on a name, whatever its case.
                "{\"name\":\" priya \",\"emb\":[0,0,1],\"samples\":9,\"model\":\"other\"}",
                "{\"name\":\"Ana\",\"emb\":[0,1,0],\"samples\":4,\"model\":\"resnet34-en\"}",
                // Twice in the backup: once.
                "{\"name\":\"ANA\",\"emb\":[1,0,0]}",
                "{\"name\":\"Lee\",\"emb\":[1,0,0]}"
            )
        )
        assertEquals(listOf("Ana", "Lee"), merge.added)
        assertEquals(listOf("Priya", "Sam", "Ana", "Lee"), merge.profiles.map { it.name })
        // The phone's profiles are the very ones it had.
        assertTrue(merge.profiles[0] === device[0])
        val ana = merge.profiles[2]
        assertEquals(4, ana.samples)
        assertEquals("resnet34-en", ana.model)
        assertEquals(listOf(0f, 1f, 0f), ana.embedding.toList())
        // Missing members read as the file's defaults.
        assertEquals(1, merge.profiles[3].samples)
        assertEquals("", merge.profiles[3].model)
    }

    @Test
    fun restoredProfilesThatWouldNotLoadAreNotCountedAsAdded() {
        // Settings could not show or delete any of these.
        val merge = VoiceProfileStore.mergedWithBackup(
            emptyList(),
            backupList(
                "{\"name\":\"NoVoice\"}",
                "{\"name\":\"Empty\",\"emb\":[]}",
                "{\"name\":\"   \",\"emb\":[1,0]}",
                "{\"emb\":[1,0]}",
                "{\"name\":\"NotNumbers\",\"emb\":[\"a\",{}]}",
                "\"just a string\"",
                "[1,2,3]",
                "null",
                "{\"name\":\"Good\",\"emb\":[1,0],\"samples\":-5}"
            )
        )
        assertEquals(listOf("Good"), merge.added)
        assertEquals(1, merge.profiles.size)
        assertEquals(1, merge.profiles[0].samples)
        // Nothing to add leaves nothing to write.
        val none = VoiceProfileStore.mergedWithBackup(listOf(profile("Priya", 0)), backupList())
        assertTrue(none.added.isEmpty())
    }

    @Test
    fun restoredVoiceprintsAreScaledToLengthOne() {
        val merge = VoiceProfileStore.mergedWithBackup(
            listOf(profile("Priya", 0)),
            backupList(
                "{\"name\":\"Far\",\"emb\":[0,1000,0,0,0,0,0,0]}",
                "{\"name\":\"Away\",\"emb\":[0,-1000,0,0,0,0,0,0]}",
                "{\"name\":\"Small\",\"emb\":[0,0,0.003,0.004,0,0,0,0]}",
                "{\"name\":\"Largest\",\"emb\":[0,0,0,0,3.4e38,0,0,0]}"
            )
        )
        assertEquals(listOf("Far", "Away", "Small", "Largest"), merge.added)
        for (p in merge.profiles) assertEquals(p.name, 1.0, length(p.embedding), 1e-6)
        assertEquals(0.6f, merge.profiles[3].embedding[2], 1e-6f)
        // So a voice is still named for the one it is nearest to, and a
        // stranger's for no one.
        val priya = floatArrayOf(1f, 0.2f, 0f, 0f, 0f, 0f, 0f, 0f)
        assertEquals("Priya", VoiceProfileStore.match(merge.profiles, priya))
        val stranger = floatArrayOf(0.2f, -0.2f, 0.2f, 0.2f, 0.2f, 1f, 1f, 1f)
        assertNull(VoiceProfileStore.match(merge.profiles, stranger))
    }

    @Test
    fun restoredProfilesWhoseVoiceprintIsNoneAreLeftOut() {
        val longest = VoiceProfileStore.MAX_EMBEDDING
        val merge = VoiceProfileStore.mergedWithBackup(
            emptyList(),
            backupList(
                "{\"name\":\"Empty\",\"emb\":[]}",
                "{\"name\":\"Zeros\",\"emb\":[0,0,0]}",
                "{\"name\":\"TooSmall\",\"emb\":[1e-30,0,0]}",
                // 1e39 and more is infinite once read as a Float.
                "{\"name\":\"Infinite\",\"emb\":[1e39,0,0]}",
                "{\"name\":\"Infinite\",\"emb\":[0,-1e999,1]}",
                "{\"name\":\"NotANumber\",\"emb\":[1,\"NaN\",0]}",
                "{\"name\":\"NotANumber\",\"emb\":[1,NaN,0]}",
                "{\"name\":\"TooLong\",\"emb\":[${"1,".repeat(longest)}1]}",
                "{\"name\":\"Longest\",\"emb\":[${"1,".repeat(longest - 1)}1]}",
                // One that is left out does not keep the name from a good one.
                "{\"name\":\"zeros\",\"emb\":[0,0,2]}"
            )
        )
        assertEquals(listOf("Longest", "zeros"), merge.added)
        assertEquals(listOf("Longest", "zeros"), merge.profiles.map { it.name })
        assertEquals(listOf(0f, 0f, 1f), merge.profiles[1].embedding.toList())
    }

    private fun length(v: FloatArray): Double {
        var norm = 0.0
        for (x in v) norm += x.toDouble() * x
        return sqrt(norm)
    }

    @Test
    fun aVectorThatIsNotFiniteIsNoVoiceprint() {
        for (odd in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val v = unit(0).apply { this[3] = odd }
            assertNull(VoiceProfileStore.normalizedOrNull(v.copyOf()))
            assertNull(VoiceProfileStore.match(listOf(profile("Priya", 0)), v))
            assertFalse(VoiceProfileStore.addSample(folder.root, "Priya", v, "m1", speech))
        }
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
        assertEquals(1.0, length(VoiceProfileStore.normalizedOrNull(FloatArray(256) { Float.MAX_VALUE })!!), 1e-6)
    }

    @Test
    fun bankedAudioIsNamedAfterItsProfile() {
        // Only a file under an added profile's own name is moved in by a
        // restore; the name does not depend on case or outer spaces, and
        // is always a plain file name whatever the profile is called.
        val name = VoiceProfileStore.audioNameFor("Ana")
        assertEquals(name, VoiceProfileStore.audioNameFor("  ANA "))
        assertTrue(name.startsWith("ana_") && name.endsWith(".pcm"))
        assertFalse(name == VoiceProfileStore.audioNameFor("Lee"))
        val odd = VoiceProfileStore.audioNameFor("../../meetings/x")
        assertTrue(com.meetily.mobile.data.SafeFiles.isPlainName(odd))
        assertFalse(odd.contains(".."))
        // 60 s of 16 kHz PCM16: no banked file is longer.
        assertEquals(1_920_000L, VoiceProfileStore.MAX_AUDIO_BYTES)
    }

    // --- The list and the audio on the phone -----------------------------------

    /** 4 s: enough to make the voiceprint again from it ([VoiceProfileStore.reembedForModel]). */
    private val speech = FloatArray(16_000 * 4) { 0.25f }

    private fun list(dir: File) = File(dir, VoiceProfileStore.FILE_NAME)

    private fun bank(dir: File) = File(dir, VoiceProfileStore.AUDIO_DIR)

    private fun names(dir: File): List<String> = VoiceProfileStore.load(dir).map { it.name }

    private fun audioOf(vararg names: String): Set<String> =
        names.mapTo(HashSet()) { VoiceProfileStore.audioNameFor(it) }

    private fun banked(dir: File): Set<String> = bank(dir).list().orEmpty().toSet()

    private fun add(dir: File, name: String, axis: Int = 0): Boolean =
        VoiceProfileStore.addSample(dir, name, unit(axis), "m1", speech)

    /** Every file below [dir] with what is in it. */
    private fun files(dir: File): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(dir).path to it.readBytes().contentHashCode().toString() }

    /** The next saves of the list fail, as on a full phone. */
    private fun failSaves(dir: File) {
        assertTrue(File(dir, "${VoiceProfileStore.FILE_NAME}.tmp/taken").mkdirs())
    }

    /** What earlier versions could leave: audio no profile has, and a list moved aside. */
    private fun leaveBehind(dir: File) {
        bank(dir).mkdirs()
        File(bank(dir), "left_1a2b.pcm").writeText("audio")
        File(dir, "${VoiceProfileStore.FILE_NAME}.corrupt-1700000000000").writeText("{\"profiles\":[{\"name\":\"Anna\"")
        File(dir, "${VoiceProfileStore.FILE_NAME}.corrupt-1700000000001").writeText("")
    }

    /** Pairs that are one name to the list and give two file names. */
    private val spelledTwice = listOf(
        "Ismail" to "\u0130smail", "\u0130smail" to "ismail",
        "I\u015f\u0131k" to "I\u015eIK", "I\u015eIK" to "i\u015f\u0131k"
    )

    @Test
    fun audioIsBankedUnderTheNameTheProfileIsStoredWith() {
        for ((i, pair) in spelledTwice.withIndex()) {
            val (stored, again) = pair
            val dir = folder.newFolder("spelled$i")
            assertTrue(stored, audioOf(stored) != audioOf(again))
            assertTrue(add(dir, stored))
            assertTrue(add(dir, "  $again "))
            assertEquals(listOf(stored), names(dir))
            assertEquals(audioOf(stored), banked(dir))
            // Both samples are in it, and a change of speaker model finds them.
            assertEquals(2L * 2 * speech.size, File(bank(dir), banked(dir).single()).length())
            val rolled = VoiceProfileStore.reembedForModel(dir, "m2") { audio ->
                assertEquals(2 * speech.size, audio.size)
                unit(5)
            }
            assertEquals(listOf("m2"), rolled.map { it.model })
            assertEquals(unit(5).toList(), VoiceProfileStore.load(dir).single().embedding.toList())
            // Deleted by either spelling, nothing of the voice is left.
            assertTrue(VoiceProfileStore.delete(dir, if (i % 2 == 0) stored else again))
            assertEquals(emptyList<String>(), names(dir))
            assertEquals(setOf(VoiceProfileStore.FILE_NAME), files(dir).keys)
        }
    }

    @Test
    fun aVoiceThatCouldNotBeSavedLeavesNoAudio() {
        val dir = folder.newFolder()
        failSaves(dir)
        assertFalse(add(dir, "Carl"))
        assertEquals(emptySet<String>(), files(dir).keys)
        // Nor does it add to a stored voice's audio.
        assertTrue(File(dir, "${VoiceProfileStore.FILE_NAME}.tmp").deleteRecursively())
        assertTrue(add(dir, "Anna"))
        failSaves(dir)
        val before = files(dir)
        assertFalse(add(dir, "Anna"))
        assertEquals(before, files(dir))
        assertEquals(1, VoiceProfileStore.load(dir).single().samples)
    }

    @Test
    fun deletingAVoiceDeletesAllThatIsKeptOfIt() {
        val dir = folder.newFolder()
        assertTrue(add(dir, "Anna", 0))
        assertTrue(add(dir, "Bob", 1))
        assertTrue(add(dir, "Carl", 2))
        leaveBehind(dir)
        // Files that are not the store's stay, whatever their names look like.
        File(bank(dir), "notes.txt").writeText("not audio")
        File(dir, "other.json.corrupt-1").writeText("not a voice list")
        val bobs = File(bank(dir), VoiceProfileStore.audioNameFor("Bob")).readBytes()

        assertTrue(VoiceProfileStore.delete(dir, "ANNA"))
        assertEquals(listOf("Bob", "Carl"), names(dir))
        assertEquals(audioOf("Bob", "Carl") + "notes.txt", banked(dir))
        assertTrue(bobs.contentEquals(File(bank(dir), VoiceProfileStore.audioNameFor("Bob")).readBytes()))
        assertEquals(
            setOf(VoiceProfileStore.FILE_NAME, VoiceProfileStore.AUDIO_DIR, "other.json.corrupt-1"),
            dir.list()!!.toSet()
        )
        assertFalse("Anna" in list(dir).readText())
        // Down to the last.
        assertTrue(VoiceProfileStore.delete(dir, "Bob"))
        assertTrue(VoiceProfileStore.delete(dir, "Carl"))
        assertEquals(emptyList<String>(), names(dir))
        assertEquals(setOf("notes.txt"), banked(dir))
        // One with no audio at all, on a phone that never banked any.
        val bare = folder.newFolder()
        assertTrue(VoiceProfileStore.addSample(bare, "Dee", unit(0), "m1"))
        assertTrue(VoiceProfileStore.delete(bare, "Dee"))
        assertEquals(emptyList<String>(), names(bare))
    }

    @Test
    fun aDeletedVoiceTakesItsAudioEvenWhereAnotherNameGivesTheSameFile() {
        val dir = folder.newFolder()
        val twin = sameFileAs("anna")
        assertTrue(add(dir, "anna", 0))
        assertTrue(add(dir, twin, 1))
        assertEquals(1, banked(dir).size)
        assertTrue(VoiceProfileStore.delete(dir, "anna"))
        assertEquals(listOf(twin), names(dir))
        assertEquals(emptySet<String>(), banked(dir))
    }

    /** Another name whose audio has the same file name as [name]'s. */
    private fun sameFileAs(name: String): String {
        // Seven characters that a file name leaves out, each up to 30 above
        // the first: together they can bring the hash to any value.
        val first = 0x4E00
        val from = (name + first.toChar().toString().repeat(7)).hashCode()
        var left = (name.hashCode() - from).toLong() and 0xFFFFFFFFL
        val tail = CharArray(7)
        for (i in 6 downTo 0) {
            tail[i] = (first + (left % 31).toInt()).toChar()
            left /= 31
        }
        val twin = name + String(tail)
        assertEquals(VoiceProfileStore.audioNameFor(name), VoiceProfileStore.audioNameFor(twin))
        assertFalse(name.equals(twin, ignoreCase = true))
        return twin
    }

    @Test
    fun aListThatCannotBeReadOrSavedKeepsAllItsAudio() {
        // Not JSON: another version, or a person, may still read it.
        val corrupt = folder.newFolder("corrupt")
        assertTrue(add(corrupt, "Anna"))
        leaveBehind(corrupt)
        list(corrupt).writeText(list(corrupt).readText().dropLast(3))
        // Not readable at all just now: a folder in its place reads as that.
        val unreadable = folder.newFolder("unreadable")
        assertTrue(add(unreadable, "Anna"))
        leaveBehind(unreadable)
        assertTrue(list(unreadable).delete())
        File(list(unreadable), "x").apply { parentFile!!.mkdirs() }.writeText("x")
        // Not there.
        val missing = folder.newFolder("missing")
        assertTrue(add(missing, "Anna"))
        leaveBehind(missing)
        assertTrue(list(missing).delete())
        // Readable, but the shorter one cannot be written.
        val full = folder.newFolder("full")
        assertTrue(add(full, "Anna"))
        leaveBehind(full)
        failSaves(full)
        for (dir in listOf(corrupt, unreadable, missing, full)) {
            val before = files(dir)
            assertTrue(before.keys.any { it.endsWith(audioOf("Anna").single()) })
            assertFalse(dir.name, VoiceProfileStore.delete(dir, "Anna"))
            assertEquals(dir.name, before, files(dir))
            assertEquals(dir.name, if (dir == full) listOf("Anna") else emptyList<String>(), names(dir))
        }
        // Nobody's audio, as far as that can be told: none goes into a backup.
        for (dir in listOf(corrupt, unreadable, missing)) {
            assertEquals(emptySet<String>(), VoiceProfileStore.ownedAudio(VoiceProfileStore.load(dir)))
        }
    }

    @Test
    fun audioThatCannotBeDeletedIsSaid() {
        val dir = folder.newFolder()
        assertTrue(add(dir, "Anna", 0))
        assertTrue(add(dir, "Bob", 1))
        leaveBehind(dir)
        // A folder that is not empty is not deleted.
        val stuck = File(bank(dir), VoiceProfileStore.audioNameFor("Anna"))
        assertTrue(stuck.delete())
        File(stuck, "x").apply { parentFile!!.mkdirs() }.writeText("x")
        assertFalse(VoiceProfileStore.delete(dir, "Anna"))
        // The rest is gone all the same, and only the rest.
        assertEquals(listOf("Bob"), names(dir))
        assertEquals(audioOf("Anna", "Bob"), banked(dir))
        assertEquals(setOf(VoiceProfileStore.FILE_NAME, VoiceProfileStore.AUDIO_DIR), dir.list()!!.toSet())
        // So does the next delete of any voice, and one that names Anna
        // again, though she is off the list: "Try again" on the screen.
        assertTrue(stuck.deleteRecursively())
        stuck.writeText("audio")
        assertTrue(VoiceProfileStore.delete(dir, "Anna"))
        assertEquals(listOf("Bob"), names(dir))
        assertEquals(audioOf("Bob"), banked(dir))
        stuck.writeText("audio")
        assertTrue(VoiceProfileStore.delete(dir, "Bob"))
        assertEquals(emptySet<String>(), banked(dir))
    }

    @Test
    fun theScreenSaysWhenSomeOfAVoiceIsLeft() {
        val settings = source("SettingsActivity.kt")
        // One way to delete a voice, and its answer is asked for.
        assertEquals(1, settings.split("VoiceProfileStore.delete(").size - 1)
        val delete = settings.substringAfter("    private fun deleteVoice(name: String) {\n")
            .substringBefore("\n    }\n")
        val asked = delete.indexOf("        val gone = VoiceProfileStore.delete(this, name)\n")
        val left = delete.indexOf("        if (gone) return\n")
        val said = delete.indexOf("getString(R.string.voice_delete_failed, name)")
        assertTrue(delete, asked == 0 && left > asked && said > left)
        assertTrue(delete, "setPositiveButton(R.string.voice_delete_again) { _, _ -> deleteVoice(name) }" in delete)
        assertTrue(
            "the question leads there",
            "setPositiveButton(R.string.delete) { _, _ -> deleteVoice(name) }" in
                settings.substringAfter("    private fun confirmDeleteVoice(name: String) {\n").substringBefore("\n    }\n")
        )
    }

    @Test
    fun aDamagedListIsStillMovedAsideByTheNextSave() {
        val dir = folder.newFolder()
        assertTrue(add(dir, "Anna", 0))
        val damaged = list(dir).readText().dropLast(3)
        list(dir).writeText(damaged)
        assertEquals(emptyList<String>(), names(dir))
        assertTrue(add(dir, "Bob", 1))
        assertEquals(listOf("Bob"), names(dir))
        val aside = dir.listFiles()!!.single { it.name.startsWith("${VoiceProfileStore.FILE_NAME}.corrupt-") }
        assertEquals(damaged, aside.readText())
        assertEquals(audioOf("Anna", "Bob"), banked(dir))
        // Until a voice is deleted: Anna's is then nowhere to be found.
        assertTrue(VoiceProfileStore.delete(dir, "Bob"))
        assertEquals(setOf(VoiceProfileStore.FILE_NAME), files(dir).keys)
    }

    @Test
    fun aStoredVoiceprintLoadsAsItWasSaved() {
        val random = java.util.Random(11)
        for (size in listOf(8, 192, 256, 512)) {
            val dir = folder.newFolder("size$size")
            for (i in 0 until 20) {
                val v = FloatArray(size) { random.nextGaussian().toFloat() }
                assertTrue(VoiceProfileStore.addSample(dir, "voice $i", v, "m1"))
            }
            val stored = org.json.JSONObject(list(dir).readText()).getJSONArray("profiles")
            val loaded = VoiceProfileStore.load(dir)
            assertEquals(20, loaded.size)
            for (i in 0 until 20) {
                val emb = stored.getJSONObject(i).getJSONArray("emb")
                assertSame(FloatArray(size) { emb.getDouble(it).toFloat() }, loaded[i].embedding)
            }
            // Nor does it drift over the many times a list is read and written again.
            for (n in 0 until 200) assertTrue(VoiceProfileStore.addSample(dir, "other", unit(n % 8, size), "m1"))
            val later = VoiceProfileStore.load(dir)
            for (i in 0 until 20) assertSame(loaded[i].embedding, later[i].embedding)
        }
    }

    /** The same but for the last places of a Float. */
    private fun assertSame(expected: FloatArray, actual: FloatArray) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) {
            assertTrue("$i: ${expected[i]} ${actual[i]}", abs(expected[i] - actual[i]) <= 2 * Math.ulp(expected[i]))
        }
    }

    @Test
    fun aVoiceprintAnEarlierVersionRestoredIsScaledWhenItIsRead() {
        val dir = folder.newFolder()
        list(dir).writeText(
            "{\"profiles\":[" + listOf(
                "{\"name\":\"Far\",\"emb\":[0,1000,0,0,0,0,0,0],\"samples\":3,\"model\":\"\"}",
                "{\"name\":\"Zeros\",\"emb\":[0,0,0,0,0,0,0,0]}",
                "{\"name\":\"Infinite\",\"emb\":[1e999,0,0,0,0,0,0,0]}",
                "{\"name\":\"Bob\",\"emb\":[1,0,0,0,0,0,0,0]}"
            ).joinToString(",") + "]}"
        )
        val profiles = VoiceProfileStore.load(dir)
        // All are listed, so that each can be deleted.
        assertEquals(listOf("Far", "Zeros", "Infinite", "Bob"), profiles.map { it.name })
        assertEquals(unit(1).toList(), profiles[0].embedding.toList())
        assertEquals(3, profiles[0].samples)
        assertEquals("Bob", VoiceProfileStore.match(profiles, floatArrayOf(1f, 0.3f, 0f, 0f, 0f, 0f, 0f, 0f)))
        // What cannot be scaled matches no voice, not even itself.
        assertNull(VoiceProfileStore.match(profiles.subList(1, 3), unit(0)))
        for (name in listOf("Infinite", "Zeros", "Far")) assertTrue(name, VoiceProfileStore.delete(dir, name))
        assertEquals(listOf("Bob"), names(dir))
        // A new sample starts such a voice over.
        list(dir).writeText("{\"profiles\":[{\"name\":\"Zeros\",\"emb\":[0,0,0,0,0,0,0,0],\"model\":\"m1\"}]}")
        assertTrue(add(dir, "Zeros", 4))
        assertEquals(unit(4).toList(), VoiceProfileStore.load(dir).single().embedding.toList())
    }

    @Test
    fun aRestoreBringsTheAudioOfTheVoicesItAdds() {
        val dir = folder.newFolder()
        assertTrue(add(dir, "Anna", 0))
        // Enrolled without audio; and one more whose audio was not kept.
        assertTrue(VoiceProfileStore.addSample(dir, "Bob", unit(1), "m1"))
        val annas = File(bank(dir), VoiceProfileStore.audioNameFor("Anna")).readBytes()
        val twin = sameFileAs("bob")
        val staged = File(dir, "voice_profiles.json.restore")
        val audio = File(dir, "voiceprint-audio.restore").apply { mkdirs() }
        staged.writeText(
            org.json.JSONObject().put(
                "profiles",
                backupList(
                    "{\"name\":\"ANNA\",\"emb\":[0,0,0,1]}",
                    "{\"name\":\"Dee\",\"emb\":[0,0,0,5]}",
                    "{\"name\":\"Zeros\",\"emb\":[0,0,0,0]}"
                ).put(org.json.JSONObject().put("name", twin).put("emb", org.json.JSONArray("[1,1]")))
            ).toString()
        )
        for (name in listOf("Anna", "Bob", "Dee", "Zeros", "Nobody")) {
            File(audio, VoiceProfileStore.audioNameFor(name)).writeText("the backup's $name")
        }
        assertEquals(2, VoiceProfileStore.mergeRestored(dir, staged, audio))
        assertEquals(listOf("Anna", "Bob", "Dee", twin), names(dir))
        // The phone's own keep their audio, or have none: Bob is not given
        // what the backup has under a name that gives the same file.
        assertEquals(audioOf("Anna", "Dee"), banked(dir))
        assertTrue(annas.contentEquals(File(bank(dir), VoiceProfileStore.audioNameFor("Anna")).readBytes()))
        assertEquals("the backup's Dee", File(bank(dir), VoiceProfileStore.audioNameFor("Dee")).readText())
        assertFalse(staged.exists())
        assertFalse(audio.exists())
        for (p in VoiceProfileStore.load(dir)) assertEquals(p.name, 1.0, length(p.embedding), 1e-6)
    }

    @Test
    fun aBackupTakesOnlyTheAudioOfStoredVoices() {
        val dir = folder.newFolder()
        assertTrue(add(dir, "Anna", 0))
        assertTrue(add(dir, "Bob", 1))
        leaveBehind(dir)
        assertEquals(audioOf("Anna", "Bob"), VoiceProfileStore.ownedAudio(VoiceProfileStore.load(dir)))
        // The export needs a Context: its one line for the bank.
        val backup = source("data/BackupManager.kt")
        val export = backup.substringAfter("fun export(context: Context, out: OutputStream) {").substringBefore("\n    }\n")
        val owned = export.indexOf("        val voiced = VoiceProfileStore.ownedAudio(context)\n")
        val bank = export.indexOf("addDir(zip, File(context.filesDir, \"voiceprint-audio\"), VOICE_AUDIO) { it in voiced }")
        assertTrue(export, owned >= 0 && bank > owned)
        assertEquals(1, Regex("addDir\\(.*VOICE_AUDIO").findAll(backup).count())
    }

    @Test
    fun theAppRunsWhatIsTestedHereOnItsOwnFolder() {
        val store = source("whisper/VoiceProfileStore.kt")
        for (line in listOf(
            "fun load(context: Context): List<VoiceProfile> = load(context.filesDir)",
            "): Boolean = addSample(context.filesDir, name, embedding, model, audio)",
            "fun delete(context: Context, name: String): Boolean = delete(context.filesDir, name)",
            "mergeRestored(context.filesDir, staged, stagedAudio)",
            "): List<VoiceProfile> = reembedForModel(context.filesDir, model, cancelled, embed)",
            "fun ownedAudio(context: Context): Set<String> = ownedAudio(load(context))"
        )) assertTrue(line, line in store)
        // One at a time: no delete sweeps the audio a restore is moving in.
        for (name in listOf("load", "addSample", "delete", "mergeRestored")) {
            assertTrue(name, "    @Synchronized\n    internal fun $name(" in store)
        }
    }

    private fun source(name: String): String {
        val path = "src/main/java/com/meetily/mobile/$name"
        val file = listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }
        if (file == null) fail("$path not found from ${File(".").absolutePath}")
        return file!!.readText()
    }

    @Test
    fun pcm16RoundTripsWithinQuantizationError() {
        val original = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f, 0.123f, -0.987f)
        val decoded = VoiceProfileStore.decodePcm16(
            VoiceProfileStore.encodePcm16(original)
        )
        assertEquals(original.size, decoded.size)
        for (i in original.indices) {
            assertEquals(original[i], decoded[i], 1.5f / 32768f)
        }
    }

    @Test
    fun pcm16ClampsOutOfRangeSamples() {
        val decoded = VoiceProfileStore.decodePcm16(
            VoiceProfileStore.encodePcm16(floatArrayOf(2f, -2f))
        )
        assertEquals(1f, decoded[0], 1.5f / 32768f)
        assertEquals(-1f, decoded[1], 1.5f / 32768f)
    }
}
