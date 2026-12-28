#include <jni.h>
#include <algorithm>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include <android/log.h>
#include "llama.h"

#define TAG "OfflineAiJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
bool g_backend_initialized = false;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
int32_t g_n_ctx = 0;
int32_t g_n_batch = 512;

void free_model_locked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
    g_n_ctx = 0;
}

jbyteArray string_to_byte_array(JNIEnv* env, const std::string& text) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(text.size()));
    if (!arr) return nullptr;
    if (!text.empty()) {
        env->SetByteArrayRegion(
            arr,
            0,
            static_cast<jsize>(text.size()),
            reinterpret_cast<const jbyte*>(text.data())
        );
    }
    return arr;
}

std::string format_chat_prompt(const std::string& user_message) {
    static constexpr const char* kSystemPrompt =
        "You are Offline Ai, a helpful, concise assistant by web4cause.com.";

    llama_chat_message msgs[2] = {
        { "system", kSystemPrompt },
        { "user", user_message.c_str() }
    };

    const char* tmpl = g_model ? llama_model_chat_template(g_model, nullptr) : nullptr;
    if (tmpl && tmpl[0] != '\0') {
        int32_t needed = llama_chat_apply_template(tmpl, msgs, 2, true, nullptr, 0);
        if (needed > 0) {
            std::vector<char> buf(static_cast<size_t>(needed) + 1, '\0');
            int32_t written = llama_chat_apply_template(
                tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size())
            );
            if (written > 0) {
                return std::string(buf.data(), static_cast<size_t>(std::min(written, needed)));
            }
        }
    }

    // ChatML fallback (used by SmolLM2-Instruct and Qwen2.5-Instruct)
    std::string out;
    out += "<|im_start|>system\n";
    out += kSystemPrompt;
    out += "<|im_end|>\n<|im_start|>user\n";
    out += user_message;
    out += "<|im_end|>\n<|im_start|>assistant\n";
    return out;
}

void strip_trailing_stop_markers(std::string& s) {
    const char* markers[] = { "<|im_end|>", "<|endoftext|>", "</s>" };
    for (const char* marker : markers) {
        size_t pos = s.find(marker);
        if (pos != std::string::npos) {
            s.resize(pos);
        }
    }
    while (!s.empty() && (s.back() == ' ' || s.back() == '\n' || s.back() == '\r' || s.back() == '\t')) {
        s.pop_back();
    }
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeLoadModel(
    JNIEnv* env,
    jobject /* thiz */,
    jstring path_str,
    jint n_threads,
    jint n_ctx
) {
    if (!path_str) return JNI_FALSE;
    const char* raw_path = env->GetStringUTFChars(path_str, nullptr);
    if (!raw_path) return JNI_FALSE;
    std::string path(raw_path);
    env->ReleaseStringUTFChars(path_str, raw_path);

    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();

    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (!g_model) {
        LOGE("Failed to load model from %s", path.c_str());
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    if (!g_vocab) {
        LOGE("Failed to get model vocabulary");
        free_model_locked();
        return JNI_FALSE;
    }

    const int32_t train_ctx = llama_model_n_ctx_train(g_model);
    int32_t safe_ctx = std::max<int32_t>(512, n_ctx);
    if (train_ctx > 0 && safe_ctx > train_ctx) {
        safe_ctx = train_ctx;
    }
    const int32_t safe_threads = std::max<int32_t>(1, n_threads);
    const int32_t safe_batch = std::min<int32_t>(512, safe_ctx);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(safe_ctx);
    cparams.n_batch = static_cast<uint32_t>(safe_batch);
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to create llama context");
        free_model_locked();
        return JNI_FALSE;
    }

    g_n_ctx = safe_ctx;
    g_n_batch = safe_batch;

    LOGI("Model loaded successfully (ctx=%d, batch=%d, threads=%d)", g_n_ctx, g_n_batch, safe_threads);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeGenerateBytes(
    JNIEnv* env,
    jobject /* thiz */,
    jstring prompt_str,
    jint max_tokens
) {
    if (!prompt_str) {
        return string_to_byte_array(env, "Empty prompt.");
    }
    const char* raw_prompt = env->GetStringUTFChars(prompt_str, nullptr);
    std::string user_prompt(raw_prompt ? raw_prompt : "");
    env->ReleaseStringUTFChars(prompt_str, raw_prompt);

    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_ctx || !g_model || !g_vocab || g_n_ctx <= 0) {
        return string_to_byte_array(env, "Model is not loaded.");
    }

    const int32_t safe_max_tokens = std::max<int32_t>(1, std::min<int32_t>(max_tokens, g_n_ctx / 2));
    const std::string prompt = format_chat_prompt(user_prompt);

    // Clear KV cache so multi-turn calls never collide or overflow n_ctx.
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        llama_memory_clear(mem, true);
    }

    std::vector<llama_token> tokens(prompt.size() + 32);
    int32_t n_tokens = llama_tokenize(
        g_vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        true,
        true
    );
    if (n_tokens < 0) {
        if (n_tokens == INT32_MIN) {
            return string_to_byte_array(env, "Prompt is too long to tokenize.");
        }
        tokens.resize(static_cast<size_t>(-n_tokens));
        n_tokens = llama_tokenize(
            g_vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            true,
            true
        );
    }
    if (n_tokens <= 0) {
        return string_to_byte_array(env, "Failed to tokenize prompt.");
    }

    // Reserve room for generated tokens so decoding cannot overflow n_ctx.
    const int32_t max_prompt_tokens = std::max<int32_t>(1, g_n_ctx - safe_max_tokens - 1);
    if (n_tokens > max_prompt_tokens) {
        n_tokens = max_prompt_tokens;
    }
    tokens.resize(static_cast<size_t>(n_tokens));

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
    // Feed prompt in chunks <= g_n_batch so long prompts never fail llama_decode.
    for (int32_t offset = 0; offset < n_tokens; offset += g_n_batch) {
        int32_t chunk = std::min<int32_t>(g_n_batch, n_tokens - offset);
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            return string_to_byte_array(env, "Error during prompt evaluation.");
        }
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string result;
    char buf[256];
    for (int32_t i = 0; i < safe_max_tokens; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, tok)) break;

        int32_t n = llama_token_to_piece(g_vocab, tok, buf, static_cast<int32_t>(sizeof(buf)), 0, true);
        if (n > 0) {
            result.append(buf, static_cast<size_t>(n));
            if (result.find("<|im_end|>") != std::string::npos ||
                result.find("<|endoftext|>") != std::string::npos) {
                break;
            }
        }

        llama_batch batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
    }
#pragma clang diagnostic pop

    llama_sampler_free(smpl);
    strip_trailing_stop_markers(result);

    if (result.empty()) {
        result = "(No response generated. Try rephrasing your prompt.)";
    }
    // Return raw UTF-8 bytes so invalid partial UTF-8 cannot abort ART via NewStringUTF.
    return string_to_byte_array(env, result);
}

extern "C" JNIEXPORT void JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeRelease(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();
}
