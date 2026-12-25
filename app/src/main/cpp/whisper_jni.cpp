#include <jni.h>
#include <string>
#include "whisper.h"

extern "C" JNIEXPORT jlong JNICALL
Java_com_sawt_voice_Whisper_init(JNIEnv* env, jclass, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    whisper_context* ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return (jlong) ctx;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sawt_voice_Whisper_run(JNIEnv* env, jclass, jlong ptr, jfloatArray pcm) {
    whisper_context* ctx = (whisper_context*) ptr;
    if (!ctx) return env->NewStringUTF("");
    jsize n = env->GetArrayLength(pcm);
    jfloat* buf = env->GetFloatArrayElements(pcm, nullptr);
    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_timestamps = false;
    wp.print_special = false;
    wp.language = "ar";
    wp.translate = false;
    wp.n_threads = 4;
    wp.no_context = true;
    std::string out;
    if (whisper_full(ctx, wp, buf, n) == 0) {
        int segs = whisper_full_n_segments(ctx);
        for (int i = 0; i < segs; i++) {
            const char* t = whisper_full_get_segment_text(ctx, i);
            if (t) out += t;
        }
    }
    env->ReleaseFloatArrayElements(pcm, buf, JNI_ABORT);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_sawt_voice_Whisper_free(JNIEnv*, jclass, jlong ptr) {
    if (ptr) whisper_free((whisper_context*) ptr);
}
