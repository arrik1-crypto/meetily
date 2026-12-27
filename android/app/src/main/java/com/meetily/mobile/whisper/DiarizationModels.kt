package com.meetily.mobile.whisper

import android.content.Context
import com.meetily.mobile.ModelDownloadService
import com.meetily.mobile.PendingModelSelection
import com.meetily.mobile.data.DeviceFit
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.security.ModelIntegrity
import java.io.File

data class DiarizationModel(
    val key: String,
    val displayName: String,
    /** The upstream release asset, which [url] fetches. */
    val fileName: String,
    val approxSizeMb: Int,
    /**
     * SHA-256 of the file [url] serves, checked after each download (see
     * [ModelIntegrity.verify]); null leaves it unchecked. A [legacy] entry
     * has its successor's, as both have one URL: the file on the phone may
     * be the one served before, and is never compared with it.
     */
    val sha256: String? = null,
    /**
     * Name on disk. Differs from [fileName] only for an entry re-keyed after
     * upstream replaced its asset in place: the size check in
     * [DiarizationModels.isDownloaded] would otherwise take the old key's
     * file, whose embeddings are not comparable, for the new one.
     */
    val localName: String = fileName,
    /**
     * Superseded, and offered only to installs that already have it (see
     * [DiarizationModels.offered]); [successor] is the key that replaced it.
     * Its voice profiles carry its key, so switching to the successor
     * re-embeds them like any other model change.
     */
    val legacy: Boolean = false,
    val successor: String? = null
) {
    val url: String
        get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
            "speaker-recongition-models/$fileName" // (typo is real in upstream tag)

    /**
     * Estimated memory needs, by the transcription formula: it runs on the
     * same onnxruntime (DeviceFit.transcriptionWorkingSetMb).
     */
    val fitNeed: DeviceFit.Need
        get() = DeviceFit.speakerIdNeed(key, approxSizeMb)
}

object DiarizationModels {

    // Ordered by recommendation: first entry is the fallback for unknown keys.
    val ALL: List<DiarizationModel> = listOf(
        // Upstream replaced the three WeSpeaker assets in place on 2026-12-07.
        // The graphs are the same. A new metadata entry
        // (feature_normalize_type) has sherpa-onnx take the mean off a clip's
        // features first, which gives other numbers for the same voice: one
        // saved with the earlier file is not recognised by the new one. So
        // each is a new key with its own file, as for CAM++ below.
        DiarizationModel(
            "resnet34-en-v2", "WeSpeaker ResNet34 (English, recommended)",
            "wespeaker_en_voxceleb_resnet34_LM.onnx", 26,
            sha256 = "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b",
            localName = "wespeaker_en_voxceleb_resnet34_LM-2026-12-07.onnx"
        ),
        // The file an earlier Recap downloaded under the old key: the earlier
        // one only where it was fetched before 2026-12-07, as with the old
        // CAM++ key below. The other two ResNets likewise.
        DiarizationModel(
            "resnet34-en", "WeSpeaker ResNet34 (English, earlier download)",
            "wespeaker_en_voxceleb_resnet34_LM.onnx", 26,
            sha256 = "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b",
            legacy = true,
            successor = "resnet34-en-v2"
        ),
        // Deeper WeSpeaker ResNets: noticeably better speaker separation than
        // ResNet34/TitaNet at the cost of size and per-segment compute.
        // Embeddings are not comparable across models: the profile store
        // skips those of another model rather than mis-matching them, and
        // converts the profiles that have banked audio at the next recording
        // or import (VoiceProfileStore.reembedForModel). Only the others need
        // re-enrollment after switching.
        DiarizationModel(
            "resnet293-en-v2", "WeSpeaker ResNet293 (English, most accurate)",
            "wespeaker_en_voxceleb_resnet293_LM.onnx", 109,
            sha256 = "2aabeca5e19cc249b2cffe709953ca7302e7eb6477b9e2ce81ab919be7e9ddcd",
            localName = "wespeaker_en_voxceleb_resnet293_LM-2026-12-07.onnx"
        ),
        DiarizationModel(
            "resnet293-en", "WeSpeaker ResNet293 (English, earlier download)",
            "wespeaker_en_voxceleb_resnet293_LM.onnx", 109,
            sha256 = "2aabeca5e19cc249b2cffe709953ca7302e7eb6477b9e2ce81ab919be7e9ddcd",
            legacy = true,
            successor = "resnet293-en-v2"
        ),
        DiarizationModel(
            "resnet152-en-v2", "WeSpeaker ResNet152 (English, high accuracy)",
            "wespeaker_en_voxceleb_resnet152_LM.onnx", 76,
            sha256 = "4ff3f07cad88fb4697ecf3358ab5634f7217e8398b24bd6da43bf48dd3567423",
            localName = "wespeaker_en_voxceleb_resnet152_LM-2026-12-07.onnx"
        ),
        DiarizationModel(
            "resnet152-en", "WeSpeaker ResNet152 (English, earlier download)",
            "wespeaker_en_voxceleb_resnet152_LM.onnx", 76,
            sha256 = "4ff3f07cad88fb4697ecf3358ab5634f7217e8398b24bd6da43bf48dd3567423",
            legacy = true,
            successor = "resnet152-en-v2"
        ),
        DiarizationModel(
            "titanet-large-en", "TitaNet large (English)",
            "nemo_en_titanet_large.onnx", 97,
            sha256 = "d51abcf31717ef28162f26acb9d44dd4127c3d44c9b8624f699f3425daca8e77"
        ),
        DiarizationModel(
            "titanet-en", "TitaNet small (English)",
            "nemo_en_titanet_small.onnx", 40,
            sha256 = "ad4a1802485d8b34c722d2a9d04249662f2ece5d28a7a039063ca22f515a789e"
        ),
        // Upstream replaced this asset in place on 2026-11-19 with a
        // re-export whose segment pooling no longer depends on the input
        // length modulo 2 s (sherpa-onnx issue 4201). Same URL, different
        // graph, so it is a new key with its own file: embeddings from the
        // two never meet in one voice profile.
        DiarizationModel(
            "campplus-zh-en-v2", "CAM++ (English + Chinese)",
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx", 27,
            sha256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            localName = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced-2026-11-19.onnx"
        ),
        // The file an earlier Recap downloaded under the old key. That is the
        // earlier export only where it was fetched before 2026-11-19: the URL
        // has served the re-export since, so later downloads by those builds
        // are the new graph under this name. Hence "earlier download", not
        // "earlier export". The profiles made with it match it either way.
        DiarizationModel(
            "campplus-zh-en", "CAM++ (English + Chinese, earlier download)",
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx", 28,
            sha256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            legacy = true,
            successor = "campplus-zh-en-v2"
        )
    )

    fun byKey(key: String): DiarizationModel =
        ALL.firstOrNull { it.key == key } ?: ALL.first()

    /**
     * Models worth showing in a picker: everything current, plus any legacy
     * model this install already has. Same rule as NemoModels.offered.
     */
    fun offered(context: Context): List<DiarizationModel> =
        offered { isDownloaded(context, it) }

    /** Context-free core of [offered], unit-tested. */
    internal fun offered(downloaded: (DiarizationModel) -> Boolean): List<DiarizationModel> =
        ALL.filter { !it.legacy || downloaded(it) }

    /**
     * The key to select instead of [selected], or null to keep it: a legacy
     * model that is not on this phone (a new install, whose default it is, or
     * a deleted file) cannot be downloaded, so its successor takes over. One
     * that is on the phone keeps working, matched to the profiles made with it.
     */
    internal fun replacementFor(selected: String, downloaded: (DiarizationModel) -> Boolean): String? {
        val model = ALL.firstOrNull { it.key == selected } ?: return null
        if (!model.legacy || downloaded(model)) return null
        return model.successor?.takeIf { s -> ALL.any { it.key == s && !it.legacy } }
    }

    /**
     * Applies [replacementFor] to the stored selection: at every start, and
     * again before Settings names the model, whose file may have been
     * deleted since. A legacy model picked in an earlier Recap that was
     * still to be downloaded is forgotten: no download brings it any more
     * ([download]). A stat or two.
     */
    fun retireLegacySelection(context: Context) {
        val settings = com.meetily.mobile.data.AppSettings(context)
        replacementFor(settings.diarizationModel) { isDownloaded(context, it) }
            ?.let { settings.diarizationModel = it }
        val kind = ModelDownloadService.KIND_DIARIZE
        val parked = PendingModelSelection.get(context, kind) ?: return
        if (replacementFor(parked) { isDownloaded(context, it) } != null) {
            PendingModelSelection.clearIf(context, kind, parked)
        }
    }

    /**
     * Those of [profiles] that picking [picked] leaves unrecognised until
     * they are converted or saved again: every one made with another (or an
     * unknown) model. Settings asks about them first. None when [inUse]: a
     * model that is selected and on the phone changes nothing when it is
     * picked again. One that is only selected does: [retireLegacySelection]
     * may have selected it, and its file is still to come.
     */
    internal fun leftBehind(
        profiles: List<VoiceProfile>,
        picked: String,
        inUse: Boolean
    ): List<VoiceProfile> =
        if (inUse) emptyList() else profiles.filter { it.model != picked }

    fun dir(context: Context): File =
        File(context.filesDir, "diarization-models").apply { mkdirs() }

    fun fileFor(context: Context, model: DiarizationModel): File =
        File(dir(context), model.localName)

    fun isDownloaded(context: Context, model: DiarizationModel): Boolean {
        // Lenient sanity check (sizes vary across upstream re-exports):
        // anything above a few MB is a plausibly complete model file.
        val file = fileFor(context, model)
        return file.exists() && file.length() > 4L * 1024 * 1024
    }

    fun delete(context: Context, model: DiarizationModel) {
        val file = fileFor(context, model)
        file.delete()
        ResumableDownload.discardPartial(file)
    }

    fun deleteAll(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    /** Legacy `.part-*` leftovers and week-old resumable parts; see [ResumableDownload]. */
    fun cleanPartials(context: Context) {
        ResumableDownload.cleanPartials(dir(context))
    }

    /**
     * Blocking download with 0..100 progress; call from a worker thread.
     * Resumes an interrupted `.part` when the server supports it. Refuses a
     * legacy model: its address serves the file that replaced it, which
     * under the old name would pass for the one the voices were saved with.
     */
    fun download(
        context: Context,
        model: DiarizationModel,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean = { false }
    ) {
        // Settings offers none to download; this catches a list that was
        // open while the file was deleted elsewhere (Storage).
        check(!model.legacy) {
            context.getString(com.meetily.mobile.R.string.diarize_model_replaced)
        }
        ResumableDownload.download(
            url = model.url,
            target = fileFor(context, model),
            label = model.fileName,
            expectedSha256 = model.sha256,
            maxBytes = ResumeLogic.maxBytes(model.approxSizeMb),
            cancelled = cancelled,
            onBytes = ResumableDownload.percentReporter(onProgress)
        )
    }
}
