#include <jni.h>
#include <mutex>
#include <string>
#include <thread>
#include "whisper.h"

namespace {
std::mutex g_mutex;
whisper_context* g_ctx = nullptr;
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_me_ailinux_workspace_NovaWhisper_init(JNIEnv* env, jclass, jstring model_path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx != nullptr) return JNI_TRUE;
    const char* path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return JNI_FALSE;
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    g_ctx = whisper_init_from_file_with_params(path, params);
    env->ReleaseStringUTFChars(model_path, path);
    return g_ctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_me_ailinux_workspace_NovaWhisper_transcribe(JNIEnv* env, jclass,
                                                 jfloatArray pcm, jstring prompt) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx == nullptr || pcm == nullptr) return nullptr;
    const jsize count = env->GetArrayLength(pcm);
    jfloat* samples = env->GetFloatArrayElements(pcm, nullptr);
    const char* prompt_chars = prompt != nullptr
            ? env->GetStringUTFChars(prompt, nullptr) : nullptr;

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const unsigned cores = std::thread::hardware_concurrency();
    params.n_threads = cores == 0 ? 4 : (cores > 4 ? 4 : static_cast<int>(cores));
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.language = "de";
    params.detect_language = false;
    params.initial_prompt = prompt_chars;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.temperature = 0.0f;

    const int rc = whisper_full(g_ctx, params, samples, count);
    if (prompt_chars != nullptr) env->ReleaseStringUTFChars(prompt, prompt_chars);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (rc != 0) return nullptr;

    std::string text;
    const int segments = whisper_full_n_segments(g_ctx);
    for (int i = 0; i < segments; ++i) {
        const char* segment = whisper_full_get_segment_text(g_ctx, i);
        if (segment != nullptr) text += segment;
    }
    return env->NewStringUTF(text.c_str());
}
