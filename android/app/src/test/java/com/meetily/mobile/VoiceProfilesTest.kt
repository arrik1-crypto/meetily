package com.meetily.mobile

import com.meetily.mobile.whisper.VoiceProfile
import com.meetily.mobile.whisper.VoiceProfileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class VoiceProfilesTest {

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
