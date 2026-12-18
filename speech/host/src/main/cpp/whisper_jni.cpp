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

struct WordPiece {
    std::string text;
    int64_t startCs = 0;
    int64_t endCs = 0;
    float probSum = 0.0f;
    int probCount = 0;

    void add(const std::string &fragment, int64_t t0, int64_t t1, float p) {
        if (text.empty()) {
            startCs = t0;
            endCs = t1;
        } else {
            if (t0 > 0 && (startCs <= 0 || t0 < startCs)) startCs = t0;
            if (t1 > endCs) endCs = t1;
        }
        text += fragment;
        if (p > 0.0f) {
            probSum += p;
            probCount += 1;
        }
    }

    float confidence() const {
        if (probCount <= 0) return 0.65f;
        float value = probSum / static_cast<float>(probCount);
        if (value < 0.0f) value = 0.0f;
        if (value > 1.0f) value = 1.0f;
        return value;
    }
};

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
    params.token_timestamps = true;
    params.language = language.c_str();

    int result = whisper_full(
        context,
        params,
        samples.data(),
        static_cast<int>(samples.size())
    );
    if (result != 0) return nullptr;

    const whisper_token eot = whisper_token_eot(context);

    int segmentCount = whisper_full_n_segments(context);
    std::string json = "[";
    bool firstSegment = true;
    for (int i = 0; i < segmentCount; ++i) {
        const char *rawText = whisper_full_get_segment_text(context, i);
        std::string text = rawText != nullptr ? trim(std::string(rawText)) : std::string();

        int64_t segStartCs = whisper_full_get_segment_t0(context, i);
        int64_t segEndCs = whisper_full_get_segment_t1(context, i);
        if (segStartCs < 0) segStartCs = 0;
        if (segEndCs <= segStartCs) segEndCs = segStartCs + 10;

        std::vector<WordPiece> words;
        int tokenCount = whisper_full_n_tokens(context, i);
        WordPiece current;
        auto flushCurrent = [&]() {
            if (current.text.empty()) return;
            if (current.startCs <= 0 && current.endCs <= 0) {
                current.startCs = segStartCs;
                current.endCs = segEndCs;
            }
            // Keep token timestamps inside the segment boundaries.
            current.startCs = std::max(segStartCs, std::min(current.startCs, segEndCs));
            current.endCs = std::max(current.startCs, std::min(current.endCs, segEndCs));
            words.push_back(current);
            current = WordPiece();
        };

        for (int t = 0; t < tokenCount; ++t) {
            whisper_token id = whisper_full_get_token_id(context, i, t);
            if (id < 0 || id >= eot) continue;
            const char *piecePtr = whisper_full_get_token_text(context, i, t);
            if (piecePtr == nullptr) piecePtr = whisper_token_to_str(context, id);
            if (piecePtr == nullptr) continue;
            std::string piece(piecePtr);
            if (piece.empty()) continue;

            whisper_token_data tokenData = whisper_full_get_token_data(context, i, t);
            int64_t t0 = tokenData.t0;
            int64_t t1 = tokenData.t1;
            if (t0 <= 0 && t1 <= 0) {
                t0 = segStartCs;
                t1 = segStartCs;
            }
            if (t1 < t0) t1 = t0;
            float p = tokenData.p;
            if (p < 0.0f) p = 0.0f;

            std::string fragment;
            bool sawWhitespace = false;
            for (char rawChar : piece) {
                unsigned char c = static_cast<unsigned char>(rawChar);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    if (!fragment.empty() || !current.text.empty()) {
                        sawWhitespace = true;
                    }
                    if (!current.text.empty() || !fragment.empty()) {
                        if (!fragment.empty()) {
                            current.add(fragment, t0, t1, p);
                            fragment.clear();
                        }
                        flushCurrent();
                    }
                    continue;
                }
                if (sawWhitespace && current.text.empty() && fragment.empty()) {
                    sawWhitespace = false;
                }
                fragment.push_back(rawChar);
            }
            if (!fragment.empty()) {
                if (sawWhitespace && !current.text.empty()) flushCurrent();
                current.add(fragment, t0, t1, p);
            } else if (sawWhitespace && !current.text.empty()) {
                flushCurrent();
            }
        }
        flushCurrent();

        if (text.empty() && words.empty()) continue;

        int64_t startMs = segStartCs * 10;
        int64_t endMs = segEndCs * 10;
        if (startMs < 0) startMs = 0;
        if (endMs <= startMs) endMs = startMs + 100;

        if (words.empty() && !text.empty()) {
            // Fall back to spreading the segment text over its time span.
            std::string token;
            std::vector<std::string> tokens;
            for (char c : text) {
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    if (!token.empty()) {
                        tokens.push_back(token);
                        token.clear();
                    }
                } else {
                    token.push_back(c);
                }
            }
            if (!token.empty()) tokens.push_back(token);
            size_t count = tokens.size();
            if (count > 0) {
                int64_t perWord = std::max<int64_t>(1, (endMs - startMs) / static_cast<int64_t>(count));
                int64_t cursor = startMs;
                for (size_t w = 0; w < count; ++w) {
                    WordPiece piece;
                    piece.text = tokens[w];
                    piece.startCs = cursor / 10;
                    int64_t wordEnd = (w + 1 == count) ? endMs : cursor + perWord;
                    piece.endCs = std::max(piece.startCs, wordEnd / 10);
                    piece.probSum = 0.65f;
                    piece.probCount = 1;
                    words.push_back(piece);
                    cursor = wordEnd;
                }
            }
        }

        if (!firstSegment) json += ",";
        firstSegment = false;
        json += "{\"t\":\"";
        json += jsonEscape(text);
        json += "\",\"s\":";
        json += std::to_string(startMs);
        json += ",\"e\":";
        json += std::to_string(endMs);
        json += ",\"words\":[";
        bool firstWord = true;
        for (const WordPiece &word : words) {
            if (word.text.empty()) continue;
            if (!firstWord) json += ",";
            firstWord = false;
            int64_t wordStartMs = std::max<int64_t>(0, word.startCs * 10);
            int64_t wordEndMs = std::max(wordStartMs, word.endCs * 10);
            if (wordEndMs <= wordStartMs) wordEndMs = wordStartMs + 60;
            json += "{\"w\":\"";
            json += jsonEscape(word.text);
            json += "\",\"s\":";
            json += std::to_string(wordStartMs);
            json += ",\"e\":";
            json += std::to_string(wordEndMs);
            json += ",\"c\":";
            char confidence[32];
            std::snprintf(confidence, sizeof(confidence), "%.3f", word.confidence());
            json += confidence;
            json += "}";
        }
        json += "]}";
    }
    json += "]";
    return env->NewStringUTF(json.c_str());
}
