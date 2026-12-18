// JNI bridge between the app and whisper.cpp for free, on-device transcription.
#include <jni.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "whisper.h"

#define TAG "PodcastPlayerWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

static atomic_int abort_requested = 0;

static bool should_abort(void *user_data) {
    (void) user_data;
    return atomic_load(&abort_requested) != 0;
}

JNIEXPORT jlong JNICALL
Java_app_podcastplayer_transcribe_WhisperNative_nativeInit(JNIEnv *env, jclass clazz, jstring model_path) {
    (void) clazz;
    const char *path = (*env)->GetStringUTFChars(env, model_path, NULL);
    struct whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    struct whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    (*env)->ReleaseStringUTFChars(env, model_path, path);
    if (ctx == NULL) LOGW("Could not load model");
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT void JNICALL
Java_app_podcastplayer_transcribe_WhisperNative_nativeFree(JNIEnv *env, jclass clazz, jlong ctx_ptr) {
    (void) env;
    (void) clazz;
    struct whisper_context *ctx = (struct whisper_context *) (intptr_t) ctx_ptr;
    if (ctx != NULL) whisper_free(ctx);
}

JNIEXPORT void JNICALL
Java_app_podcastplayer_transcribe_WhisperNative_nativeRequestAbort(JNIEnv *env, jclass clazz, jboolean abort) {
    (void) env;
    (void) clazz;
    atomic_store(&abort_requested, abort ? 1 : 0);
}

/* Replaces tabs and newlines so each segment stays on one line of the output. */
static void flatten(char *s) {
    for (; *s; s++) if (*s == '\t' || *s == '\n' || *s == '\r') *s = ' ';
}

/*
 * Transcribes 16 kHz mono float samples. Returns one line per segment,
 * "startMs<TAB>endMs<TAB>text", as UTF-8 bytes (whisper can split a character
 * across segments, which NewStringUTF would reject), or null if it failed or was aborted.
 */
JNIEXPORT jbyteArray JNICALL
Java_app_podcastplayer_transcribe_WhisperNative_nativeTranscribe(
        JNIEnv *env, jclass clazz, jlong ctx_ptr, jfloatArray samples, jint threads, jstring language) {
    (void) clazz;
    struct whisper_context *ctx = (struct whisper_context *) (intptr_t) ctx_ptr;
    if (ctx == NULL) return NULL;

    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    jsize n = (*env)->GetArrayLength(env, samples);
    jfloat *pcm = (*env)->GetFloatArrayElements(env, samples, NULL);

    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = (lang != NULL && strcmp(lang, "auto") != 0) ? lang : "auto";
    params.detect_language = false;
    params.n_threads = threads;
    params.no_context = true;
    params.single_segment = false;
    params.suppress_nst = true;
    // No temperature fallback: a hard 30 s window is decoded once instead of up to six times
    // (five candidates each), which kept music and ad beds from taking many times real time.
    params.temperature_inc = 0.0f;
    params.greedy.best_of = 1;
    params.abort_callback = should_abort;
    params.abort_callback_user_data = NULL;

    int rc = whisper_full(ctx, params, pcm, n);
    (*env)->ReleaseFloatArrayElements(env, samples, pcm, JNI_ABORT);

    jbyteArray result = NULL;
    if (rc == 0 && !atomic_load(&abort_requested)) {
        int count = whisper_full_n_segments(ctx);
        size_t cap = 4096, len = 0;
        char *buf = malloc(cap);
        if (buf != NULL) {
            buf[0] = '\0';
            for (int i = 0; i < count; i++) {
                const char *text = whisper_full_get_segment_text(ctx, i);
                long long t0 = (long long) whisper_full_get_segment_t0(ctx, i) * 10;
                long long t1 = (long long) whisper_full_get_segment_t1(ctx, i) * 10;
                size_t need = strlen(text) + 64;
                if (len + need + 1 > cap) {
                    while (len + need + 1 > cap) cap *= 2;
                    char *grown = realloc(buf, cap);
                    if (grown == NULL) break;
                    buf = grown;
                }
                int w = snprintf(buf + len, cap - len, "%lld\t%lld\t%s", t0, t1, text);
                if (w < 0) break;
                // The two numbers contain no tabs, so the text starts after the second tab.
                char *p = strchr(buf + len, '\t');
                if (p != NULL) p = strchr(p + 1, '\t');
                if (p != NULL) flatten(p + 1);
                len += (size_t) w;
                buf[len++] = '\n';
                buf[len] = '\0';
            }
            result = (*env)->NewByteArray(env, (jsize) len);
            if (result != NULL) (*env)->SetByteArrayRegion(env, result, 0, (jsize) len, (const jbyte *) buf);
            free(buf);
        }
    } else {
        LOGI("Transcription stopped (rc=%d)", rc);
    }
    (*env)->ReleaseStringUTFChars(env, language, lang);
    return result;
}

JNIEXPORT jstring JNICALL
Java_app_podcastplayer_transcribe_WhisperNative_nativeSystemInfo(JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, whisper_print_system_info());
}
