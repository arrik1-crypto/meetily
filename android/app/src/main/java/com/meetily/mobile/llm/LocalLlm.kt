package com.meetily.mobile.llm

import android.content.Context
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.DeviceFit
import com.meetily.mobile.data.DeviceProbe
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * The embedded on-device chat engine. Keeps one model loaded (lazily, per
 * selected key) and serializes generations; [release] drops it on memory
 * pressure or model switch, and an idle timer drops it [IDLE_RELEASE_MS]
 * after the last generation. LlmClient routes here instead of HTTP when the
 * AI engine setting is "local" — no socket is ever opened for local chat.
 */
object LocalLlm {

    private const val TAG = "LocalLlm"

    private const val MAX_REPLY_TOKENS = 700

    /**
     * Reply budget for the one retry after a model talks itself out of an
     * answer. Deliberately lopsided: the prompt shrinks to pay for it,
     * because a second identical attempt would fail identically.
     */
    private const val RETRY_REPLY_TOKENS = 1_400

    /** Added only on that retry; harmless to models that never deliberate. */
    private const val NO_DELIBERATION =
        "Answer directly. Do not think step by step, do not explain your " +
            "reasoning, and do not emit a think block — write only the " +
            "finished summary."


    /**
     * The context window of the loaded model, in tokens, as llama.cpp
     * created it: the plan's request after the native clamp to the model's
     * trained window. 0 while nothing is loaded. Every budget inside [chat]
     * is derived from this one figure, through the shared shaping rules.
     * Guarded by [lock].
     */
    private var loadedCtx = 0

    /**
     * The window each model was trained on (n_ctx_train), by key, for the
     * models loaded in this process. [plan] clamps to it, so a window
     * planned before the next load is the one llama_jni.c will create.
     * Until a model has been loaded once its entry is missing and the plan
     * is unclamped, which only matters for a model trained on less than the
     * window it is set up for (none in the catalogue). Written under
     * [lock], read without it.
     */
    private val trainedCtx = ConcurrentHashMap<String, Int>()

    /**
     * The window, in tokens, the selected model has or will have on this
     * phone: [DeviceFit.llmPlan] for it, clamped to its trained window once
     * that is known.
     *
     * For prompts built BEFORE [chat] (LlmClient's speaker, chapter and
     * multi-meeting windows), which have to fit in one pass. Inside [chat]
     * the loaded model's real window is used instead. Network endpoints
     * never come here: their budgets do not depend on the phone.
     */
    fun contextTokens(): Int {
        val context = appContext ?: return DeviceFit.LLM_BASE_CONTEXT
        val model = LocalLlmModels.byKey(AppSettings(context).localLlmModel)
        return plan(context, model).contextTokens
    }

    /**
     * Prompt budget in characters for one-pass prompts on the selected
     * model: [PromptShaping.charBudget] of [contextTokens].
     */
    fun charBudget(): Int = PromptShaping.charBudget(contextTokens())

    /** [DeviceFit.llmPlan] for [model] on this phone. */
    private fun plan(context: Context, model: LocalLlmModel): DeviceFit.LlmPlan =
        DeviceFit.llmPlan(model.fitNeed, DeviceProbe.device(context), trainedCtx[model.key])

    /**
     * Progress during long generations: (section, totalSections) while
     * condensing a long transcript, then (0, 0) once as "writing the final
     * summary". Not invoked at all for short single-pass generations.
     */
    @Volatile
    var stageListener: ((Int, Int) -> Unit)? = null

    private var appContext: Context? = null
    private var ptr = 0L
    private var loadedKey: String? = null

    /** NativeWork tag for the loaded model, from load to free. Guarded by [lock]. */
    private var workToken = 0

    /**
     * Guards the native handle. A ReentrantLock rather than a monitor so
     * [release] can DECLINE to wait: it is called from the main thread on
     * memory pressure (RecapApp.onTrimMemory) and from Settings, and
     * inference holds this lock for minutes. Blocking there froze the whole
     * app and risked an ANR.
     */
    private val lock = java.util.concurrent.locks.ReentrantLock()

    /** Set when a release arrived mid-inference; honoured when it finishes. */
    @Volatile
    private var releasePending = false

    /**
     * How long a loaded model may sit unused before it is freed. A model is
     * hundreds of megabytes to gigabytes of native memory; SummaryService
     * releases it explicitly, but Ask, Ask Library, the pre-meeting brief and
     * the digest all went through [chat] and left it resident until the
     * system came asking. Long enough that a run of follow-up questions
     * keeps the model warm, short enough that it does not linger.
     */
    const val IDLE_RELEASE_MS = 60_000L

    /**
     * Frees the model [IDLE_RELEASE_MS] after the last [chat] finished.
     * Cancelled when a chat takes the lock, re-armed when it lets go, so a
     * busy model is never on the clock. Created lazily and pure JVM, so the
     * unit tests that touch this object never start a thread.
     */
    private val idleRelease by lazy { IdleReleaseTimer(IDLE_RELEASE_MS) { releaseIfIdle() } }

    /**
     * Who a stop is for, and the native flag that carries it out.
     *
     * Asked for from a thread other than the one generating: in practice
     * the charger-unplugged broadcast, for a job that was only allowed to
     * run because the phone was on power. Inference is one long JNI call,
     * so without a flag the only way to end it is to wait it out at full
     * CPU, which is exactly the cost the unplug is trying to stop paying.
     * The native flag is process-wide, so [AbortScope] keeps it on the run
     * the stop was meant for.
     */
    private val stops = AbortScope { on ->
        try {
            LlamaBridge.setAbort(on)
        } catch (_: Throwable) {
            // Older native library without the export. The Kotlin-side
            // check still stops the map-reduce loop between sections, so a
            // long run ends at the next boundary rather than not at all.
        }
    }

    /** True while a stop is pending for the calling thread's run. */
    private fun stopRequested(): Boolean = stops.requestedFor(Thread.currentThread())

    /**
     * Ends [owner]'s generation within about a token: the one in flight if
     * [owner] holds the model, else the first one it starts. A chat on any
     * other thread (an Ask, a title) runs on untouched, before and after.
     * Sticky for [owner] until [clearAbort].
     */
    fun requestAbort(owner: Thread) {
        stops.request(owner)
    }

    /**
     * Withdraws the stop so the next run may proceed. Whoever asks for a
     * stop must call this before the job is retried on the same thread,
     * otherwise the retry dies at its first decode.
     */
    fun clearAbort() {
        stops.clear()
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * True when this runtime should serve chat rather than a network
     * endpoint. Routed through [EngineRouting] so the predicate that decides
     * it has JVM test coverage; this method itself needs a Context and so
     * cannot have any.
     */
    fun isSelected(): Boolean {
        val context = appContext ?: return false
        return EngineRouting.staysOnDevice(AppSettings(context).llmEngine)
    }

    /** @see PromptShaping.stripThinking — kept here so callers and tests don't move. */
    fun stripThinking(reply: String): String = PromptShaping.stripThinking(reply)

    /**
     * Runs one chat completion on-device. [messages] is the same
     * OpenAI-shaped array LlmClient builds: [{role, content}, …].
     *
     * [payload] names the bulk text (in practice the transcript) as it
     * appears inside one of the messages. It is the only thing map-reduce
     * may condense: instructions, output formats, the question and the
     * user's own notes around it stay verbatim. No payload, no map-reduce —
     * the prompt is then only middle-trimmed to fit.
     */
    fun chat(
        messages: JSONArray,
        allowMapReduce: Boolean = true,
        payload: String? = null
    ): String {
        val context = appContext
            ?: throw IllegalStateException("On-device AI is not initialized")
        if (!LocalLlmModels.isRuntimeAvailable()) {
            throw IllegalStateException("On-device AI runtime unavailable on this device")
        }
        val settings = AppSettings(context)
        val model = LocalLlmModels.byKey(settings.localLlmModel)
        if (!LocalLlmModels.isDownloaded(context, model)) {
            throw IllegalStateException(
                "On-device model not downloaded — get ${model.displayName} in Settings"
            )
        }

        var pairs = toPairs(messages)

        lock.lock()
        try {
            // The native stop flag now answers to this run alone: up if a
            // stop is pending for this thread, down otherwise, whatever the
            // previous holder left behind.
            stops.enter(Thread.currentThread())
            // In use again: stop the idle clock. Inside the lock, so a chat
            // that was queued behind another cannot have the finishing one's
            // timer left running over it.
            idleRelease.cancel()
            releasePending = false
            ensureLoaded(context, model)

            // Map-reduce: when the prompt far exceeds the context, condense
            // the transcript section-by-section with the same model, then
            // answer over the ordered notes — full coverage instead of a
            // missing middle.
            //
            // Only the named payload, never "the longest message": that was
            // often the system prompt, and condensing it threw away the
            // instructions, meeting labels and required structure along with
            // the transcript, or squeezed the user's own notes into bullets.
            val at = if (payload.isNullOrEmpty()) -1
            else pairs.indexOfFirst { it.second.contains(payload) }
            if (allowMapReduce && payload != null && at >= 0 &&
                needsMapReduce(pairs.sumOf { it.second.length }, loadedCtx)
            ) {
                condenseCached(model.key, payload)?.let { condensed ->
                    pairs = pairs.toMutableList().also {
                        val content = it[at].second
                        val start = content.indexOf(payload)
                        it[at] = it[at].first to (
                            content.substring(0, start) + condensed +
                                content.substring(start + payload.length)
                            )
                    }
                    stageListener?.invoke(0, 0)
                }
            }

            applyThreadBudget()
            val raw = LlamaBridge.generate(
                ptr, pack(fitToContext(pairs, MAX_REPLY_TOKENS)), MAX_REPLY_TOKENS
            )?.trim().orEmpty()
            val reply = stripThinking(raw)
            if (reply.isNotBlank()) return reply

            // Empty has several causes and they are not the same problem.
            // The native layer now says which one, because guessing from
            // this end cost two shipped builds and got the answer wrong
            // both times.
            if (raw.isBlank()) {
                throw IllegalStateException(nativeFailure())
            }
            if (!PromptShaping.thinkingRanOver(raw)) {
                throw IllegalStateException("On-device model returned an empty response")
            }

            // It reasoned for the whole budget and never reached an answer.
            // Retry once with the trade reversed — more room to reply, less
            // to read — and ask it plainly not to deliberate.
            applyThreadBudget()
            val retried = stripThinking(
                LlamaBridge.generate(
                    ptr,
                    pack(
                        fitToContext(
                            pairs + Pair("system", NO_DELIBERATION),
                            RETRY_REPLY_TOKENS
                        )
                    ),
                    RETRY_REPLY_TOKENS
                )?.trim().orEmpty()
            )
            if (retried.isNotBlank()) return retried
            throw IllegalStateException(
                "The on-device model spent its whole reply thinking and never " +
                    "answered. A smaller or non-reasoning model will do better here."
            )
        } finally {
            // A release that arrived mid-inference was deferred rather than
            // blocking its caller; honour it now, off the main thread.
            if (releasePending) freeLocked()
            val stillLoaded = ptr != 0L
            stops.exit()
            lock.unlock()
            // Every caller gets the idle release, not only the ones that
            // remember to call release() themselves.
            if (stillLoaded) idleRelease.schedule()
        }
    }

    /**
     * The reason the engine gave for producing nothing, as a sentence fit to
     * show a user.
     *
     * Falls back to the old wording only when the native library predates
     * [LlamaBridge.lastError] or has nothing recorded — in which case the
     * generic advice is all there ever was.
     */
    private fun nativeFailure(): String {
        val why = try {
            LlamaBridge.lastError()
        } catch (_: Throwable) {
            ""
        }
        return if (why.isNotBlank()) {
            "On-device summary failed: $why"
        } else {
            "The on-device model produced no output. Try a smaller model, " +
                "or a shorter meeting."
        }
    }

    /**
     * Shapes [pairs] to a prompt that provably fits the context window,
     * leaving room for [replyTokens].
     *
     * [PromptShaping.charBudget] is a chars-per-token ESTIMATE, calibrated
     * on prose. A meeting transcript is close to the worst case for it —
     * timestamps, speaker labels and proper nouns all tokenize far worse
     * than three characters each — so the estimate ran optimistic and the
     * prompt overflowed the window. llama.cpp then clamped it, and the
     * clamp is invisible to this side: the summary simply came back empty.
     *
     * So measure instead of guessing, and shrink until it fits. Each pass
     * scales the character budget by how far over the last one was, with a
     * 10% margin so a near-miss converges rather than oscillating.
     *
     * Falls back to the estimate alone if the count is unavailable — an
     * older native library without the export, or a tokenizer failure. That
     * is the behaviour this replaces, so the fallback is never worse.
     */
    private fun fitToContext(
        pairs: List<Pair<String, String>>,
        replyTokens: Int
    ): List<Pair<String, String>> {
        // Matches the native clamp: n_ctx - max_tokens - 8, with a little
        // more held back so we land under it rather than exactly on it.
        // loadedCtx is the window llama.cpp really created, so this agrees
        // with that clamp even when the model's trained window cut ours.
        val limit = loadedCtx - replyTokens - 64
        var chars = PromptShaping.charBudget(loadedCtx, replyTokens)
        var shaped = budgetMessages(pairs, chars)
        repeat(4) {
            val counted = try {
                LlamaBridge.countTokens(ptr, pack(shaped))
            } catch (_: Throwable) {
                -1
            }
            if (counted <= 0 || counted <= limit) return shaped
            val next = PromptShaping.shrinkBudget(chars, counted, limit)
            // budgetMessages has floors of its own, so a budget it cannot
            // honour would loop without shrinking anything. Stop and let the
            // native middle-clamp catch what is left.
            if (next >= chars) return shaped
            chars = next
            shaped = budgetMessages(pairs, chars)
        }
        return shaped
    }

    /**
     * True when [length] characters of prompt are too long for one pass in
     * [contextTokens] of window: middle-trimming would lose too much, so
     * the payload is condensed per section instead.
     */
    fun needsMapReduce(length: Int, contextTokens: Int): Boolean =
        length > PromptShaping.mapReduceThreshold(contextTokens)

    /**
     * Condensed notes by (model, payload hash), most recent last. Section
     * notes do not depend on the question, so without this every follow-up
     * Ask on a long meeting re-ran the whole map-reduce — minutes of full
     * CPU each time — and so did regenerating a summary with a different
     * template. Guarded by [lock], like everything else it serves.
     */
    private val condensedCache = object : LinkedHashMap<String, String>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) =
            size > CONDENSED_CACHE_ENTRIES
    }
    private const val CONDENSED_CACHE_ENTRIES = 3

    /**
     * [condense] through [condensedCache]; caller holds [lock]. Keyed by the
     * window as well as the model, since the window sets the section size.
     */
    private fun condenseCached(modelKey: String, payload: String): String? {
        val key = cacheKey("$modelKey@$loadedCtx", payload)
        condensedCache[key]?.let { return it }
        val condensed = condense(payload) ?: return null
        // A pass with a failed section is not worth keeping: the next run
        // may well manage that section, and a cache would pin the gap.
        if (!stopRequested() && !condensed.contains(PromptShaping.SECTION_UNAVAILABLE)) {
            condensedCache[key] = condensed
        }
        return condensed
    }

    private fun cacheKey(modelKey: String, payload: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(modelKey.toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        digest.update(payload.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Condenses [content] chunk-by-chunk into ordered section notes. Must be
     * called with [lock] held and the model loaded; the thread budget is
     * re-applied per section because a recording can start mid-summary.
     */
    private fun condense(content: String): String? = PromptShaping.condense(
        content = content,
        charBudget = PromptShaping.charBudget(loadedCtx),
        chunkChars = PromptShaping.mapChunkChars(loadedCtx),
        generate = { messages, replyTokens ->
            applyThreadBudget()
            // Measured, like the final pass. A section chunk is 8k characters
            // per 4K of window against the same estimate, so it overflows
            // for the same reason — and an overflowing section came back as
            // "(section notes unavailable)", which reads like the model
            // failing rather than the prompt never having fitted.
            LlamaBridge.generate(
                ptr, pack(fitToContext(messages, replyTokens)), replyTokens
            )?.trim().orEmpty()
        },
        onSection = { index, total -> stageListener?.invoke(index, total) },
        shouldStop = { stopRequested() }
    )

    /** @see PromptShaping.splitIntoChunks — kept here so callers and tests don't move. */
    fun splitIntoChunks(text: String, maxChars: Int, maxChunks: Int): List<String> =
        PromptShaping.splitIntoChunks(text, maxChars, maxChunks)

    /** @see PromptPacking — separators inside meeting content cannot split a message. */
    private fun pack(messages: List<Pair<String, String>>): String = PromptPacking.pack(messages)

    /**
     * Frees the loaded model (memory pressure, model switch, shutdown).
     *
     * NEVER BLOCKS. Callers include the main thread (onTrimMemory, deleting a
     * model in Settings) and inference can hold the lock for minutes, so when
     * the model is busy this records the request and returns; the generation
     * frees it on the way out.
     */
    fun release() {
        if (!lock.tryLock()) {
            releasePending = true
            return
        }
        try {
            freeLocked()
        } finally {
            lock.unlock()
        }
    }

    /**
     * The idle timer's release. Unlike [release] it never leaves a request
     * behind: if a generation holds the lock, or another is waiting for it,
     * the model is in use, and that chat re-arms the timer when it finishes.
     * Setting [releasePending] here would instead free the model the moment
     * that chat ended, defeating the point of keeping it warm.
     */
    private fun releaseIfIdle() {
        if (lock.hasQueuedThreads()) return
        if (!lock.tryLock()) return
        try {
            freeLocked()
        } finally {
            lock.unlock()
        }
    }

    /** Caller must hold [lock]. */
    private fun freeLocked() {
        if (ptr != 0L) {
            LlamaBridge.freeModel(ptr)
            ptr = 0L
            loadedKey = null
            loadedCtx = 0
        }
        endWorkLocked()
        releasePending = false
    }

    /** Caller must hold [lock]. */
    private fun endWorkLocked() {
        com.meetily.mobile.diag.NativeWork.end(workToken)
        workToken = 0
    }

    private fun ensureLoaded(context: Context, model: LocalLlmModel) {
        if (ptr != 0L && loadedKey == model.key) return
        if (ptr != 0L) {
            LlamaBridge.freeModel(ptr)
            ptr = 0L
            loadedKey = null
            loadedCtx = 0
        }
        endWorkLocked()
        // Shared budget: a summary must not out-thread a live recording,
        // and must leave the UI thread a core to run on.
        val threads = currentThreadBudget()
        // The window and the sliding-window cache for this model on this
        // phone. A small model gets 8K only where it still fits comfortably
        // with the larger KV cache; where it is tight, a sliding-window
        // model's (Gemma's) local layers get the small cache: llama_jni.c.
        // A small model that is not tight gets its cache uncompressed.
        val plan = plan(context, model)
        // Before native code sees the file: llama.cpp picks its loader from
        // the file's own architecture entry, so a file that does not name
        // this catalogue entry's architecture is refused here (GgufSanity).
        // The file stays, counted as downloaded, for the user to delete: it
        // is never removed from under a summary.
        val file = LocalLlmModels.fileFor(context, model)
        if (model.architecture == null) {
            android.util.Log.w(TAG, "model ${model.key}: no architecture recorded, file not checked")
        }
        LocalLlmModels.fileProblem(file, model)?.let { why ->
            // By catalogue key, never by path.
            android.util.Log.w(TAG, "model ${model.key} refused: $why")
            throw IllegalStateException(
                context.getString(com.meetily.mobile.R.string.local_llm_file_refused, model.displayName)
            )
        }
        // Tagged before the load, not after: mapping a multi-gigabyte GGUF
        // is exactly where a memory kill or native crash lands, and the
        // exit record should say which model it was. Ends at freeLocked.
        workToken = com.meetily.mobile.diag.NativeWork.begin(
            com.meetily.mobile.diag.NativeJob.SUMMARISE, model.key
        )
        val loaded = try {
            LlamaBridge.initModel(
                file.absolutePath,
                plan.contextTokens, threads, !plan.ramTight, plan.f16Cache
            )
        } catch (t: Throwable) {
            endWorkLocked()
            throw t
        }
        if (loaded == 0L) {
            endWorkLocked()
            throw IllegalStateException("Could not load the on-device model")
        }
        ptr = loaded
        loadedKey = model.key
        // The window llama.cpp really created: the request after the clamp
        // to the model's trained window (and its own rounding to 256).
        val actual = try {
            LlamaBridge.contextSize(loaded)
        } catch (_: Throwable) {
            0
        }
        loadedCtx = if (actual > 0) actual else plan.contextTokens
        val trained = try {
            LlamaBridge.trainedContext(loaded)
        } catch (_: Throwable) {
            0
        }
        if (trained > 0) trainedCtx[model.key] = trained
    }

    private fun toPairs(messages: JSONArray): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until messages.length()) {
            val obj = messages.optJSONObject(i) ?: continue
            val role = obj.optString("role", "user").ifBlank { "user" }
            val content = obj.optString("content", "")
            if (content.isNotBlank()) out.add(role to content)
        }
        return out
    }

    /** @see PromptShaping.budgetMessages — kept here so callers and tests don't move. */
    fun budgetMessages(
        messages: List<Pair<String, String>>,
        charBudget: Int
    ): List<Pair<String, String>> = PromptShaping.budgetMessages(messages, charBudget)

    /**
     * Threads this run may take right now.
     *
     * Read fresh rather than fixed at load: a recording can start long after
     * a summary does, and its capture threads land on top of a pool sized for
     * an idle phone. That surplus is what starves the UI thread.
     */
    private fun currentThreadBudget(): Int =
        com.meetily.mobile.data.HeavyWork.batchThreads(
            com.meetily.mobile.RecordingService.isRunning
        )

    /** Resizes the live context; safe only between generations. */
    private fun applyThreadBudget() {
        val handle = ptr
        if (handle == 0L) return
        try {
            LlamaBridge.setThreads(handle, currentThreadBudget())
        } catch (_: Throwable) {
            // Older native lib without the export: keep the load-time pool.
        }
    }

}
