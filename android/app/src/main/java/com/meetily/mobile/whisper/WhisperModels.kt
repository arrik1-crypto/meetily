package com.meetily.mobile.whisper

import android.content.Context
import com.meetily.mobile.data.DeviceFit
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.security.ModelIntegrity
import java.io.File

data class WhisperModel(
    val key: String,
    val displayName: String,
    val fileName: String,
    val sizeMb: Int,
    val englishOnly: Boolean,
    /** Pinned SHA-256 of the file; see [ModelIntegrity.verify]. */
    val sha256: String? = null,
    /**
     * Pinned Hugging Face commit of ggerganov/whisper.cpp; null, which no
     * entry has, follows `main`. See android/scripts/model_hashes.py.
     */
    val revision: String? = null
) {
    val url: String
        get() = ModelIntegrity.pinRevision(
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName",
            revision
        )

    /**
     * Estimated memory needs; see DeviceFit.transcriptionWorkingSetMb for
     * the formula. Small and up count as slow on a phone without dot-product
     * instructions: the names already call Small and Turbo slower, and on
     * that build every quantised dot product (Small Q's) is emulated
     * (CpuFeatures).
     */
    val fitNeed: DeviceFit.Need
        get() = DeviceFit.transcriptionNeed(
            key, sizeMb, englishOnly,
            slowOnBaseline = TranscriptionModels.qualityRank(key) >= 3
        )

    /** Smallest phone, in GB of RAM, this is expected to run on (an estimate). */
    val minRamGb: Int get() = fitNeed.minRamGb
}

object WhisperModels {

    /** The commit of ggerganov/whisper.cpp that every file below is fetched from. */
    private const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"

    val ALL: List<WhisperModel> = listOf(
        WhisperModel(
            "tiny.en", "Tiny (English)", "ggml-tiny.en.bin", 75, true,
            sha256 = "921e4cf8686fdd993dcd081a5da5b6c365bfde1162e72b08d75ac75289920b1f", revision = REVISION
        ),
        WhisperModel(
            "tiny", "Tiny (multilingual)", "ggml-tiny.bin", 75, false,
            sha256 = "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21", revision = REVISION
        ),
        WhisperModel(
            "base.en", "Base (English)", "ggml-base.en.bin", 142, true,
            sha256 = "a03779c86df3323075f5e796cb2ce5029f00ec8869eee3fdfb897afe36c6d002", revision = REVISION
        ),
        WhisperModel(
            "base", "Base (multilingual)", "ggml-base.bin", 142, false,
            sha256 = "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe", revision = REVISION
        ),
        // Quantized (q5_1/q5_0) models: ~2.5x smaller than full precision
        // with near-identical accuracy — the practical sweet spot on phones.
        WhisperModel(
            "small.en-q5_1", "Small Q (English, compact)",
            "ggml-small.en-q5_1.bin", 181, true,
            sha256 = "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30", revision = REVISION
        ),
        WhisperModel(
            "small-q5_1", "Small Q (multilingual, compact)",
            "ggml-small-q5_1.bin", 181, false,
            sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", revision = REVISION
        ),
        WhisperModel(
            "small.en", "Small (English, slower)", "ggml-small.en.bin", 466, true,
            sha256 = "c6138d6d58ecc8322097e0f987c32f1be8bb0a18532a3f88f734d1bbf9c41e5d", revision = REVISION
        ),
        WhisperModel(
            "small", "Small (multilingual, slower)", "ggml-small.bin", 466, false,
            sha256 = "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b", revision = REVISION
        ),
        // Near-flagship accuracy; realistic for imports/re-transcription,
        // slow for live use on most phones.
        WhisperModel(
            "large-v3-turbo-q5_0", "Large v3 Turbo Q (best accuracy, slow)",
            "ggml-large-v3-turbo-q5_0.bin", 547, false,
            sha256 = "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", revision = REVISION
        )
    )

    fun byKey(key: String): WhisperModel =
        ALL.firstOrNull { it.key == key } ?: ALL.first { it.key == "base.en" }

    fun dir(context: Context): File =
        File(context.filesDir, "whisper-models").apply { mkdirs() }

    fun fileFor(context: Context, model: WhisperModel): File =
        File(dir(context), model.fileName)

    fun isDownloaded(context: Context, model: WhisperModel): Boolean {
        val file = fileFor(context, model)
        // Guard against truncated downloads: expect at least ~90% of nominal size.
        return file.exists() && file.length() > model.sizeMb * 1024L * 1024L * 9 / 10
    }

    fun delete(context: Context, model: WhisperModel) {
        val file = fileFor(context, model)
        file.delete()
        ResumableDownload.discardPartial(file)
    }

    fun deleteAll(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    /**
     * Removes legacy `.part-*` leftovers and week-old resumable `.part`
     * files; a recent `.part` is kept so the next download resumes it.
     */
    fun cleanPartials(context: Context) {
        ResumableDownload.cleanPartials(dir(context))
    }

    fun isRuntimeAvailable(): Boolean = WhisperBridge.load()

    /**
     * Blocking download with progress callback (0..100). Call from a worker
     * thread. Streams to a .part file (resumed if an earlier run was
     * interrupted) and renames on success.
     */
    fun download(
        context: Context,
        model: WhisperModel,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean = { false }
    ) {
        ResumableDownload.download(
            url = model.url,
            target = fileFor(context, model),
            label = model.fileName,
            expectedSha256 = model.sha256,
            maxBytes = ResumeLogic.maxBytes(model.sizeMb),
            cancelled = cancelled,
            onBytes = ResumableDownload.percentReporter(onProgress)
        )
    }
}
