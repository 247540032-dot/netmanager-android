#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <mutex>
#include <cstring>
#include <algorithm>
#include <atomic>

#include "llama.h"

#define LOG_TAG "NetManagerAI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
    std::mutex g_mutex;
    llama_model* g_model = nullptr;
    llama_context* g_ctx = nullptr;
    const llama_vocab* g_vocab = nullptr;
    bool g_backend_initialized = false;
    std::atomic<bool> g_stop_requested{false};

    void free_locked() {
        if (g_ctx != nullptr) {
            llama_free(g_ctx);
            g_ctx = nullptr;
        }
        if (g_model != nullptr) {
            llama_model_free(g_model);
            g_model = nullptr;
        }
        g_vocab = nullptr;
    }

    std::string jstring_to_std(JNIEnv* env, jstring jstr) {
        if (jstr == nullptr) return "";
        const char* chars = env->GetStringUTFChars(jstr, nullptr);
        if (chars == nullptr) return "";
        std::string out(chars);
        env->ReleaseStringUTFChars(jstr, chars);
        return out;
    }

    std::string token_to_piece(const llama_vocab* vocab, llama_token token) {
        char buf[256];
        int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, false);
        if (n < 0) {
            std::vector<char> large_buf(-n);
            n = llama_token_to_piece(vocab, token, large_buf.data(), large_buf.size(), 0, false);
            if (n < 0) return "";
            return std::string(large_buf.data(), n);
        }
        return std::string(buf, n);
    }

    void trim_stop_strings(std::string& text) {
        const char* stops[] = {
            "<|im_end|>",
            "<|endoftext|>",
            "<|im_start|>",
            "</s>",
            "\nKullanıcı:",
            "\nUser:"
        };
        for (const char* s : stops) {
            size_t pos = text.find(s);
            if (pos != std::string::npos) {
                text.erase(pos);
            }
        }
        while (!text.empty() && (text.back() == '\n' || text.back() == '\r' || text.back() == ' ')) {
            text.pop_back();
        }
    }

    bool has_stop_string(const std::string& text) {
        const char* stops[] = {
            "<|im_end|>",
            "<|endoftext|>",
            "<|im_start|>",
            "</s>",
            "\nKullanıcı:",
            "\nUser:"
        };
        for (const char* s : stops) {
            if (text.find(s) != std::string::npos) {
                return true;
            }
        }
        return false;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeLoadModel(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelPathJ,
    jint nThreads,
    jint nCtx
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const std::string modelPath = jstring_to_std(env, modelPathJ);
    if (modelPath.empty()) {
        LOGE("Model yolu bos.");
        return JNI_FALSE;
    }

    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }

    free_locked();

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (g_model == nullptr) {
        LOGE("Model yuklenemedi: %s", modelPath.c_str());
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);

    llama_context_params cparams = llama_context_default_params();
    // Apple tarzı hızlı tepki: varsayılan 512 ctx ve 4 performans thread'i
    cparams.n_ctx = nCtx >= 256 ? static_cast<uint32_t>(nCtx) : 512;
    cparams.n_batch = 512;
    const int safeThreads = std::max(1, std::min(static_cast<int>(nThreads), 6));
    cparams.n_threads = safeThreads;
    cparams.n_threads_batch = safeThreads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (g_ctx == nullptr) {
        LOGE("Llama context olusturulamadi.");
        free_locked();
        return JNI_FALSE;
    }

    LOGI("Model yuklendi: %s (threads=%d, ctx=%d)", modelPath.c_str(), safeThreads, cparams.n_ctx);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeIsLoaded(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_model != nullptr && g_ctx != nullptr && g_vocab != nullptr) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeStop(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    g_stop_requested.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeUnload(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    free_locked();
    LOGI("Model bellekten temizlendi.");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeGenerateStream(
    JNIEnv* env,
    jobject /* thiz */,
    jstring promptJ,
    jint maxTokens,
    jfloat temperature,
    jobject callbackObj
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_requested.store(false);

    if (g_model == nullptr || g_ctx == nullptr || g_vocab == nullptr) {
        return env->NewStringUTF("HATA: Model yuklu degil.");
    }

    const std::string prompt = jstring_to_std(env, promptJ);
    if (prompt.empty()) {
        return env->NewStringUTF("");
    }

    jmethodID onTokenMethod = nullptr;
    if (callbackObj != nullptr) {
        jclass cbClass = env->GetObjectClass(callbackObj);
        onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(cbClass);
    }

    // Her yeni tur öncesi KV cache temizliği (sızıntı ve tekrarı önler)
    llama_memory_clear(llama_get_memory(g_ctx), true);

    const int32_t maxPromptTokens = static_cast<int32_t>(prompt.size()) + 128;
    std::vector<llama_token> promptTokens(maxPromptTokens);
    const int32_t nPrompt = llama_tokenize(
        g_vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        promptTokens.data(),
        static_cast<int32_t>(promptTokens.size()),
        true,
        true
    );

    if (nPrompt < 0) {
        LOGE("Tokenize basarisiz: %d", nPrompt);
        return env->NewStringUTF("HATA: Prompt islenemedi.");
    }
    promptTokens.resize(nPrompt);

    const uint32_t nCtx = llama_n_ctx(g_ctx);
    if (static_cast<uint32_t>(nPrompt) >= nCtx - 16) {
        return env->NewStringUTF("HATA: Prompt baglam sinirini asti.");
    }

    llama_batch batch = llama_batch_get_one(promptTokens.data(), nPrompt);
    if (llama_decode(g_ctx, batch) != 0) {
        LOGE("llama_decode (prompt) basarisiz.");
        return env->NewStringUTF("HATA: Model cikarimi basarisiz.");
    }

    // Güvenli ve hızlı sampler zinciri (tüm llama.cpp sürümleriyle uyumlu)
    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    const float safeTemp = std::max(0.0f, std::min(static_cast<float>(temperature), 1.5f));
    if (safeTemp <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(safeTemp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string output;
    std::string sentText;
    const int limitTokens = std::max(16, std::min(static_cast<int>(maxTokens), 256));
    int nGenerated = 0;

    while (nGenerated < limitTokens && !g_stop_requested.load()) {
        const llama_token nextToken = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, nextToken)) {
            break;
        }

        const std::string piece = token_to_piece(g_vocab, nextToken);
        output += piece;
        nGenerated++;

        if (has_stop_string(output)) {
            break;
        }

        // Canlı akış (streaming): Yeni metni anlık Kotlin callback'ine gönder
        if (onTokenMethod != nullptr && output.size() > sentText.size()) {
            const std::string delta = output.substr(sentText.size());
            sentText = output;
            jstring jDelta = env->NewStringUTF(delta.c_str());
            if (jDelta != nullptr) {
                env->CallVoidMethod(callbackObj, onTokenMethod, jDelta);
                env->DeleteLocalRef(jDelta);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    break;
                }
            }
        }

        llama_token single = nextToken;
        batch = llama_batch_get_one(&single, 1);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("llama_decode (token) durdu.");
            break;
        }
    }

    llama_sampler_free(smpl);
    trim_stop_strings(output);
    return env->NewStringUTF(output.c_str());
}

// Geriye dönük uyumluluk için tek seferde yanıt döndüren sarmalayıcı
extern "C" JNIEXPORT jstring JNICALL
Java_com_example_networkmanager_core_LocalAiEngine_nativeGenerate(
    JNIEnv* env,
    jobject thiz,
    jstring promptJ,
    jint maxTokens,
    jfloat temperature
) {
    return Java_com_example_networkmanager_core_LocalAiEngine_nativeGenerateStream(
        env, thiz, promptJ, maxTokens, temperature, nullptr
    );
}
