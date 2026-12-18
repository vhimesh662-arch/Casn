#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <cstdio>
#include <string>
#include <vector>

#include "whisper.h"

static std::string fromJString(JNIEnv *env, jstring value) {
    if (value == nullptr) return std::string();
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return std::string();
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

static std::string jsonEscape(const std::string &input) {
    std::string out;
    out.reserve(input.size() + 16);
    for (unsigned char c : input) {
        switch (c) {
            case '"':
                out += "\\\"";
                break;
            case '\\':
                out += "\\\\";
                break;
            case '\n':
                out += "\\n";
                break;
            case '\r':
                out += "\\r";
                break;
            case '\t':
                out += "\\t";
                break;
            default:
                if (c < 0x20) {
                    char buffer[8];
                    std::snprintf(buffer, sizeof(buffer), "\\u%04x", c);
                    out += buffer;
                } else {
                    out += static_cast<char>(c);
                }
                break;
        }
    }
    return out;
}

static std::string trim(const std::string &input) {
    const char *whitespace = " \t\n\r";
    size_t start = input.find_first_not_of(whitespace);
    if (start == std::string::npos) return std::string();
    size_t end = input.find_last_not_of(whitespace);
    return input.substr(start, end - start + 1);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_captionstudio_speech_host_WhisperNative_nativeInit(
    JNIEnv *env,
    jobject /* this */,
    jstring modelPath
) {
    std::string path = fromJString(env, modelPath);
    if (path.empty()) return 0;
    whisper_context_params contextParams = whisper_context_default_params();
    contextParams.use_gpu = false;
    whisper_context *context = whisper_init_from_file_with_params(path.c_str(), contextParams);
    return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT void JNICALL
Java_com_captionstudio_speech_host_WhisperNative_nativeFree(
    JNIEnv * /* env */,
    jobject /* this */,
    jlong contextPtr
) {
    if (contextPtr == 0) return;
    auto *context = reinterpret_cast<whisper_context *>(contextPtr);
    whisper_free(context);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_captionstudio_speech_host_WhisperNative_nativeTranscribe(
    JNIEnv *env,
    jobject /* this */,
    jlong contextPtr,
    jfloatArray samplesArray,
    jstring languageTag
) {
    if (contextPtr == 0 || samplesArray == nullptr) return nullptr;
    jsize sampleCount = env->GetArrayLength(samplesArray);
    if (sampleCount <= 0) return nullptr;

    auto *context = reinterpret_cast<whisper_context *>(contextPtr);
    std::vector<float> samples(static_cast<size_t>(sampleCount));
    env->GetFloatArrayRegion(samplesArray, 0, sampleCount, samples.data());

    std::string language = fromJString(env, languageTag);
    if (language.empty()) language = "en";

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    long cpuCount = sysconf(_SC_NPROCESSORS_ONLN);
    if (cpuCount < 1) cpuCount = 1;
    if (cpuCount > 4) cpuCount = 4;
    params.n_threads = static_cast<int>(cpuCount);
    params.translate = false;
    params.no_context = true;
    params.single_segment = false;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.language = language.c_str();

    int result = whisper_full(
        context,
        params,
        samples.data(),
        static_cast<int>(samples.size())
    );
    if (result != 0) return nullptr;

    int segmentCount = whisper_full_n_segments(context);
    std::string json = "[";
    bool first = true;
    for (int i = 0; i < segmentCount; ++i) {
        const char *rawText = whisper_full_get_segment_text(context, i);
        if (rawText == nullptr) continue;
        std::string text = trim(std::string(rawText));
        if (text.empty()) continue;

        int64_t startMs = whisper_full_get_segment_t0(context, i) * 10;
        int64_t endMs = whisper_full_get_segment_t1(context, i) * 10;
        if (startMs < 0) startMs = 0;
        if (endMs <= startMs) endMs = startMs + 100;

        if (!first) json += ",";
        first = false;
        json += "{\"t\":\"";
        json += jsonEscape(text);
        json += "\",\"s\":";
        json += std::to_string(startMs);
        json += ",\"e\":";
        json += std::to_string(endMs);
        json += "}";
    }
    json += "]";
    return env->NewStringUTF(json.c_str());
}
