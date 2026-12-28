package com.meetily.mobile

import android.content.Context
import android.content.ContextWrapper
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.StorageUsage
import com.meetily.mobile.whisper.DiarizationModel
import com.meetily.mobile.whisper.DiarizationModels
import com.meetily.mobile.whisper.VoiceProfile
import com.meetily.mobile.whisper.VoiceProfileStore
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The speaker-model catalogue, and the re-key of the models whose assets
 * upstream replaced in place with files that give other numbers for the same
 * voice: CAM++ on 2026-11-19, the three WeSpeaker ResNets on 2026-12-07.
 */
class DiarizationModelsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val byKey = DiarizationModels.ALL.associateBy { it.key }

    /** The asset both keys are fetched from, and the new key's name on disk. */
    private class ReKeyed(val old: String, val new: String, val asset: String, val newLocal: String)

    private val reKeyed = listOf(
        ReKeyed(
            "resnet34-en", "resnet34-en-v2",
            "wespeaker_en_voxceleb_resnet34_LM.onnx",
            "wespeaker_en_voxceleb_resnet34_LM-2026-12-07.onnx"
        ),
        ReKeyed(
            "resnet293-en", "resnet293-en-v2",
            "wespeaker_en_voxceleb_resnet293_LM.onnx",
            "wespeaker_en_voxceleb_resnet293_LM-2026-12-07.onnx"
        ),
        ReKeyed(
            "resnet152-en", "resnet152-en-v2",
            "wespeaker_en_voxceleb_resnet152_LM.onnx",
            "wespeaker_en_voxceleb_resnet152_LM-2026-12-07.onnx"
        ),
        ReKeyed(
            "campplus-zh-en", "campplus-zh-en-v2",
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced-2026-11-19.onnx"
        )
    )

    // --- The catalogue --------------------------------------------------------------

    @Test
    fun keysAndLocalFilesAreUnique() {
        // A shared local file would let isDownloaded() take one model's file
        // for another's, which is the mix-up the re-key exists to prevent.
        val keys = DiarizationModels.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        val local = DiarizationModels.ALL.map { it.localName }
        assertEquals(local.size, local.toSet().size)
    }

    @Test
    fun theFallbackIsCurrent() {
        // byKey falls back to the first entry; it must never be a legacy one.
        assertEquals("resnet34-en-v2", DiarizationModels.ALL.first().key)
        assertFalse(DiarizationModels.ALL.first().legacy)
        assertEquals("resnet34-en-v2", DiarizationModels.byKey("no-such-model").key)
    }

    @Test
    fun legacyEntriesNameACurrentSuccessorOnTheSameAsset() {
        val legacy = DiarizationModels.ALL.filter { it.legacy }
        assertTrue(legacy.isNotEmpty())
        for (old in legacy) {
            val next = byKey[old.successor]
            assertNotNull("${old.key} has no successor in the catalogue", next)
            assertFalse(next!!.legacy)
            assertEquals(old.url, next.url)
            assertNotEquals(old.localName, next.localName)
            // Listed first, so it is also the first to take over when the
            // old file is deleted and the new one is on the phone.
            assertTrue(old.key, DiarizationModels.ALL.indexOf(next) < DiarizationModels.ALL.indexOf(old))
            assertTrue(old.displayName, old.displayName.endsWith(", earlier download)"))
            assertFalse(next.displayName, "earlier" in next.displayName)
        }
        for (current in DiarizationModels.ALL.filter { !it.legacy }) {
            assertNull(current.successor)
        }
    }

    @Test
    fun theReplacedModelsAreReKeyed() {
        for (pair in reKeyed) {
            val old = byKey.getValue(pair.old)
            val new = byKey.getValue(pair.new)
            assertTrue(pair.old, old.legacy)
            assertEquals(pair.new, old.successor)
            // The old key keeps the file name older installs downloaded.
            assertEquals(pair.asset, old.localName)
            assertEquals(pair.newLocal, new.localName)
            // About as large: the size on the card, and whether the model
            // suits the phone, read alike.
            assertEquals(pair.new, old.approxSizeMb.toDouble(), new.approxSizeMb.toDouble(), 1.0)
            assertTrue(new.url, new.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))
            assertTrue(new.url, new.url.endsWith("/${pair.asset}"))
        }
        assertEquals(reKeyed.map { it.old }, DiarizationModels.ALL.filter { it.legacy }.map { it.key })
        // The new entries read as the old ones did.
        assertEquals("WeSpeaker ResNet34 (English, recommended)", byKey.getValue("resnet34-en-v2").displayName)
        assertEquals("WeSpeaker ResNet293 (English, most accurate)", byKey.getValue("resnet293-en-v2").displayName)
        assertEquals("WeSpeaker ResNet152 (English, high accuracy)", byKey.getValue("resnet152-en-v2").displayName)
    }

    @Test
    fun everyFileHasItsChecksum() {
        val digest = Regex("[0-9a-f]{64}")
        for (model in DiarizationModels.ALL) {
            assertTrue(model.key, model.sha256.orEmpty().matches(digest))
        }
        // An address serves one file, so the old and the new key of a model
        // have one checksum, and no two files share one.
        val byUrl = DiarizationModels.ALL.groupBy({ it.url }, { it.sha256 })
        for ((url, checksums) in byUrl) assertEquals(url, 1, checksums.toSet().size)
        assertEquals(byUrl.size, DiarizationModels.ALL.map { it.sha256 }.toSet().size)
    }

    @Test
    fun legacyIsOfferedOnlyWhereDownloaded() {
        val none = DiarizationModels.offered { false }.map { it.key }
        for (pair in reKeyed) {
            assertFalse(pair.old in none)
            assertTrue(pair.new in none)
        }
        assertEquals(DiarizationModels.ALL.count { !it.legacy }, none.size)

        val all = DiarizationModels.offered { true }.map { it.key }
        assertEquals(DiarizationModels.ALL.map { it.key }, all)
    }

    // --- A phone that used the old key ------------------------------------------------

    @Test
    fun aMissingLegacySelectionMovesToItsSuccessor() {
        val nothing = { _: DiarizationModel -> false }
        val everything = { _: DiarizationModel -> true }
        for (pair in reKeyed) {
            assertEquals(pair.new, DiarizationModels.replacementFor(pair.old, nothing))
            // Still on the phone: it keeps working with the profiles made with it.
            assertNull(DiarizationModels.replacementFor(pair.old, everything))
            // Current models and unknown keys are never moved here.
            assertNull(DiarizationModels.replacementFor(pair.new, nothing))
        }
        assertNull(DiarizationModels.replacementFor("titanet-en", nothing))
        assertNull(DiarizationModels.replacementFor("no-such-model", nothing))
    }

    /** A phone with the files of [models] on it, and no setting stored. */
    private fun phone(vararg models: String): Context {
        val settings = FakeContext()
        val files = folder.newFolder()
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = File(files, "cache").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = settings.getSharedPreferences(name, mode)
        }
        for (key in models) {
            RandomAccessFile(DiarizationModels.fileFor(context, byKey.getValue(key)), "rw")
                .use { it.setLength(5L * 1024 * 1024) }
        }
        return context
    }

    private fun filesOn(phone: Context): List<String> = DiarizationModels.dir(phone).list()!!.sorted()

    /** The key in use after the app's start, or after Settings showed the section. */
    private fun selectionAfter(phone: Context): String {
        DiarizationModels.retireLegacySelection(phone)
        return AppSettings(phone).diarizationModel
    }

    @Test
    fun aPhoneWithoutTheFileMovesOn() {
        // Nothing downloaded and nothing chosen, as on a new install: the
        // default is a key nothing can be downloaded under any more.
        assertTrue(byKey.getValue(AppSettings(phone()).diarizationModel).legacy)
        assertEquals("resnet34-en-v2", selectionAfter(phone()))
        // The default was never downloaded, another model was.
        assertEquals("resnet34-en-v2", selectionAfter(phone("titanet-en")))
        for (pair in reKeyed) {
            val phone = phone("titanet-en")
            AppSettings(phone).diarizationModel = pair.old
            assertEquals(pair.new, selectionAfter(phone))
            assertEquals(listOf(byKey.getValue("titanet-en").localName), filesOn(phone))
        }
        // A model that was not replaced stays selected, downloaded or not.
        val phone = phone()
        AppSettings(phone).diarizationModel = "titanet-en"
        assertEquals("titanet-en", selectionAfter(phone))
    }

    @Test
    fun aPhoneWithTheFileKeepsIt() {
        // The default is all that is left where the settings were lost and
        // the file was not: it must still name the file the voices were
        // saved with.
        assertEquals("resnet34-en", selectionAfter(phone("resnet34-en")))
        for (pair in reKeyed) {
            val phone = phone(pair.old)
            AppSettings(phone).diarizationModel = pair.old
            assertEquals(pair.old, selectionAfter(phone))
            // The file stays as it is, and is not taken for the new one.
            assertEquals(listOf(pair.asset), filesOn(phone))
            assertTrue(pair.old, DiarizationModels.isDownloaded(phone, byKey.getValue(pair.old)))
            assertFalse(pair.new, DiarizationModels.isDownloaded(phone, byKey.getValue(pair.new)))
            // Once it is deleted, the setting moves on.
            DiarizationModels.delete(phone, byKey.getValue(pair.old))
            assertEquals(pair.new, selectionAfter(phone))
        }
    }

    @Test
    fun aLegacyPickStillToBeDownloadedIsForgotten() {
        // Picked in an earlier Recap, whose download ended with the update.
        // Left there, Settings would say it is switching to it.
        val kind = ModelDownloadService.KIND_DIARIZE
        for (pair in reKeyed) {
            val phone = phone("titanet-en")
            AppSettings(phone).diarizationModel = "titanet-en"
            PendingModelSelection.set(phone, kind, pair.old)
            assertEquals("titanet-en", selectionAfter(phone))
            assertNull(pair.old, PendingModelSelection.get(phone, kind))
            // One of today's models waits for its download as before.
            PendingModelSelection.set(phone, kind, pair.new)
            assertEquals("titanet-en", selectionAfter(phone))
            assertEquals(pair.new, PendingModelSelection.get(phone, kind))
        }
    }

    @Test
    fun aLegacyModelIsNeverDownloaded() {
        // Its address serves the file that replaced it.
        for (model in DiarizationModels.ALL.filter { it.legacy }) {
            val phone = phone()
            // Cancelled from the start: were it not refused, it would end
            // before the first byte, with one of the two excluded here.
            val refused = runCatching {
                DiarizationModels.download(phone, model, onProgress = {}, cancelled = { true })
            }.exceptionOrNull()
            assertNotNull(model.key, refused)
            assertFalse("${model.key} $refused", refused is InterruptedException || refused is IOException)
            assertEquals(model.key, emptyList<String>(), filesOn(phone))
        }
        val download = body(source("whisper/DiarizationModels.kt"), "    fun download(")
        val refusal = download.indexOf("check(!model.legacy) {")
        assertTrue(download, refusal in 0 until download.indexOf("ResumableDownload.download("))
        assertTrue(download, "R.string.diarize_model_replaced" in download)
        assertTrue(download, "expectedSha256 = model.sha256," in download)
    }

    // --- Saved voices -----------------------------------------------------------------

    @Test
    fun profilesFromTheOldFileNeverMatchTheNewOne() {
        // The same voice embedded by the two files is not comparable, so a
        // profile tagged with the old key is skipped under the new key (and
        // re-embedded from its banked audio by reembedForModel).
        val v = floatArrayOf(1f, 0f, 0f)
        for (pair in reKeyed) {
            val profiles = listOf(VoiceProfile("Mei", v, 3, model = pair.old))
            assertNull(VoiceProfileStore.match(profiles, v, model = pair.new))
            assertEquals("Mei", VoiceProfileStore.match(profiles, v, model = pair.old))
            assertFalse(VoiceProfileStore.continuesProfile(profiles.single(), v, pair.new))
        }
    }

    @Test
    fun aPickAsksAboutTheVoicesOfOtherModels() {
        val v = floatArrayOf(1f, 0f, 0f)
        val voices = listOf(
            VoiceProfile("Mei", v, 3, model = "resnet34-en"),
            VoiceProfile("Ana", v, 3, model = "resnet34-en-v2"),
            // From before voices were tagged with their model.
            VoiceProfile("Bob", v, 3)
        )
        fun asked(picked: String, inUse: Boolean) =
            DiarizationModels.leftBehind(voices, picked, inUse).map { it.name }
        assertEquals(listOf("Mei", "Bob"), asked("resnet34-en-v2", inUse = false))
        assertEquals(listOf("Ana", "Bob"), asked("resnet34-en", inUse = false))
        assertEquals(listOf("Mei", "Ana", "Bob"), asked("titanet-en", inUse = false))
        // Selected and on the phone: picking it again changes nothing.
        assertEquals(emptyList<String>(), asked("titanet-en", inUse = true))
        // All of them made with the model picked, or none at all.
        assertEquals(emptyList<VoiceProfile>(), DiarizationModels.leftBehind(voices.take(1), "resnet34-en", false))
        assertEquals(emptyList<VoiceProfile>(), DiarizationModels.leftBehind(emptyList(), "resnet34-en-v2", false))
    }

    // --- Where Settings asks them -----------------------------------------------------

    @Test
    fun theSectionNeverNamesAMissingEarlierDownload() {
        val settings = source("SettingsActivity.kt")
        val section = body(settings, "    private fun updateDiarizeSection() {\n")
        val moved = section.indexOf("        DiarizationModels.retireLegacySelection(this)\n")
        assertTrue(section, moved in 0 until section.indexOf("DiarizationModels.byKey(settings.diarizationModel)"))
        // The list deletes, and then shows the section again.
        val list = body(settings, "    private fun showDiarizeModelDialog() {\n")
        for (delete in listOf("DiarizationModels.delete(this, ", "DiarizationModels.deleteAll(this)\n")) {
            assertEquals(delete, 2, list.split(delete).size)
            val after = list.substringAfter(delete).substringBefore("\n            }")
            assertEquals(after, "updateDiarizeSection()", after.lines().map { it.trim() }.last { it != "}" })
        }
        // For those who never open Settings.
        assertTrue("DiarizationModels.retireLegacySelection(this)" in source("RecapApp.kt"))
    }

    @Test
    fun theListAsksBeforeAPickThatLeavesVoicesBehind() {
        val list = body(source("SettingsActivity.kt"), "    private fun showDiarizeModelDialog() {\n")
        val pick = squash(list.substringAfter("            onPick = { key ->\n").substringBefore("\n            },\n"))
        assertTrue(
            pick,
            "val profiles = DiarizationModels.leftBehind( VoiceProfileStore.load(this), model.key, " +
                "inUse = model.key == settings.diarizationModel && " +
                "DiarizationModels.isDownloaded(this, model) ) " +
                "if (profiles.isEmpty()) { applyDiarizeModelPick(model) } else {" in pick
        )
        // Both numbers are of the voices asked about, not of all saved ones.
        assertTrue(pick, "val convertible = profiles.count { VoiceProfileStore.hasStoredAudio(this, it.name) }" in pick)
        assertTrue(pick, "val manual = profiles.size - convertible" in pick)
        assertTrue(pick, "getString( R.string.voice_switch_auto, convertible, profiles.size )" in pick)
        assertTrue(pick, "if (manual > 0) { append(\"\\n\\n\") append(getString(R.string.voice_switch_reenroll, manual)) }" in pick)
        assertTrue(text("voice_switch_auto"), "of %2\$d saved voices made with another model" in text("voice_switch_auto"))
        // The other way to the pick is the button of the question.
        assertEquals(pick, 3, pick.split("applyDiarizeModelPick(model)").size)
        assertTrue(pick, "setPositiveButton(R.string.voice_switch_go) { _, _ -> applyDiarizeModelPick(model) }" in pick)
    }

    @Test
    fun theListShowsAnEarlierDownloadAndADeleteFallsBackToOne() {
        val list = squash(body(source("SettingsActivity.kt"), "    private fun showDiarizeModelDialog() {\n"))
        assertTrue(list, "entriesProvider = { DiarizationModels.offered(this).map { model ->" in list)
        assertTrue(list, "DiarizationModels.ALL .filter { DiarizationModels.isDownloaded(this, it) } .map { it.key }" in list)
    }

    @Test
    fun storageListsAnEarlierDownloadButNeverTheModelInUse() {
        for (old in DiarizationModels.ALL.filter { it.legacy }) {
            val phone = phone(old.key, old.successor!!)
            fun unused() = StorageUsage.unusedModels(StorageScan.modelsOnDisk(phone), StorageScan.modelsInUse(phone))
                .map { it.key }
            AppSettings(phone).diarizationModel = old.successor!!
            assertEquals(listOf(old.key), unused())
            // Deleted there, it could not be downloaded again.
            AppSettings(phone).diarizationModel = old.key
            assertEquals(listOf(old.successor), unused())
        }
    }

    @Test
    fun deletingAnEarlierDownloadPromisesNoOther() {
        val settings = source("SettingsActivity.kt")
        val speakers = body(settings, "    private fun showDiarizeModelDialog() {\n")
        assertTrue(
            speakers,
            "replacedBody = R.string.delete_replaced_speaker_model_body.takeIf { model.legacy }\n" in speakers
        )
        // A transcription model may be an earlier one as well (NemoModels).
        val transcription = squash(body(settings, "    private fun showModelDialog() {\n"))
        assertTrue(
            transcription,
            "replacedBody = R.string.delete_replaced_model_body.takeIf { " +
                "com.meetily.mobile.whisper.NemoModels.byKeyOrNull(key)?.legacy == true }" in transcription
        )
        // Every other model, and every other list, has the usual question.
        assertNull(ModelPickerSheet.Entry("key", "name", "meta", downloaded = true, selected = false).replacedBody)
        val sheet = squash(source("ModelPickerSheet.kt"))
        assertTrue(sheet, "getString( entry.replacedBody ?: R.string.delete_model_body, entry.title )" in sheet)
        val voices = "R.string.delete_replaced_speaker_voices) }"
        assertTrue(
            sheet,
            "val replaced = entriesProvider().mapNotNull { it.replacedBody } var message = context.getString( " +
                "if (replaced.isEmpty()) R.string.delete_all_models_body else R.string.delete_all_replaced_body ) " +
                "if (R.string.delete_replaced_speaker_model_body in replaced) { " +
                "message += \"\\n\\n\" + context.getString($voices" in sheet
        )
        assertTrue(sheet, ".setMessage(message) .setPositiveButton(R.string.model_delete) { _, _ -> onDeleteAll()" in sheet)
        // Storage deletes such a file only while another model is in use.
        val storage = squash(body(source("StorageActivity.kt"), "    private fun confirmDeleteModels() {\n"))
        assertTrue(
            storage,
            "if (unused.any { it.family == StorageUsage.Family.SPEAKER && DiarizationModels.byKey(it.key).legacy } ) { " +
                "message += \"\\n\\n\" + getString($voices" in storage
        )
        assertTrue(storage, ".setMessage(message)" in storage)
        for (name in listOf("delete_replaced_model_body", "delete_replaced_speaker_model_body")) {
            assertTrue(text(name), "You can\\'t download it again, only the newer model" in text(name))
        }
        // Storage's question can be about such a file as well.
        for (name in listOf("delete_all_replaced_body", "storage_delete_unused_message")) {
            assertTrue(text(name), "which isn\\'t possible for any that a newer model has replaced." in text(name))
        }
        // Voices saved with a speaker model are lost to it as well.
        for (name in listOf("delete_replaced_speaker_model_body", "delete_replaced_speaker_voices")) {
            val says = "convert to another model only if they have stored audio. The others would have to be saved again."
            assertTrue(text(name), text(name).endsWith(says))
        }
        // A publisher may replace a file at any time, so none is promised
        // for later (ModelIntegrity).
        for (name in listOf("delete_model_body", "delete_all_models_body") + listOf(
            "delete_replaced_model_body", "delete_replaced_speaker_model_body",
            "delete_all_replaced_body", "storage_delete_unused_message"
        )) {
            assertFalse(text(name), "anytime" in text(name) || "any time" in text(name))
        }
    }

    private fun source(name: String): String = read("src/main/java/com/meetily/mobile/$name")

    /** The string resource called [name], as the file has it. */
    private fun text(name: String): String {
        val all = read("src/main/res/values/strings.xml") + read("src/main/res/values/strings_storage.xml")
        assertTrue(name, "<string name=\"$name\">" in all)
        return all.substringAfter("<string name=\"$name\">").substringBefore("</string>")
    }

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun read(path: String): String =
        listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    /** The body of the member that starts with [header]. */
    private fun body(source: String, header: String): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n    }\n")
    }

    private fun squash(text: String): String = text.split(Regex("\\s+")).joinToString(" ")
}
