package com.meetily.mobile.llm

import android.content.Context
import com.meetily.mobile.R
import com.meetily.mobile.data.DeviceFit
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.security.ModelIntegrity
import java.io.File
import java.io.IOException

data class LocalLlmModel(
    val key: String,
    val displayName: String,
    val fileName: String,
    val url: String,
    val sizeMb: Int,
    /**
     * Pinned SHA-256 of the file; see [ModelIntegrity.verify]. Null, which
     * no entry has, skips only the hash comparison, not the length check.
     */
    val sha256: String? = null,
    /**
     * Pinned Hugging Face commit: [downloadUrl] fetches
     * `/resolve/<revision>/` instead of the mutable `/resolve/main/`. Null,
     * which no entry has, follows main. See android/scripts/model_hashes.py.
     */
    val revision: String? = null,
    /**
     * The RAM its display name states ("12 GB+ RAM"), when it states one. It
     * can only raise [minRamGb] above what the formula estimates, so the
     * label and the picker's fit badge never disagree.
     */
    val documentedRamGb: Int? = null,
    /**
     * The most context, in tokens, this model is run with: 8192 for a small
     * model (a file up to DeviceFit.SMALL_LLM_MAX_MB, about 2B parameters),
     * 4096 for 3B and larger. A phone gets the larger window only where it
     * holds the model comfortably with the bigger KV cache
     * ([DeviceFit.llmPlan]); llama_jni.c then clamps it to the window the
     * model was trained on.
     */
    val contextTokens: Int = DeviceFit.defaultLlmContextTokens(sizeMb),
    /**
     * The architecture the published file declares (its
     * "general.architecture" entry), read off the file's own metadata
     * upstream, never assumed from the model's name. llama.cpp chooses its
     * loader by that entry, so a file that names any other architecture is
     * refused before it is loaded ([LocalLlmModels.fileProblem]). Null only
     * for an entry whose value could not be confirmed: its file loads
     * unchecked, with a warning in the log.
     */
    val architecture: String? = null
) {
    /** [url] with [revision] pinned in: what is fetched. */
    val downloadUrl: String
        get() = ModelIntegrity.pinRevision(url, revision)

    /**
     * Estimated memory needs; see DeviceFit.llmWorkingSetMb for the formula.
     * Every model a gigabyte or larger counts as slow on a phone without
     * dot-product instructions, where every quantised matmul is emulated
     * (CpuFeatures): the two the catalogue calls fast are the ones below it.
     */
    val fitNeed: DeviceFit.Need
        get() = DeviceFit.llmNeed(
            key, sizeMb, documentedRamGb, slowOnBaseline = sizeMb >= 1000,
            contextTokens = contextTokens
        )

    /** Smallest phone, in GB of RAM, this is expected to run on (an estimate). */
    val minRamGb: Int get() = fitNeed.minRamGb
}

/** GGUF chat models for the embedded llama.cpp engine (filesDir/llm-models). */
object LocalLlmModels {

    /**
     * Each entry's [LocalLlmModel.architecture] is what its repository's
     * published GGUF metadata declared on 2026-12-04 (Hugging Face's model
     * API, which reads the files' own "general.architecture"), not a
     * guess from the name: Mistral 7B v0.3's file, for one, declares
     * "llama". A re-export upstream reaches nobody while the revision and
     * SHA-256 here stand; whoever moves them to it checks this value too.
     */
    val ALL: List<LocalLlmModel> = listOf(
        LocalLlmModel(
            "qwen2.5-1.5b",
            "Qwen 2.5 1.5B (recommended)",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/" +
                "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1120,
            sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            revision = "91cad51170dc346986eccefdc2dd33a9da36ead9",
            architecture = "qwen2"
        ),
        LocalLlmModel(
            "qwen2.5-0.5b",
            "Qwen 2.5 0.5B (fastest, lighter answers)",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/" +
                "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            491,
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            revision = "9217f5db79a29953eb74d5343926648285ec7e67",
            architecture = "qwen2"
        ),
        LocalLlmModel(
            "llama3.2-3b",
            "Llama 3.2 3B (best quality, slower)",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/" +
                "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            2020,
            sha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            revision = "5ab33fa94d1d04e903623ae72c95d1696f09f9e8",
            architecture = "llama"
        ),
        LocalLlmModel(
            "gemma3-1b",
            "Gemma 3 1B (fast, light)",
            "google_gemma-3-1b-it-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/google_gemma-3-1b-it-GGUF/resolve/main/" +
                "google_gemma-3-1b-it-Q4_K_M.gguf",
            800,
            sha256 = "12bf0fff8815d5f73a3c9b586bd8fee8e7b248c935de70dec367679873d0f29d",
            revision = "116f76234503685a98f572982177b11d44ec8ff1",
            architecture = "gemma3"
        ),
        LocalLlmModel(
            "gemma3-4b",
            "Gemma 3 4B (great quality · 6 GB+ RAM)",
            "google_gemma-3-4b-it-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/google_gemma-3-4b-it-GGUF/resolve/main/" +
                "google_gemma-3-4b-it-Q4_K_M.gguf",
            2490,
            sha256 = "4996030242583a40aa151ff93f49ed787ac8c25e4120c3ae4588b2e2a7d1ae94",
            revision = "71506238f970075ca85125cd749c28b1b0eee84e",
            documentedRamGb = 6,
            architecture = "gemma3"
        ),
        LocalLlmModel(
            "gemma4-e2b",
            "Gemma 4 E2B (newest Gemma · 8 GB+ RAM)",
            "gemma-4-E2B-it-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF/resolve/main/" +
                "gemma-4-E2B-it-Q4_K_M.gguf",
            3110,
            sha256 = "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8",
            revision = "0314792d7f1f7e229411f620751375812bb9faf2",
            documentedRamGb = 8,
            architecture = "gemma4"
        ),
        // Google's own quantisation-aware-trained Q4_0 builds, opt-in next to
        // the unsloth files (which stay as they are). Text model only: the
        // repo's mmproj file is the vision tower, which nothing here loads.
        // Like the unsloth files, the GGUF asks for BOS (add_bos_token) and
        // its Gemma 4 template emits bos_token, so the prompt takes the same
        // path and ends up with one BOS: llama_jni.c adds it at tokenisation
        // only when the rendered prompt does not already start with it. Its
        // EOS is <eos> where unsloth's is <turn|>; llama.cpp ends generation
        // on both for Gemma 4. Unmeasured on phones against the unsloth
        // files, so neither is suggested over the other. Like them, they are
        // above DeviceFit.SMALL_LLM_MAX_MB and so set up for the 4K window
        // (contextTokens' default), far inside the window they were trained
        // on (131,072 tokens for E2B). On arm64 phones with dotprod their
        // Q4_0 bulk is the one catalogue bulk KleidiAI's dotprod/i8mm
        // kernels take (see CMakeLists.txt).
        LocalLlmModel(
            "gemma4-e2b-qat",
            "Gemma 4 E2B QAT (Google's Q4_0 · 8 GB+ RAM)",
            "gemma-4-E2B_q4_0-it.gguf",
            "https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf/resolve/main/" +
                "gemma-4-E2B_q4_0-it.gguf",
            3350,
            sha256 = "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634",
            revision = "675cff42a74c774d6cb76f76d8eacb49b48c9b93",
            documentedRamGb = 8,
            architecture = "gemma4"
        ),
        LocalLlmModel(
            "gemma4-e4b",
            "Gemma 4 E4B (excellent · 12 GB+ RAM)",
            "gemma-4-E4B-it-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/gemma-4-E4B-it-GGUF/resolve/main/" +
                "gemma-4-E4B-it-Q4_K_M.gguf",
            4980,
            sha256 = "85a896a047553e842f25297ee5b031d64ff30147d9c4af17b1e4b394cd1fab87",
            revision = "bfc15c382204943c3a8fff0c750b94ae2364d7a3",
            documentedRamGb = 12,
            architecture = "gemma4"
        ),
        LocalLlmModel(
            "gemma4-e4b-qat",
            "Gemma 4 E4B QAT (Google's Q4_0 · 12 GB+ RAM)",
            "gemma-4-E4B_q4_0-it.gguf",
            "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main/" +
                "gemma-4-E4B_q4_0-it.gguf",
            5155,
            sha256 = "676c35070db6dbe52f93e9c864ee0fba4eddea94b9c875d9cb10daff453fbaee",
            revision = "4b4a2c1d584be7264f87aac328a1bc739ce81b6c",
            documentedRamGb = 12,
            architecture = "gemma4"
        ),
        LocalLlmModel(
            "mistral-7b",
            "Mistral 7B v0.3 (flagship phones · 12 GB+ RAM)",
            "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Mistral-7B-Instruct-v0.3-GGUF/resolve/main/" +
                "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            4370,
            sha256 = "1270d22c0fbb3d092fb725d4d96c457b7b687a5f5a715abe1e818da303e562b6",
            revision = "61fd4167fff3ab01ee1cfe0da183fa27a944db48",
            documentedRamGb = 12,
            architecture = "llama"
        ),
        LocalLlmModel(
            "llama3.1-8b",
            "Llama 3.1 8B (flagship phones · 12 GB+ RAM)",
            "Meta-Llama-3.1-8B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Meta-Llama-3.1-8B-Instruct-GGUF/resolve/main/" +
                "Meta-Llama-3.1-8B-Instruct-Q4_K_M.gguf",
            4920,
            sha256 = "7b064f5842bf9532c91456deda288a1b672397a54fa729aa665952863033557c",
            revision = "bf5b95e96dac0462e2a09145ec66cae9a3f12067",
            documentedRamGb = 12,
            architecture = "llama"
        ),
        // The smaller Qwen 3.5 sizes, opt-in next to the 9B and from the same
        // quantiser. Same architecture (qwen35) and template family: the
        // template's thinking switch is turned off at render time
        // (chat_render.cpp), and any think block that still appears is
        // stripped (PromptShaping). Text GGUFs only; the repos' mmproj files
        // are the vision tower. Not yet checked for summary quality or speed
        // on a phone, so the suggested default stays Qwen 2.5 1.5B. The 2B
        // file is under DeviceFit.SMALL_LLM_MAX_MB, so like the other small
        // models it is set up for the 8K window (contextTokens' default);
        // the 4B keeps 4K. Both are trained on 262,144 tokens, so
        // llama_jni.c's clamp to the trained window never applies.
        LocalLlmModel(
            "qwen35-2b",
            "Qwen 3.5 2B (newer, small · 4 GB+ RAM)",
            "Qwen_Qwen3.5-2B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen_Qwen3.5-2B-GGUF/resolve/main/" +
                "Qwen_Qwen3.5-2B-Q4_K_M.gguf",
            1396,
            sha256 = "57a1085840f497d764a7fc5d346922dbde961efb54cc792ea81d694fd846a1d8",
            revision = "7d26695454df6de5fbcce2e58681e62dae06ce43",
            documentedRamGb = 4,
            architecture = "qwen35"
        ),
        LocalLlmModel(
            "qwen35-4b",
            "Qwen 3.5 4B (newer, mid-size · 8 GB+ RAM)",
            "Qwen_Qwen3.5-4B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen_Qwen3.5-4B-GGUF/resolve/main/" +
                "Qwen_Qwen3.5-4B-Q4_K_M.gguf",
            3013,
            sha256 = "13c16f426047e2de38cd075bdade4a7bcbc8c774384876f677740cda65f8a983",
            revision = "4168f45a16a1290d65a4ec0fa312ae917a4c15d6",
            documentedRamGb = 8,
            architecture = "qwen35"
        ),
        LocalLlmModel(
            "qwen3.5-9b",
            "Qwen 3.5 9B (flagship phones · 16 GB RAM)",
            "Qwen_Qwen3.5-9B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen_Qwen3.5-9B-GGUF/resolve/main/" +
                "Qwen_Qwen3.5-9B-Q4_K_M.gguf",
            5680,
            sha256 = "d784ce9eda1a5a7b51e8f705a9e6310844bf4f173654d115823c775fdea56d43",
            revision = "182be2fd6c7bc44887d88a91cb03ff009cc9f549",
            documentedRamGb = 16,
            architecture = "qwen35"
        ),
        // Domain specialist — same engine, domain-tuned weights (a Gemma 3 4B
        // base, so its chat template is already proven here). Summaries
        // remain drafts, not clinical documents.
        //
        // SaulLM 7B (legal) was withdrawn: its Q4_K_M file was deleted from
        // the quantisation repo, so the download could only ever 404.
        // RecapApp moves anyone who had it selected onto a model that exists.
        LocalLlmModel(
            "medgemma-4b",
            "MedGemma 4B (medical · 6 GB+ RAM)",
            "medgemma-4b-it-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/medgemma-4b-it-GGUF/resolve/main/" +
                "medgemma-4b-it-Q4_K_M.gguf",
            2490,
            sha256 = "d842e8d2aca3fc5e613c5f9255e693768eeccae729e5c2653159eb79afe751f3",
            revision = "fa17ea2647ef236db91adfe1465a61ab6562cf2c",
            documentedRamGb = 6,
            architecture = "gemma3"
        )
    )

    fun byKey(key: String): LocalLlmModel =
        ALL.firstOrNull { it.key == key } ?: ALL.first()

    /** [LocalLlmModel.fitNeed] by key; null for a key the catalogue lacks. */
    fun fitNeedOrNull(key: String): DeviceFit.Need? = ALL.firstOrNull { it.key == key }?.fitNeed

    fun dir(context: Context): File =
        File(context.filesDir, "llm-models").apply { mkdirs() }

    fun fileFor(context: Context, model: LocalLlmModel): File =
        File(dir(context), model.fileName)

    fun isDownloaded(context: Context, model: LocalLlmModel): Boolean {
        val file = fileFor(context, model)
        return file.exists() && file.length() > model.sizeMb * 1024L * 1024L * 9 / 10
    }

    fun delete(context: Context, model: LocalLlmModel) {
        val file = fileFor(context, model)
        file.delete()
        ResumableDownload.discardPartial(file)
    }

    fun deleteAll(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    /**
     * Removes legacy `.part-*` leftovers and resumable `.part` files that
     * have sat untouched for a week; a recent `.part` is kept so the next
     * download resumes it (see [ResumableDownload]).
     */
    fun cleanPartials(context: Context) {
        ResumableDownload.cleanPartials(dir(context))
    }

    fun isRuntimeAvailable(): Boolean = LlamaBridge.load()

    /**
     * Why [file] must not be loaded as [model], or null when it may be: it
     * is a GGUF file that declares the architecture recorded for this
     * catalogue entry (see [GgufSanity]). Null as well, unchecked, for an
     * entry with no architecture recorded. Reads the file's metadata, a few
     * megabytes at most: call from a worker thread.
     */
    fun fileProblem(file: File, model: LocalLlmModel): String? {
        val expected = model.architecture ?: return null
        return GgufSanity.refusal(file, expected)
    }

    /**
     * Blocking download with 0..100 progress; call from a worker thread.
     * Resumes an interrupted `.part` when the server supports it.
     */
    fun download(
        context: Context,
        model: LocalLlmModel,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean = { false }
    ) {
        val file = fileFor(context, model)
        ResumableDownload.download(
            url = model.downloadUrl,
            target = file,
            label = model.fileName,
            expectedSha256 = model.sha256,
            maxBytes = ResumeLogic.maxBytes(model.sizeMb),
            cancelled = cancelled,
            onBytes = ResumableDownload.percentReporter(onProgress)
        )
        // Checked once here as well as before every load (LocalLlm), so a
        // file that is not this model is refused and gone as soon as it
        // arrives, instead of counting as downloaded until the next summary.
        fileProblem(file, model)?.let { why ->
            // By catalogue key, never by path.
            android.util.Log.w(TAG, "model ${model.key} refused after download: $why")
            delete(context, model)
            throw IOException(context.getString(R.string.download_error_wrong_model))
        }
    }

    private const val TAG = "LocalLlmModels"
}
