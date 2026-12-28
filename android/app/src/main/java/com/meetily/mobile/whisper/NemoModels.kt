package com.meetily.mobile.whisper

import android.content.Context
import com.meetily.mobile.data.DeviceFit
import com.meetily.mobile.data.HttpRangeTransport
import com.meetily.mobile.data.RangeTransport
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.security.ModelIntegrity
import java.io.File

/**
 * NVIDIA NeMo speech models (Parakeet TDT, Nemotron streaming) served
 * through the bundled sherpa-onnx runtime. Unlike whisper's single ggml
 * file, each model is a directory of ONNX parts downloaded individually
 * from the sherpa-onnx conversions on Hugging Face.
 */
data class NemoFile(
    val name: String,
    val sizeMb: Int,
    /** Pinned SHA-256 of the file; see [ModelIntegrity.verify]. */
    val sha256: String? = null
)

/**
 * Byte-weighted progress across a model's files, deduped to whole percent.
 *
 * Every other downloader in the app keeps a `lastPercent` guard so a large
 * file reports at most 101 times; the NeMo path used to report once per
 * socket read, which flooded the main thread (each report rebuilds the
 * foreground notification) and made the UI crawl while a 600 MB Parakeet
 * or Nemotron model downloaded. Emitting `null` means "nothing changed —
 * don't tell anyone". Pure (no Android, no I/O) — unit-tested.
 */
class NemoProgressAggregator(totalBytes: Long) {

    private val total = totalBytes.coerceAtLeast(1L)
    private var doneBytes = 0L
    private var lastPercent = -1

    /** Percent to report for the in-flight file, or null when unchanged. */
    fun onBytes(read: Long, nominalBytes: Long): Int? =
        emit(
            ((doneBytes + read.coerceAtMost(nominalBytes)) * 100 / total)
                .toInt().coerceIn(0, 99)
        )

    /** Percent to report once a file is complete, or null when unchanged. */
    fun onFileDone(nominalBytes: Long): Int? {
        doneBytes += nominalBytes
        return emit((doneBytes * 100 / total).toInt().coerceIn(0, 100))
    }

    private fun emit(percent: Int): Int? {
        if (percent == lastPercent) return null
        lastPercent = percent
        return percent
    }
}

data class NemoModel(
    val key: String,
    val displayName: String,
    /** Hugging Face repo holding the sherpa-onnx export. */
    val repo: String,
    val files: List<NemoFile>,
    /** Streaming (OnlineRecognizer) vs offline (OfflineRecognizer). */
    val streaming: Boolean,
    val englishOnly: Boolean,
    /**
     * The checkpoint takes a language-ID prompt, so each stream must be told
     * which language to decode (see [languageOption]). Off for every model
     * that shipped before Nemotron 3.5: those have no language-tag tokens,
     * and setting the option on them would be a change with nothing to gain.
     */
    val languagePrompt: Boolean = false,
    /**
     * Superseded, and offered only to installs that already downloaded it.
     * Removing the entry outright would strand those users: their selected
     * model key would stop resolving and fall through to the whisper family.
     */
    val legacy: Boolean = false,
    /**
     * Who trained the weights: the source the model cards end with
     * ("632 MB · Multilingual · NVIDIA"), matching the credit in
     * ModelLicences and notices.txt. Never the converter, since every entry
     * here is a sherpa-onnx export.
     */
    val publisher: String = "NVIDIA",
    /**
     * Pinned Hugging Face commit of [repo]; null, which no entry has,
     * follows `main`. One revision covers all [files]: they ship together.
     * See android/scripts/model_hashes.py.
     */
    val revision: String? = null
) {
    val totalMb: Int get() = files.sumOf { it.sizeMb }

    /**
     * Value for sherpa-onnx's per-stream `"language"` option, or null when
     * the model takes no language prompt. "auto" is an explicit, documented
     * value for these exports — not the absence of a setting.
     */
    val languageOption: String?
        get() = languageOptionFor(null)

    /**
     * [languageOption] with the user's pinned language ([pinned], a Whisper
     * code or null for auto); see MeetingLanguage.nemoOption.
     */
    fun languageOptionFor(pinned: String?): String? =
        com.meetily.mobile.data.MeetingLanguage.nemoOption(languagePrompt, englishOnly, pinned)

    fun urlFor(file: NemoFile): String =
        ModelIntegrity.pinRevision("https://huggingface.co/$repo/resolve/main/${file.name}", revision)

    /**
     * Estimated memory needs over all [files]; see
     * DeviceFit.transcriptionWorkingSetMb for the formula. Never counted as
     * slow for the processor: onnxruntime picks its kernels at run time, so
     * the ggml build tier (CpuFeatures) says nothing about its speed.
     */
    val fitNeed: DeviceFit.Need
        get() = DeviceFit.transcriptionNeed(key, totalMb, englishOnly, slowOnBaseline = false)

    /** Smallest phone, in GB of RAM, this is expected to run on (an estimate). */
    val minRamGb: Int get() = fitNeed.minRamGb
}

object NemoModels {

    // One list per model: the exports share their file names, not their
    // files. v2, v3 and the English Nemotron state the same nominal sizes;
    // v3's decoder and joiner are 11 and 6 MB in truth, inside the margin of
    // the ceiling a download is stopped at (ResumeLogic.maxBytes).
    private val PARAKEET_V2_INT8 = listOf(
        NemoFile("encoder.int8.onnx", 622, "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353"),
        NemoFile("decoder.int8.onnx", 7, "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41"),
        NemoFile("joiner.int8.onnx", 2, "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428"),
        NemoFile("tokens.txt", 1, "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d")
    )

    private val PARAKEET_V3_INT8 = listOf(
        NemoFile("encoder.int8.onnx", 622, "75746d7d8c3c386eb12e4a853f97bc821c577f2635aba078777ed3466c5dfd2f"),
        NemoFile("decoder.int8.onnx", 7, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
        NemoFile("joiner.int8.onnx", 2, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
        NemoFile("tokens.txt", 1, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d")
    )

    private val NEMOTRON_EN_INT8 = listOf(
        NemoFile("encoder.int8.onnx", 622, "2f6ae81fe4ccd69ef04cdf048ecd49628e2d3148a6195e152a91b4d2497952dc"),
        NemoFile("decoder.int8.onnx", 7, "1fb1795cb46e7d0e99b2e096eae83f7e324294e895975a1a894b0384cbbe37f6"),
        NemoFile("joiner.int8.onnx", 2, "a3f41dccc0f67f37e4210051d1c39a29d473c841cfc32fe574135bac890db91d"),
        NemoFile("tokens.txt", 1, "dc0b4584ab2e4ddbf888425c076c61b736e7356a015250db7d307e6f1a8188ff")
    )

    /**
     * Nemotron 3.5's parts, read off the published repo rather than assumed
     * from its English sibling — the multilingual vocabulary makes the
     * decoder and joiner several times larger, and the encoder is bigger
     * too. Sizes drive the progress bar, the "MB" label and the ceiling a
     * download is stopped at (ResumeLogic.maxBytes, which leaves 16 MB or
     * 10% of room); the .ok sidecars decide completeness (see
     * fileComplete).
     */
    private val NEMOTRON_35_INT8 = listOf(
        NemoFile("encoder.int8.onnx", 658, "2fff2166acaa535bd969fb223c1f0783d71029f143cb298bc54c2afe85abf772"),
        NemoFile("decoder.int8.onnx", 15, "19f9c98fc6d0a2c33a65a43b36fdb2e914c26c0aa9764be3aebc502a1e982fb0"),
        NemoFile("joiner.int8.onnx", 10, "4101c7c679a0bc30483794b27a059e34e79232aa2068d78d51231a22c8b0d7ce"),
        NemoFile("tokens.txt", 1, "729cc103155bafa785f9cd45746cd41cabe97eab7182fc04d594129587958f8a")
    )

    /**
     * Parakeet Ultra's parts, in MiB as the progress code counts them, read
     * off the first upload; the pinned one's encoder is a MiB larger. The
     * pinned files have 653,312,951 bytes (encoder), 11,845,274 (decoder),
     * 6,355,277 (joiner) and 93,939 (tokens.txt). The names are v3's, and
     * so is the vocabulary (tokens.txt is byte-identical), because Moondream
     * post-trained v3 without changing its graph.
     */
    private val PARAKEET_ULTRA_INT8 = listOf(
        NemoFile("encoder.int8.onnx", 622, "11c856ea0e80397aeff33bdb14ff80e7adf67d331da1797626a9c57b16aa1250"),
        NemoFile("decoder.int8.onnx", 11, "1fab98fe6c12aded87d2da66272cc9e148d0a0044ce3850a12fe56302ec4a922"),
        NemoFile("joiner.int8.onnx", 6, "8a71aaccfdba3d451775507a889afd2257d2e754463fd81095a8c8f290f924c2"),
        NemoFile("tokens.txt", 1, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d")
    )

    val ALL: List<NemoModel> = listOf(
        NemoModel(
            key = "parakeet-tdt-v2",
            displayName = "Parakeet TDT 0.6B v2 (English, imports)",
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
            files = PARAKEET_V2_INT8,
            streaming = false,
            englishOnly = true,
            revision = "c71fb9dd741f3f98f5149db796c59affd29341f3"
        ),
        NemoModel(
            key = "parakeet-tdt-v3",
            displayName = "Parakeet TDT 0.6B v3 (25 languages)",
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            files = PARAKEET_V3_INT8,
            streaming = false,
            englishOnly = false,
            revision = "1b9656b62082e659d631466eedad15e7fa75b2e0"
        ),
        // Opt-in alongside v3, which stays as it is: Moondream's post-training
        // of the same 0.6B TDT graph over the same 25 languages, so it loads
        // through the same offline transducer path with the same options.
        // sherpa-onnx's own FLEURS runs put it ahead of v3 in English,
        // German, French and Spanish, but nobody has compared the two on
        // phone-recorded meetings, so nothing suggests it over v3.
        //
        // The upload pinned here (commit 4b0343ca of 2026-12-24) keeps the
        // encoder's depthwise and subsampling convolutions in float32
        // (sherpa-onnx #4179), which recovers about two WER points of the
        // int8 loss in English; the upload of 2026-11-07 did not. The pinned
        // files were run with sherpa-onnx 2.0.3 on a computer and
        // transcribed test recordings correctly. An install that has the
        // earlier upload keeps it, since its .ok sidecars mark it complete.
        NemoModel(
            key = "parakeet-ultra",
            displayName = "Parakeet Ultra 0.6B (25 languages, Moondream)",
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8",
            files = PARAKEET_ULTRA_INT8,
            streaming = false,
            englishOnly = false,
            publisher = "Moondream",
            revision = "4b0343cafa24552cee726dedd0c36d7aaf97d87d"
        ),
        // Supersedes nemotron-en: same 600M cache-aware FastConformer-RNNT,
        // plus language-ID prompt conditioning over 40 language-locales. It
        // is the only fast path the app has for anything outside Parakeet
        // v3's 25 European languages — Japanese and Korean (both in NVIDIA's
        // transcription-ready tier) and Mandarin (broad-coverage: usable
        // untuned, but not in the top tier) otherwise fall through to
        // Whisper turbo, which costs ~3 minutes of compute per minute of
        // audio against Parakeet's ~0.36.
        //
        // 1120 ms is the largest published chunk size. Chunks reach here
        // already VAD-cut, so nothing downstream is latency-bound, and a
        // larger chunk means fewer encoder invocations per second of audio.
        NemoModel(
            key = "nemotron-3.5",
            displayName = "Nemotron 3.5 Streaming 0.6B (40 locales)",
            repo = "csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-" +
                "1120ms-int8-2026-06-11",
            files = NEMOTRON_35_INT8,
            streaming = true,
            englishOnly = false,
            languagePrompt = true,
            revision = "cba1c96ca5ef0e8393b50584ae153a79145dc492"
        ),
        NemoModel(
            key = "nemotron-en",
            displayName = "Nemotron Streaming 0.6B (English)",
            repo = "csukuangfj/sherpa-onnx-nemotron-speech-streaming-en-0.6b-int8-2026-01-14",
            files = NEMOTRON_EN_INT8,
            streaming = true,
            englishOnly = true,
            legacy = true,
            revision = "f13b0c6a48186fdd9fdd8d203b9527b0b709b09f"
        )
    )

    fun byKeyOrNull(key: String): NemoModel? = ALL.firstOrNull { it.key == key }

    /**
     * Models worth showing in a picker: everything current, plus any legacy
     * model this install actually has on disk. A legacy model stays usable
     * and deletable for whoever downloaded it, and is invisible to everyone
     * else — so it costs nothing to a new install and strands no old one.
     */
    fun offered(context: Context): List<NemoModel> =
        offered { isDownloaded(context, it) }

    /** Context-free core of [offered], so the stranding rule is unit-testable. */
    internal fun offered(downloaded: (NemoModel) -> Boolean): List<NemoModel> =
        ALL.filter { !it.legacy || downloaded(it) }

    fun dir(context: Context, model: NemoModel): File =
        File(File(context.filesDir, "nemo-models"), model.key).apply { mkdirs() }

    /** True when the sherpa-onnx native runtime loads on this device. */
    fun isRuntimeAvailable(): Boolean = try {
        System.loadLibrary("sherpa-onnx-jni")
        true
    } catch (_: Throwable) {
        // UnsatisfiedLinkError on unsupported ABIs; already-loaded is fine
        // (loadLibrary is idempotent and doesn't throw when loaded).
        false
    }

    fun isDownloaded(context: Context, model: NemoModel): Boolean {
        val dir = dir(context, model)
        return model.files.all { file -> fileComplete(dir, file) }
    }

    private fun okFile(dir: File, file: NemoFile): File = File(dir, file.name + ".ok")

    /**
     * A file counts as complete when its .ok sidecar (written only after a
     * download finished and was verified) records the file's current byte
     * count. The nominal-size heuristic remains as a fallback so installs
     * that downloaded before sidecars existed are not asked to re-download —
     * but sidecars are authoritative, because the nominal sizes are rounded
     * and an install may hold an earlier upload.
     */
    private fun fileComplete(dir: File, file: NemoFile): Boolean {
        val f = File(dir, file.name)
        if (!f.exists() || f.length() == 0L) return false
        val ok = okFile(dir, file)
        if (ok.exists()) {
            val recorded = ok.readText().trim().toLongOrNull()
            if (recorded != null && recorded == f.length()) return true
        }
        // Legacy fallback (pre-sidecar installs): tiny files just need to be
        // non-empty; ONNX parts must be at least ~85% of nominal size.
        return if (file.sizeMb <= 1) {
            f.length() > 0
        } else {
            f.length() > file.sizeMb * 1024L * 1024L * 85 / 100
        }
    }

    fun delete(context: Context, model: NemoModel) {
        dir(context, model).deleteRecursively()
    }

    fun deleteAll(context: Context) {
        File(context.filesDir, "nemo-models").deleteRecursively()
    }

    /**
     * Legacy `.part-*` leftovers and week-old resumable parts; a recent
     * `.part` is kept so the next download resumes it within the file.
     */
    fun cleanPartials(context: Context) {
        ResumableDownload.cleanPartials(File(context.filesDir, "nemo-models"), recursive = true)
    }

    /**
     * The files of [model] in [dir] that a download builds on, by name: the
     * complete ones. When that is all of them they are not even read: a
     * finished model may be an earlier upload, which goes on working. In an
     * unfinished one each is compared with its pinned SHA-256 first, and one
     * that differs is deleted, since the files still to come would not
     * belong with it. Nothing is deleted when [cancelled] while comparing.
     */
    internal fun keptFiles(dir: File, model: NemoModel, cancelled: () -> Boolean): Set<String> {
        val complete = model.files.filter { fileComplete(dir, it) }
        if (complete.size == model.files.size) return complete.map { it.name }.toSet()
        val (kept, others) = complete.partition {
            ModelIntegrity.matches(File(dir, it.name), it.sha256, cancelled)
        }
        for (file in others) {
            File(dir, file.name).delete()
            okFile(dir, file).delete()
        }
        return kept.map { it.name }.toSet()
    }

    /**
     * Blocking multi-file download with aggregate progress (0..100 weighted
     * by nominal sizes). Call from a worker thread. Files already complete
     * are skipped ([keptFiles]), and an interrupted file resumes from its
     * `.part`.
     *
     * Progress is deduped by [NemoProgressAggregator]: reporting on every
     * socket read (as this did before) floods the main thread with
     * notification rebuilds and makes the foreground UI crawl.
     */
    fun download(
        context: Context,
        model: NemoModel,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean = { false }
    ) = download(dir(context, model), model, onProgress, cancelled)

    internal fun download(
        dir: File,
        model: NemoModel,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean = { false },
        transport: RangeTransport = HttpRangeTransport
    ) {
        val kept = keptFiles(dir, model, cancelled)
        val progress = NemoProgressAggregator(model.totalMb * 1024L * 1024L)
        for (file in model.files) {
            val target = File(dir, file.name)
            val nominal = file.sizeMb * 1024L * 1024L
            if (file.name in kept) {
                progress.onFileDone(nominal)?.let(onProgress)
                continue
            }
            val ceiling = ResumeLogic.maxBytes(file.sizeMb)
            downloadOne(model.urlFor(file), target, file.sha256, ceiling, cancelled, transport) { read ->
                progress.onBytes(read, nominal)?.let(onProgress)
            }
            // Record the verified byte count so completeness never depends on
            // the nominal-size guess again (see fileComplete).
            okFile(dir, file).writeText(target.length().toString())
            progress.onFileDone(nominal)?.let(onProgress)
        }
    }

    private fun downloadOne(
        url: String,
        target: File,
        expectedSha256: String?,
        maxBytes: Long,
        cancelled: () -> Boolean,
        transport: RangeTransport,
        onBytes: (Long) -> Unit
    ) {
        // Length (truncation) and content (the pinned SHA-256) are verified
        // before the rename, so a bad part never reaches onnxruntime.
        ResumableDownload.download(
            url = url,
            target = target,
            label = target.name,
            expectedSha256 = expectedSha256,
            maxBytes = maxBytes,
            cancelled = cancelled,
            onBytes = { received, _ -> onBytes(received) },
            transport = transport
        )
    }
}
