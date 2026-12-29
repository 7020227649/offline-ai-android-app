#include <jni.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <random>
#include <string>
#include <vector>
#include <android/log.h>
#include "llama.h"

#define TAG "OfflineAiJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
std::atomic<bool> g_stop_requested{false};
bool g_backend_initialized = false;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
int32_t g_n_ctx = 0;
int32_t g_n_batch = 512;
std::vector<llama_token> g_cached_tokens;

constexpr const char* kStopMarkers[] = {
    "<|im_end|>",
    "<|endoftext|>",
    "<|eot_id|>",
    "<end_of_turn>",
    "<|end_of_turn|>",
    "<|end|>",
    "<｜end▁of▁sentence｜>",
    "</s>"
};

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
    g_cached_tokens.clear();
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

std::string jstring_to_std(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* raw = env->GetStringUTFChars(jstr, nullptr);
    if (!raw) return {};
    std::string out(raw);
    env->ReleaseStringUTFChars(jstr, raw);
    return out;
}

size_t valid_utf8_prefix_len(const std::string& s) {
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        size_t seq_len = 0;
        if (c < 0x80) {
            seq_len = 1;
        } else if ((c & 0xE0) == 0xC0) {
            seq_len = 2;
        } else if ((c & 0xF0) == 0xE0) {
            seq_len = 3;
        } else if ((c & 0xF8) == 0xF0) {
            seq_len = 4;
        } else {
            seq_len = 1;
        }
        if (i + seq_len > n) {
            break;
        }
        i += seq_len;
    }
    return i;
}

size_t stop_marker_prefix_len(const std::string& s) {
    size_t best = 0;
    for (const char* marker : kStopMarkers) {
        const size_t mlen = std::strlen(marker);
        const size_t max_check = std::min(s.size(), mlen - 1);
        for (size_t len = max_check; len > best; --len) {
            if (s.compare(s.size() - len, len, marker, len) == 0) {
                best = len;
                break;
            }
        }
    }
    return best;
}

size_t find_stop_marker(const std::string& s) {
    size_t earliest = std::string::npos;
    for (const char* marker : kStopMarkers) {
        size_t pos = s.find(marker);
        if (pos != std::string::npos && (earliest == std::string::npos || pos < earliest)) {
            earliest = pos;
        }
    }
    return earliest;
}

bool emit_bytes(JNIEnv* env, jobject callback, jmethodID on_token_method, const std::string& chunk) {
    if (chunk.empty() || !callback || !on_token_method) return true;
    jbyteArray arr = string_to_byte_array(env, chunk);
    if (!arr) return false;
    env->CallVoidMethod(callback, on_token_method, arr);
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }
    return true;
}

std::string format_chat_history(
    const std::string& system_prompt,
    const std::vector<std::string>& roles,
    const std::vector<std::string>& contents
) {
    std::vector<llama_chat_message> msgs;
    msgs.reserve(roles.size() + 1);
    if (!system_prompt.empty()) {
        msgs.push_back({ "system", system_prompt.c_str() });
    }
    for (size_t i = 0; i < roles.size(); ++i) {
        msgs.push_back({ roles[i].c_str(), contents[i].c_str() });
    }

    const char* tmpl = g_model ? llama_model_chat_template(g_model, nullptr) : nullptr;
    if (tmpl && tmpl[0] != '\0') {
        int32_t needed = llama_chat_apply_template(
            tmpl, msgs.data(), msgs.size(), true, nullptr, 0
        );
        if (needed > 0) {
            std::vector<char> buf(static_cast<size_t>(needed) + 1, '\0');
            int32_t written = llama_chat_apply_template(
                tmpl, msgs.data(), msgs.size(), true, buf.data(), static_cast<int32_t>(buf.size())
            );
            if (written > 0) {
                return std::string(buf.data(), static_cast<size_t>(std::min(written, needed)));
            }
        }
    }

    // ChatML fallback (used by SmolLM2-Instruct and Qwen2.5-Instruct)
    std::string out;
    for (const auto& msg : msgs) {
        out += "<|im_start|>";
        out += msg.role;
        out += "\n";
        out += msg.content;
        out += "<|im_end|>\n";
    }
    out += "<|im_start|>assistant\n";
    return out;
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
    const std::string path = jstring_to_std(env, path_str);
    if (path.empty()) return JNI_FALSE;

    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_requested.store(false);
    free_model_locked();

    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }

    llama_model_params mparams = llama_model_default_params();
    // Memory-map weights so Android 10 devices with low RAM don't duplicate the GGUF in heap.
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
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
    const int32_t safe_batch = std::min<int32_t>(256, safe_ctx);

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

extern "C" JNIEXPORT void JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeStop(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    g_stop_requested.store(true);
}

// Returns nullptr on success (or clean user stop); returns UTF-8 error bytes on failure.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeGenerateStream(
    JNIEnv* env,
    jobject /* thiz */,
    jstring system_prompt_str,
    jobjectArray roles_arr,
    jobjectArray contents_arr,
    jfloat temperature,
    jint max_tokens,
    jobject callback
) {
    if (!roles_arr || !contents_arr || !callback) {
        return string_to_byte_array(env, "Invalid generation arguments.");
    }

    const jsize count = env->GetArrayLength(roles_arr);
    if (count <= 0 || count != env->GetArrayLength(contents_arr)) {
        return string_to_byte_array(env, "Conversation history is empty or mismatched.");
    }

    const std::string system_prompt = jstring_to_std(env, system_prompt_str);

    std::vector<std::string> roles;
    std::vector<std::string> contents;
    roles.reserve(static_cast<size_t>(count));
    contents.reserve(static_cast<size_t>(count));

    for (jsize i = 0; i < count; ++i) {
        auto jrole = static_cast<jstring>(env->GetObjectArrayElement(roles_arr, i));
        auto jcontent = static_cast<jstring>(env->GetObjectArrayElement(contents_arr, i));
        roles.push_back(jstring_to_std(env, jrole));
        contents.push_back(jstring_to_std(env, jcontent));
        if (jrole) env->DeleteLocalRef(jrole);
        if (jcontent) env->DeleteLocalRef(jcontent);
    }

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token_method = cb_class ? env->GetMethodID(cb_class, "onTokenBytes", "([B)V") : nullptr;
    if (cb_class) env->DeleteLocalRef(cb_class);
    if (!on_token_method) {
        return string_to_byte_array(env, "Missing token callback method.");
    }

    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_requested.store(false);

    if (!g_ctx || !g_model || !g_vocab || g_n_ctx <= 0) {
        return string_to_byte_array(env, "Model is not loaded.");
    }

    const int32_t safe_max_tokens = std::max<int32_t>(1, std::min<int32_t>(max_tokens, g_n_ctx / 2));
    const int32_t max_prompt_tokens = std::max<int32_t>(1, g_n_ctx - safe_max_tokens - 1);
    const float safe_temp = std::max(0.0f, std::min(2.0f, static_cast<float>(temperature)));

    // Drop oldest turns if the full multi-turn prompt exceeds context budget.
    std::string prompt;
    std::vector<llama_token> tokens;
    size_t start_idx = 0;
    while (true) {
        std::vector<std::string> sub_roles(roles.begin() + static_cast<ptrdiff_t>(start_idx), roles.end());
        std::vector<std::string> sub_contents(contents.begin() + static_cast<ptrdiff_t>(start_idx), contents.end());
        prompt = format_chat_history(system_prompt, sub_roles, sub_contents);

        tokens.assign(prompt.size() + 32, 0);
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
        if (n_tokens <= max_prompt_tokens) {
            tokens.resize(static_cast<size_t>(n_tokens));
            break;
        }
        if (start_idx + 1 < roles.size()) {
            start_idx = (start_idx + 2 < roles.size()) ? (start_idx + 2) : (roles.size() - 1);
            continue;
        }
        const size_t keep = static_cast<size_t>(max_prompt_tokens);
        tokens.erase(tokens.begin(), tokens.begin() + static_cast<ptrdiff_t>(n_tokens - static_cast<int32_t>(keep)));
        tokens.resize(keep);
        break;
    }

    const int32_t total_prompt = static_cast<int32_t>(tokens.size());
    int32_t common_prefix = 0;
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        const size_t max_match = std::min(g_cached_tokens.size(), tokens.size());
        size_t match = 0;
        while (match < max_match && g_cached_tokens[match] == tokens[match]) {
            ++match;
        }
        // Always leave at least 1 prompt token to decode so logits are fresh for sampling.
        if (match >= static_cast<size_t>(total_prompt) && total_prompt > 0) {
            match = static_cast<size_t>(total_prompt - 1);
        }
        if (match > 0) {
            if (llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(match), -1)) {
                common_prefix = static_cast<int32_t>(match);
                g_cached_tokens.resize(match);
                LOGI("KV-cache hit: reused %d/%d prompt tokens", common_prefix, total_prompt);
            } else {
                llama_memory_clear(mem, true);
                g_cached_tokens.clear();
                common_prefix = 0;
            }
        } else {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
        }
    }

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
    for (int32_t offset = common_prefix; offset < total_prompt; offset += g_n_batch) {
        if (g_stop_requested.load()) {
            return nullptr;
        }
        int32_t chunk = std::min<int32_t>(g_n_batch, total_prompt - offset);
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            g_cached_tokens.clear();
            if (mem) llama_memory_clear(mem, true);
            return string_to_byte_array(env, "Error during prompt evaluation.");
        }
        g_cached_tokens.insert(g_cached_tokens.end(), tokens.begin() + offset, tokens.begin() + offset + chunk);
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (safe_temp <= 0.05f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), 64, 1.12f, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        const auto now_ns = std::chrono::steady_clock::now().time_since_epoch().count();
        const uint32_t seed = static_cast<uint32_t>(std::random_device{}() ^ static_cast<uint32_t>(now_ns));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), 64, 1.12f, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(safe_temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(seed));
    }

    std::string pending;
    char buf[256];
    for (int32_t i = 0; i < safe_max_tokens; ++i) {
        if (g_stop_requested.load()) {
            break;
        }

        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, tok)) {
            break;
        }

        int32_t n = llama_token_to_piece(g_vocab, tok, buf, static_cast<int32_t>(sizeof(buf)), 0, true);
        if (n > 0) {
            pending.append(buf, static_cast<size_t>(n));

            size_t stop_pos = find_stop_marker(pending);
            if (stop_pos != std::string::npos) {
                std::string tail = pending.substr(0, stop_pos);
                if (!tail.empty()) {
                    emit_bytes(env, callback, on_token_method, tail);
                }
                pending.clear();
                break;
            }

            size_t hold_for_marker = stop_marker_prefix_len(pending);
            size_t safe_len = valid_utf8_prefix_len(pending);
            size_t emit_len = (safe_len > hold_for_marker) ? (safe_len - hold_for_marker) : 0;
            if (emit_len > 0) {
                if (!emit_bytes(env, callback, on_token_method, pending.substr(0, emit_len))) {
                    break;
                }
                pending.erase(0, emit_len);
            }
        }

        llama_batch batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("llama_decode failed during generation at token %d", i);
            g_cached_tokens.clear();
            break;
        }
        g_cached_tokens.push_back(tok);
    }
#pragma clang diagnostic pop

    if (!pending.empty() && !g_stop_requested.load()) {
        size_t stop_pos = find_stop_marker(pending);
        if (stop_pos != std::string::npos) {
            pending.resize(stop_pos);
        }
        if (!pending.empty()) {
            emit_bytes(env, callback, on_token_method, pending);
        }
    }

    llama_sampler_free(smpl);
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_web4cause_offlineai_LocalModelEngine_nativeRelease(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();
}
