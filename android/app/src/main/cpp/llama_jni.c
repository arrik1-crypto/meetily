#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#if defined(__aarch64__)
/* getauxval and HWCAP_ASIMDDP, for keep_weights_mapped. */
#include <sys/auxv.h>
#include <asm/hwcap.h>
#endif
#include <android/log.h>
#include "llama.h"
/* Jinja rendering and control-token-safe tokenisation (chat_render.cpp). */
#include "chat_render.h"
#include "kleidiai_env.h"
/* The log callback shared with whisper_jni.c (engine_log.c). */
#include "engine_log.h"

#define TAG "meetily_llama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

/*
 * Why the last generate()/countTokens() failed.
 *
 * generate() returns NULL from six distinct native paths, and an immediate
 * end-of-turn returns an empty string. Kotlin's `?.trim().orEmpty()` mapped
 * every one of them to the same blank string and the same sentence in the
 * UI — "the on-device model produced no output" — which named the one cause
 * (the model) that often was not involved. Two speculative fixes were
 * shipped against that sentence before anyone could tell the cases apart.
 *
 * Not thread-safe by design: LocalLlm serialises every call through one
 * lock, so there is exactly one in flight.
 */
static char g_last_error[512] = "";

#define FAIL(...) do { \
        snprintf(g_last_error, sizeof(g_last_error), __VA_ARGS__); \
        LOGE("%s", g_last_error); \
    } while (0)

/*
 * Set from another thread to stop a generation that is already running.
 *
 * The whole reply comes back from ONE JNI call, so without this the only
 * way to end a generation early is to wait for it — minutes, at full CPU,
 * on a phone that has just come off its charger. Checked before every
 * decode AND by ggml between graph nodes (the context's abort callback), so
 * a 512-token prompt batch that is already running stops too, instead of
 * finishing tens of seconds of work nobody wants any more.
 *
 * Deliberately NOT cleared here. Whoever set it clears it, so that a flag
 * raised while a run was between calls still stops the next one instead of
 * being consumed by the run it arrived too late for.
 */
static volatile int g_abort = 0;

/* Distinguishes a deliberate stop from every other empty return. */
#define ABORT_MESSAGE "generation was stopped"

JNIEXPORT void JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_setAbort(JNIEnv *env, jobject thiz, jboolean on) {
    (void) env;
    (void) thiz;
    g_abort = on ? 1 : 0;
}

static bool llama_should_abort(void *data) {
    (void) data;
    return g_abort != 0;
}

/*
 * On-device chat completion for the local AI engine. One loaded model at a
 * time (the Kotlin side serializes calls); each generate() is a fresh
 * conversation: apply the model's chat template, drop whatever the KV cache
 * holds past the prefix shared with the previous prompt, decode the rest in
 * n_batch chunks, then sample until EOG or the token budget.
 */

typedef struct {
    struct llama_model *model;
    struct llama_context *ctx;
    struct llama_sampler *smpl;
    /*
     * The tokens whose KV entries are still valid in ctx, from the previous
     * generate(): its prompt, then its reply. cached[i] is the token that
     * was decoded at position i. An Ask follow-up repeats the same system
     * message (summary plus transcript, thousands of tokens), the earlier
     * questions and their answers with only the tail changed, so everything
     * up to the first differing token is reused instead of decoded again.
     * n_cached is 0 whenever the cache state is unknown: after a prompt that
     * was stopped or failed, or a fresh load.
     */
    llama_token *cached;
    int32_t n_cached;
    /*
     * llama_model_n_swa(model): the sliding-window size, or 0 for a model
     * without sliding-window attention. Read by the prefix-reuse check.
     */
    int32_t n_swa;
} local_llm;

/*
 * The context to create: what Kotlin asked for (DeviceFit.llmPlan), never
 * more than the model was trained on. llama.cpp itself only warns of a
 * "possible training context overflow" past n_ctx_train, and positions the
 * model never saw in training can degrade its answers. It also rounds n_ctx
 * UP to a multiple of 256 (llama-context.cpp), so a clamped value is
 * rounded down first, or that rounding could carry it past the trained
 * window again. LlamaBridge.contextSize reports the result.
 *
 * DeviceFit.clampToTrainedContext is the same rule in Kotlin, and must stay
 * the same: Kotlin applies it itself once it knows the trained window
 * (LlamaBridge.trainedContext), and this is the safety net for the first
 * load, before it does.
 */
static uint32_t context_for_model(int32_t requested, int32_t n_ctx_train) {
    uint32_t n = requested > 0 ? (uint32_t) requested : 4096;
    if (n_ctx_train > 0 && n > (uint32_t) n_ctx_train) {
        n = (uint32_t) n_ctx_train;
        if (n >= 256) n -= n % 256;
    }
    return n;
}

static void forget_cache(local_llm *llm) {
    free(llm->cached);
    llm->cached = NULL;
    llm->n_cached = 0;
}

/*
 * Whether to load every weight from the model file's mapping, as
 * 3.23.0-beta1 (llama.cpp v1.0.0) did, rather than let ggml copy some of
 * them into buffers of its own.
 *
 * True only for the baseline library on a CPU without dot-product
 * instructions. Since llama.cpp v1.1.0, ggml's CPU_REPACK copies Q4_0 and
 * Q8_0 matmul weights into anonymous memory there, for NEON kernels written
 * for such CPUs (ggml-cpu/repack.cpp, the !ggml_cpu_has_dotprod()
 * branches), a tied Q8_0 output head included. At v1.0.0 nothing took them
 * there, and KleidiAI takes nothing without dotprod. These are the phones
 * with the least memory to spare, and no phone has shown that the speed is
 * worth the memory, so they keep the file mapping and forgo that speed-up.
 * use_extra_bufts = false keeps every extra buffer type (CPU_REPACK,
 * KleidiAI) away from the weights, which on such a CPU is the placement
 * v1.0.0 made.
 *
 * ggml_cpu_has_dotprod() is the compile-time test repack.cpp makes: 0 in
 * the baseline library, 1 in :native-v82. This file is compiled without
 * ggml's CPU flags in both libraries, so it cannot tell them apart itself.
 * HWCAP_ASIMDDP is what ggml's KleidiAI glue reads to decide that the CPU
 * has dotprod (ggml-feats.h).
 */
static bool keep_weights_mapped(void) {
#if defined(__aarch64__)
    return !ggml_cpu_has_dotprod() && (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) == 0;
#else
    return false;
#endif
}

JNIEXPORT jlong JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_initModel(
        JNIEnv *env, jobject thiz, jstring model_path, jint n_ctx, jint n_threads,
        jboolean full_swa_cache, jboolean f16_cache) {
    (void) thiz;
    const char *path = (*env)->GetStringUTFChars(env, model_path, NULL);
    if (path == NULL) return 0;

    llama_log_set(meetily_engine_log, NULL);
    meetily_kleidiai_env();
    llama_backend_init();

    struct llama_model_params mparams = llama_model_default_params();
    if (keep_weights_mapped()) {
        mparams.use_extra_bufts = false;
        LOGI("no dotprod: weight repacking off, weights stay in the file mapping");
    }
    struct llama_model *model = llama_model_load_from_file(path, mparams);
    (*env)->ReleaseStringUTFChars(env, model_path, path);
    if (model == NULL) {
        LOGE("failed to load model");
        return 0;
    }

    const int32_t n_ctx_train = llama_model_n_ctx_train(model);
    const int32_t n_swa = llama_model_n_swa(model);

    struct llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = context_for_model(n_ctx, n_ctx_train);
    cparams.n_batch = 512;
    /*
     * Sliding-window models (Gemma 3 and 4: most layers attend only to the
     * last n_swa tokens) keep a full-size cache for those layers by default
     * (swa_full = true). On a phone where the model is tight, Kotlin asks
     * for the small one instead: with swa_full false llama.cpp sizes those
     * layers' cache to GGML_PAD(min(n_ctx, n_swa + n_ubatch), 256) cells
     * (llama-kv-cache-iswa.cpp), 1024 for a 512-token window rather than
     * n_ctx. Answers are unchanged; what it costs is prefix reuse, which
     * the check in generateBytes handles. n_seq_max stays at its default 1,
     * the case llama.h's swa_full note does not warn about.
     */
    cparams.swa_full = (full_swa_cache || n_swa <= 0) ? true : false;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;
    cparams.n_threads_batch = n_threads > 0 ? n_threads : 4;
    cparams.abort_callback = llama_should_abort;
    cparams.abort_callback_data = NULL;

    /*
     * The type of the KV cache. q8_0 for most models: at 4096 ctx on a 7-9B
     * model this frees roughly half a gigabyte versus fp16, which is the
     * difference between surviving and being LMK-killed on 12 GB phones.
     *
     * F16 where Kotlin asks for it: a small model on a phone with room
     * (DeviceFit.llmPlan). ggml's fast matrix path for attention takes F16
     * keys and values but not q8_0 ones (ggml-cpu/ops.cpp,
     * ggml_compute_forward_flash_attn_ext_f16), and long prompts are read
     * much faster on it. Not for sliding-window models (n_swa > 0): they
     * gained nothing from it when measured, and would still pay the memory.
     *
     * Flash attention stays on for both: a quantized V cache requires it,
     * and the fast F16 path is inside it. If a model/device combination
     * rejects F16, q8_0 is next; if it rejects that too, default fp16 KV
     * with flash attention left to llama.cpp.
     */
    const bool try_f16 = f16_cache && n_swa <= 0;
    const char *cache_type = try_f16 ? "F16" : "q8_0";
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = try_f16 ? GGML_TYPE_F16 : GGML_TYPE_Q8_0;
    cparams.type_v = try_f16 ? GGML_TYPE_F16 : GGML_TYPE_Q8_0;
    struct llama_context *ctx = llama_init_from_model(model, cparams);
    if (ctx == NULL && try_f16) {
        LOGI("F16 KV + flash-attn rejected; retrying with q8_0");
        cache_type = "q8_0";
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
        ctx = llama_init_from_model(model, cparams);
    }
    if (ctx == NULL) {
        LOGI("q8_0 KV + flash-attn rejected; retrying with default cache");
        cache_type = "F16 (default attention)";
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        ctx = llama_init_from_model(model, cparams);
    }
    if (ctx == NULL) {
        LOGE("failed to create context");
        llama_model_free(model);
        return 0;
    }

    struct llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    struct llama_sampler *smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.3f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(0xC0FFEE));

    local_llm *llm = (local_llm *) malloc(sizeof(local_llm));
    if (llm == NULL) {
        llama_sampler_free(smpl);
        llama_free(ctx);
        llama_model_free(model);
        return 0;
    }
    llm->model = model;
    llm->ctx = ctx;
    llm->smpl = smpl;
    llm->cached = NULL;
    llm->n_cached = 0;
    llm->n_swa = n_swa;
    LOGI("local model loaded (n_ctx=%u, requested %d, trained %d; n_swa=%d, %s SWA cache; %s KV)",
         llama_n_ctx(ctx), (int) n_ctx, (int) n_ctx_train, (int) n_swa,
         n_swa <= 0 ? "no" : (cparams.swa_full ? "full" : "small"), cache_type);
    return (jlong) (intptr_t) llm;
}

/*
 * The context the model was really created with: initModel's request after
 * context_for_model and llama.cpp's rounding. Kotlin budgets every prompt
 * against this rather than against what it asked for.
 */
JNIEXPORT jint JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_contextSize(JNIEnv *env, jobject thiz, jlong ptr) {
    (void) env;
    (void) thiz;
    if (ptr == 0) return 0;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    return (jint) llama_n_ctx(llm->ctx);
}

/*
 * The context window the loaded model was trained on (its GGUF
 * <arch>.context_length), or 0 when the file does not say. Kotlin keeps it
 * per model so the window it plans before the next load is already clamped.
 */
JNIEXPORT jint JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_trainedContext(JNIEnv *env, jobject thiz, jlong ptr) {
    (void) env;
    (void) thiz;
    if (ptr == 0) return 0;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    const int32_t n = llama_model_n_ctx_train(llm->model);
    return (jint) (n > 0 ? n : 0);
}

JNIEXPORT void JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_freeModel(
        JNIEnv *env, jobject thiz, jlong ptr) {
    (void) env;
    (void) thiz;
    if (ptr == 0) return;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    llama_sampler_free(llm->smpl);
    llama_free(llm->ctx);
    llama_model_free(llm->model);
    forget_cache(llm);
    free(llm);
}

/*
 * Resizes the thread pool between generations.
 *
 * A recording can start after a summary is already under way, and its
 * capture threads land on top of a pool that was sized for an idle phone.
 * Called from LocalLlm at the top of each generate(), where no decode is in
 * flight, so this never races a running batch.
 */
JNIEXPORT void JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_setThreads(
        JNIEnv *env, jobject thiz, jlong ptr, jint n_threads) {
    (void) env;
    (void) thiz;
    if (ptr == 0 || n_threads <= 0) return;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    llama_set_n_threads(llm->ctx, n_threads, n_threads);
}

/* Frees the non-NULL entries of a char * array. */
static void free_all(char **items, size_t n) {
    for (size_t i = 0; i < n; i++) {
        free(items[i]);
        items[i] = NULL;
    }
}

/*
 * packed messages: per message, 0x1e + role + 0x1f + content. Parsed into
 * llama_chat_message entries pointing into a NUL-punched copy, run through
 * the model's chat template, and tokenized.
 *
 * Returns a malloc'd token array and writes the count to *out_n, or NULL on
 * failure. Shared by generate() and countTokens() so the two can never
 * disagree about what a prompt costs — a measurement the caller cannot rely
 * on is worse than no measurement at all.
 */
static llama_token *tokenize_packed(
        JNIEnv *env, local_llm *llm, jstring packed, int32_t *out_n) {
    *out_n = 0;

    const char *packed_c = (*env)->GetStringUTFChars(env, packed, NULL);
    if (packed_c == NULL) return NULL;
    char *work = strdup(packed_c);
    (*env)->ReleaseStringUTFChars(env, packed, packed_c);
    if (work == NULL) {
        FAIL("could not copy the packed prompt (out of memory)");
        return NULL;
    }

    /* Parse the packed messages. */
    struct llama_chat_message msgs[32];
    size_t n_msgs = 0;
    char *cursor = work;
    while (n_msgs < 32) {
        char *rs = strchr(cursor, '\x1e');
        if (rs == NULL) break;
        char *role = rs + 1;
        char *us = strchr(role, '\x1f');
        if (us == NULL) break;
        *us = '\0';
        char *content = us + 1;
        char *next = strchr(content, '\x1e');
        if (next != NULL) *next = '\0';
        msgs[n_msgs].role = role;
        msgs[n_msgs].content = content;
        n_msgs++;
        if (next == NULL) break;
        *next = '\x1e'; /* restore for the next strchr scan */
        cursor = next;
    }
    if (n_msgs == 0) {
        FAIL("no messages were parsed from the packed prompt");
        free(work);
        return NULL;
    }
    /* Re-punch separators consumed by the scan (contents end at 0x1e). */
    for (size_t i = 0; i < n_msgs; i++) {
        char *tail = strchr(msgs[i].content, '\x1e');
        if (tail != NULL) *tail = '\0';
    }

    /*
     * Chat template, Jinja first.
     *
     * llama.cpp has two engines and only one of them actually evaluates the
     * template. llama_chat_apply_template substring-matches against a
     * hard-coded list (src/llama-chat.cpp) and returns -1 for anything not
     * on it — which is any model whose turn format postdates the snapshot.
     * Gemma 4 is one: <|turn>role / <turn|>, where the only Gemma branch
     * there tests for "<start_of_turn>".
     *
     * So ask llama-common to render the GGUF's real template, and keep the
     * old matcher only as a fallback. This fixes every model at once rather
     * than one turn format at a time.
     */
    const char *roles[32];
    const char *bodies[32];
    for (size_t i = 0; i < n_msgs; i++) {
        roles[i] = msgs[i].role;
        bodies[i] = msgs[i].content;
    }

    char render_err[256] = "";
    int32_t need = 0;
    int rendered_len = 0;
    int used_jinja = 0;
    meetily_prompt_span *spans = NULL;
    int n_spans = 0;
    /* Guarded copies of message bodies for the matcher path; see below. */
    char *guarded[32] = { NULL };
    int n_guarded = 0;
    char *prompt = meetily_render_chat(llm->model, roles, bodies, (int) n_msgs,
                                       &rendered_len, &spans, &n_spans,
                                       render_err, sizeof(render_err));
    if (prompt != NULL) {
        need = (int32_t) rendered_len;
        used_jinja = 1;
    } else {
        LOGI("jinja render unavailable (%s); falling back to the matcher",
             render_err[0] != '\0' ? render_err : "no reason given");

        /*
         * The matcher returns one string and cannot say where each message
         * landed in it, so the prompt cannot be tokenised part by part. Break
         * any control-token text inside the messages before rendering
         * instead: "<|im_end|>" in a transcript becomes "<" + U+200B +
         * "|im_end|>", which reads the same and can no longer end the turn.
         */
        n_guarded = meetily_guard_contents(llm->model, bodies, (int) n_msgs, guarded);
        if (n_guarded < 0) {
            FAIL("could not guard the prompt's messages (out of memory)");
            free(work);
            return NULL;
        }
        for (size_t i = 0; i < n_msgs; i++) {
            if (guarded[i] != NULL) msgs[i].content = guarded[i];
        }

        /*
         * Resolve ONCE and keep the choice. The previous version let the
         * ChatML fallback pick a template and then threw it away: the regrow
         * re-rendered with the model's own template, the one that had just
         * failed, so every prompt over 8192 bytes returned NULL.
         */
        const char *tmpl = llama_model_chat_template(llm->model, NULL);
        int32_t buf_len = 8192;
        prompt = (char *) malloc((size_t) buf_len);
        if (prompt == NULL) {
            FAIL("could not allocate the prompt buffer (out of memory)");
            free_all(guarded, n_msgs);
            free(work);
            return NULL;
        }
        if (tmpl == NULL) {
            tmpl = "chatml";
        }
        need = llama_chat_apply_template(tmpl, msgs, n_msgs, true, prompt, buf_len);
        if (need < 0 && strcmp(tmpl, "chatml") != 0) {
            /*
             * Last resort. ChatML is a guess against the model's own stated
             * format — it emits <|im_start|> markers that may be absent from
             * the vocabulary and never emits the model's generation cue. It
             * is still better than refusing outright, which is what an
             * earlier build did: that turned a badly-framed summary into no
             * summary at all, which is the worse of the two.
             */
            LOGE("template unrecognised by the matcher; using chatml — "
                 "framing may be wrong for this model");
            tmpl = "chatml";
            need = llama_chat_apply_template(tmpl, msgs, n_msgs, true, prompt, buf_len);
        }
        if (need >= buf_len) {   /* >=, so prompt[need] always has a slot */
            char *grown = (char *) realloc(prompt, (size_t) need + 1);
            if (grown == NULL) {
                FAIL("could not grow the prompt buffer to %d bytes", need + 1);
                free(prompt);
                free_all(guarded, n_msgs);
                free(work);
                return NULL;
            }
            prompt = grown;
            buf_len = need + 1;
            /* The SAME template. This is the line that discarded the choice. */
            need = llama_chat_apply_template(tmpl, msgs, n_msgs, true, prompt, buf_len);
        }
        /* The matcher has copied every body into the prompt by now. */
        free_all(guarded, n_msgs);
        if (need < 0) {
            FAIL("could not build a prompt for this model (%s)",
                 render_err[0] != '\0' ? render_err : "unsupported chat format");
            free(prompt);
            free(work);
            return NULL;
        }
    }
    prompt[need] = '\0';
    /*
     * Shape only, never content. This logged the last 48 bytes of the prompt
     * while the Gemma template bug was being chased, which for several
     * template families is the tail of the user's meeting — written to
     * logcat, readable by anything with the permission, on every generate.
     * The counts carry the diagnostic value; the words carried none.
     */
    LOGI("prompt: %d bytes, %zu msgs, jinja=%d, spans=%d, guarded=%d",
         need, n_msgs, used_jinja, used_jinja ? n_spans : 1, used_jinja ? 0 : n_guarded);

    /* Tokenize. */
    const struct llama_vocab *vocab = llama_model_get_vocab(llm->model);
    /*
     * add_special adds BOS. A Jinja template normally emits "{{ bos_token }}"
     * itself, and the legacy matcher never does — so ask the rendered text
     * rather than assuming, or the model sees two BOS tokens.
     */
    bool add_special = true;
    if (used_jinja) {
        llama_token bos = llama_vocab_bos(vocab);
        char bos_piece[64];
        int32_t bos_len = (bos >= 0)
                ? llama_token_to_piece(vocab, bos, bos_piece, sizeof(bos_piece), 0, true)
                : 0;
        if (bos_len > 0 && need >= bos_len &&
            strncmp(prompt, bos_piece, (size_t) bos_len) == 0) {
            add_special = false;
        }
    }
    /*
     * Only the template's own text may produce control tokens; see
     * meetily_tokenize_prompt. The matcher's prompt goes in as one template
     * span, its message bodies having been guarded above.
     */
    const meetily_prompt_span whole = { 0, need, 0 };
    char tok_err[256] = "";
    int32_t n_prompt = 0;
    int n_tainted = 0;
    llama_token *tokens = meetily_tokenize_prompt(
            llm->model, prompt, need,
            used_jinja ? spans : &whole, used_jinja ? n_spans : 1,
            add_special, &n_prompt, &n_tainted, tok_err, sizeof(tok_err));
    free(spans);
    free(prompt);
    free(work);
    if (tokens == NULL || n_prompt <= 0) {
        FAIL("tokenizing failed for a %d-byte prompt (%s)", need,
             tok_err[0] != '\0' ? tok_err : "no tokens");
        free(tokens);
        return NULL;
    }
    if (n_tainted > 0) {
        /* A count, never the text: it is the user's meeting. */
        LOGI("prompt: %d message span(s) spelled a control token; "
             "tokenised them as plain text", n_tainted);
    }
    *out_n = n_prompt;
    return tokens;
}

/*
 * Why the last generate() or countTokens() failed, or "" if it did not.
 *
 * Read only after a null/blank return; LocalLlm serialises calls, so the
 * value always belongs to the call that just finished.
 */
JNIEXPORT jstring JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_lastError(JNIEnv *env, jobject thiz) {
    (void) thiz;
    return (*env)->NewStringUTF(env, g_last_error);
}

/*
 * Tokens this prompt costs with the template applied — exactly the number
 * generate() will see.
 *
 * Exposed because the Kotlin side was budgeting from a chars-per-token
 * guess, and a guess that runs optimistic overflows the window silently.
 * Meeting transcripts are the worst case for it: timestamps, speaker
 * labels and proper nouns tokenize far worse than the prose the estimate
 * was calibrated on.
 */
JNIEXPORT jint JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_countTokens(
        JNIEnv *env, jobject thiz, jlong ptr, jstring packed) {
    (void) thiz;
    if (ptr == 0 || packed == NULL) return -1;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    g_last_error[0] = '\0';
    int32_t n = 0;
    llama_token *tokens = tokenize_packed(env, llm, packed, &n);
    if (tokens == NULL) return -1;
    free(tokens);
    return (jint) n;
}

/*
 * Length of buf[0..len) without a trailing, incomplete UTF-8 sequence.
 * Looks back at most three bytes for the last lead byte and cuts it off if
 * fewer bytes follow it than it announces.
 */
static size_t utf8_complete_len(const char *buf, size_t len) {
    size_t i = len;
    size_t back = 0;
    while (i > 0 && back < 4) {
        const unsigned char c = (unsigned char) buf[i - 1];
        if ((c & 0xC0) != 0x80) {
            size_t need;
            if (c < 0x80) need = 1;
            else if ((c & 0xE0) == 0xC0) need = 2;
            else if ((c & 0xF0) == 0xE0) need = 3;
            else if ((c & 0xF8) == 0xF0) need = 4;
            else return len; /* not a lead byte at all: leave it to the decoder */
            return (len - (i - 1) < need) ? i - 1 : len;
        }
        i--;
        back++;
    }
    return len;
}

/*
 * True when, after llama_memory_seq_rm has dropped every position from
 * n_reuse on, the cache still holds everything the tokens decoded from
 * n_reuse onward will attend to, so the prefix can be reused.
 *
 * pos_min and pos_max are llama_memory_seq_pos_min/max of sequence 0. The
 * memory API guarantees every position between them is present (-1 for
 * both when the sequence is empty). For a sliding-window model llama.cpp's
 * iSWA cache reports its sliding-window part here, and its other layers'
 * cache never drops anything (it is n_ctx cells, and prompt plus reply
 * never exceed n_ctx), so the window is the only thing to check:
 *  - pos_max must be n_reuse - 1: the cache holds the prefix up to its end.
 *  - pos_min 0 means the whole prefix is there, which is always the case
 *    for a model without sliding-window attention, and for one with the
 *    full-size cache (swa_full), whose prompts never fill it.
 *  - With the small cache (swa_full false) the oldest cells have been
 *    reused once a prompt outgrew it, and pos_min is above 0. The token at
 *    position p only attends to positions above p - n_swa (also covered
 *    for llama.cpp's chunked and symmetric windows), so the prefix is still
 *    usable while pos_min <= n_reuse - n_swa, one position stricter than
 *    the test llama-server makes before reusing a sliding-window cache.
 *    The cache keeps about its last n_swa + n_ubatch positions. An Ask
 *    follow-up (the previous prompt again, then its answer and the new
 *    question) normally shares them all, since the answer's tokens are in
 *    llm->cached too, and passes however long that answer was. A prompt
 *    that differs earlier (the answer worded or tokenised differently, the
 *    transcript cut elsewhere) passes only while the difference is within
 *    about n_ubatch (512) tokens of the end. Otherwise the tokens before
 *    the window are gone, a partial reuse would decode past a hole, and
 *    this returns false: generateBytes then clears the cache and reads the
 *    whole prompt again. Slower, never wrong.
 */
static bool prefix_still_cached(llama_pos pos_min, llama_pos pos_max,
                                int32_t n_reuse, int32_t n_swa) {
    if (n_reuse <= 0 || pos_min < 0 || pos_max != n_reuse - 1) return false;
    if (pos_min == 0) return true;
    return n_swa > 0 && pos_min <= n_reuse - n_swa;
}

JNIEXPORT jbyteArray JNICALL
Java_com_meetily_mobile_llm_LlamaBridge_generateBytes(
        JNIEnv *env, jobject thiz, jlong ptr, jstring packed, jint max_tokens) {
    (void) thiz;
    if (ptr == 0 || packed == NULL) return NULL;
    local_llm *llm = (local_llm *) (intptr_t) ptr;
    const struct llama_vocab *vocab = llama_model_get_vocab(llm->model);
    g_last_error[0] = '\0';

    int32_t n_prompt = 0;
    llama_token *tokens = tokenize_packed(env, llm, packed, &n_prompt);
    if (tokens == NULL) return NULL;

    /*
     * Clamp so the prompt plus the reply fits the context — dropping from
     * the MIDDLE, never the tail.
     *
     * This used to truncate the tail, which is where the template puts the
     * assistant header: the tokens that turn the prompt from "continue this
     * text" into "now answer". Cutting them off left the model resuming a
     * transcript mid-sentence, and its first sampled token was end-of-turn.
     * That exited the sampling loop before it wrote anything, and an empty
     * string is not an error anywhere in this file, so the failure arrived
     * in the UI as "the model produced no output" with nothing logged.
     *
     * Keeping a head as well as the tail preserves the system instruction,
     * which is the other end that must survive.
     */
    const int32_t n_ctx = (int32_t) llama_n_ctx(llm->ctx);
    const int32_t limit = n_ctx - max_tokens - 8;
    if (limit > 0 && n_prompt > limit) {
        const int32_t head = limit / 4;
        const int32_t tail = limit - head;
        LOGE("prompt %d > limit %d; dropping %d tokens from the middle",
             n_prompt, limit, n_prompt - limit);
        memmove(tokens + head, tokens + (n_prompt - tail),
                sizeof(llama_token) * (size_t) tail);
        n_prompt = limit;
    }

    /*
     * Reuse the KV entries of the longest prefix this prompt shares with the
     * previous one. Capped one short of the whole prompt: the last token has
     * to be decoded again, or there are no logits to sample the reply from.
     *
     * Falls back to a full clear when the cache cannot drop a partial
     * sequence (recurrent and hybrid models refuse, and say so by returning
     * false), and when what is left after the drop is not exactly what the
     * new tokens will attend to: see prefix_still_cached.
     */
    llama_memory_t mem = llama_get_memory(llm->ctx);
    int32_t n_reuse = 0;
    if (llm->cached != NULL) {
        const int32_t n_max = (llm->n_cached < n_prompt ? llm->n_cached : n_prompt) - 1;
        while (n_reuse < n_max && llm->cached[n_reuse] == tokens[n_reuse]) n_reuse++;
    }
    /* Whatever happens below, the old token list no longer describes ctx. */
    forget_cache(llm);
    if (n_reuse > 0 &&
        (!llama_memory_seq_rm(mem, 0, n_reuse, -1) ||
         !prefix_still_cached(llama_memory_seq_pos_min(mem, 0),
                              llama_memory_seq_pos_max(mem, 0),
                              n_reuse, llm->n_swa))) {
        n_reuse = 0;
    }
    if (n_reuse == 0) {
        /* llama_kv_cache_clear is gone (since b10089); this is the memory API. */
        llama_memory_clear(mem, true);
    } else {
        LOGI("reusing %d cached prompt tokens of %d", n_reuse, n_prompt);
    }

    /* Decode the rest of the prompt in n_batch-sized chunks. */
    const int32_t n_batch = (int32_t) llama_n_batch(llm->ctx);
    for (int32_t i = n_reuse; i < n_prompt; i += n_batch) {
        if (g_abort) {
            FAIL(ABORT_MESSAGE);
            free(tokens);
            return NULL;
        }
        int32_t chunk = n_prompt - i < n_batch ? n_prompt - i : n_batch;
        /*
         * llama_batch_get_one and llama_decode are deprecated since
         * llama.cpp v1.1.0 (for llama_batch_ext and llama_process), so these
         * calls, and the same pair in the sampling loop below, warn at
         * compile time. At v1.1.1 llama_decode converts the batch and runs
         * the same decode as llama_process, with the same return codes (2 on
         * abort); moving to the new API is separate work with its own device
         * check.
         */
        struct llama_batch batch = llama_batch_get_one(tokens + i, chunk);
        int32_t rc = llama_decode(llm->ctx, batch);
        if (rc == 2 || (rc != 0 && g_abort)) {
            /* The abort callback fired inside this batch. */
            FAIL(ABORT_MESSAGE);
            free(tokens);
            return NULL;
        }
        if (rc != 0) {
            FAIL("reading the prompt failed at token %d of %d (n_batch=%d, "
                 "n_ctx=%d) — usually not enough memory for this model",
                 i, n_prompt, n_batch, (int) llama_n_ctx(llm->ctx));
            free(tokens);
            return NULL;
        }
    }
    /*
     * The prompt is now fully in the cache, so remember it for the next
     * call, and with it each token of the reply once that has been decoded
     * below. A next prompt that words the reply differently (it is trimmed,
     * and tokenised again as history) stops matching there, and its seq_rm
     * drops that along with anything else past the shared prefix.
     */
    llama_token *with_reply = max_tokens > 0
            ? (llama_token *) realloc(tokens, sizeof(llama_token) *
                                              ((size_t) n_prompt + (size_t) max_tokens))
            : NULL;
    llm->cached = with_reply != NULL ? with_reply : tokens;
    llm->n_cached = n_prompt;

    /* Sample until EOG or budget. */
    size_t out_cap = 4096;
    size_t out_len = 0;
    char *out = (char *) malloc(out_cap);
    if (out == NULL) {
        FAIL("could not allocate the reply buffer (out of memory)");
        return NULL;
    }
    out[0] = '\0';
    char piece[256];

    /* Outside the loop: the empty-reply message below reports it. */
    jint g = 0;
    for (; g < max_tokens; g++) {
        if (g_abort) {
            /*
             * The partial reply is discarded rather than returned. Half a
             * summary saved onto a meeting reads as a finished one, and the
             * caller that asked for the stop is about to requeue the job
             * anyway.
             */
            FAIL(ABORT_MESSAGE);
            free(out);
            return NULL;
        }
        llama_token tok = llama_sampler_sample(llm->smpl, llm->ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) {
            /*
             * Ending the turn as the VERY first token is not the same event
             * as ending it after writing an answer, and only this one is a
             * fault. It is what a model does when handed a prompt framed for
             * a different model: nothing cues it to speak, so it stops.
             */
            if (g == 0) {
                FAIL("the model ended its turn without writing anything "
                     "(prompt was %d tokens)", n_prompt);
            }
            break;
        }
        int32_t plen = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
        if (plen > 0) {
            if (out_len + (size_t) plen + 1 > out_cap) {
                out_cap = (out_len + (size_t) plen + 1) * 2;
                char *grown = (char *) realloc(out, out_cap);
                if (grown == NULL) {
                    FAIL("ran out of memory building the reply after %zu bytes",
                         out_len);
                    free(out);
                    return NULL;
                }
                out = grown;
            }
            memcpy(out + out_len, piece, (size_t) plen);
            out_len += (size_t) plen;
            out[out_len] = '\0';
        }
        /* Deprecated calls, kept on purpose: see the prompt loop above. */
        struct llama_batch batch = llama_batch_get_one(&tok, 1);
        int32_t rc = llama_decode(llm->ctx, batch);
        if (rc == 2 || (rc != 0 && g_abort)) {
            /* Same rule as the check at the top of the loop. */
            FAIL(ABORT_MESSAGE);
            free(out);
            return NULL;
        }
        if (rc != 0) {
            LOGE("decode failed mid-generation");
            /* The cache may hold a half-written step; start clean next time. */
            forget_cache(llm);
            break;
        }
        /* Room for max_tokens of them, and this loop decodes no more. */
        if (with_reply != NULL) llm->cached[llm->n_cached++] = tok;
    }

    /*
     * Drop an incomplete UTF-8 sequence at the very end. Byte-level BPE
     * splits CJK characters and emoji across tokens, so a reply cut off by
     * the token budget or a failed decode can stop between a character's
     * bytes, and the tail would decode as a garbage character.
     */
    out_len = utf8_complete_len(out, out_len);
    out[out_len] = '\0';

    if (out_len == 0 && g_last_error[0] == '\0') {
        FAIL("the model produced %d tokens, none of which were text", g);
    }
    /*
     * Bytes, decoded by Kotlin as standard UTF-8. NewStringUTF wants
     * modified UTF-8, which a 4-byte character (any emoji) never is: it
     * aborts under CheckJNI and is mangled by release ART.
     */
    jbyteArray result = (*env)->NewByteArray(env, (jsize) out_len);
    if (result != NULL && out_len > 0) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize) out_len, (const jbyte *) out);
    }
    free(out);
    return result;
}
