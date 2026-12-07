#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "whisper.h"

JNIEXPORT jlong JNICALL
Java_io_github_rohantare17_wisp_WhisperNative_init(JNIEnv *env, jclass clazz, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    struct whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    struct whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT void JNICALL
Java_io_github_rohantare17_wisp_WhisperNative_free(JNIEnv *env, jclass clazz, jlong ctx) {
    if (ctx != 0) whisper_free((struct whisper_context *) (intptr_t) ctx);
}

JNIEXPORT jstring JNICALL
Java_io_github_rohantare17_wisp_WhisperNative_transcribe(JNIEnv *env, jclass clazz, jlong ctxp,
                                               jfloatArray audio, jstring prompt,
                                               jstring lang, jint threads) {
    struct whisper_context *ctx = (struct whisper_context *) (intptr_t) ctxp;
    if (ctx == NULL) return NULL;
    jsize n = (*env)->GetArrayLength(env, audio);
    jfloat *samples = (*env)->GetFloatArrayElements(env, audio, NULL);
    const char *pr = prompt ? (*env)->GetStringUTFChars(env, prompt, NULL) : NULL;
    const char *lg = (*env)->GetStringUTFChars(env, lang, NULL);

    struct whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_realtime = false;
    wp.print_progress = false;
    wp.print_timestamps = false;
    wp.print_special = false;
    wp.translate = false;
    wp.language = lg;
    wp.detect_language = false;
    wp.n_threads = threads;
    wp.no_context = true;
    wp.no_timestamps = true;
    wp.single_segment = true;
    wp.suppress_blank = true;
    wp.initial_prompt = pr;

    int rc = whisper_full(ctx, wp, samples, n);

    char buf[2048];
    buf[0] = 0;
    if (rc == 0) {
        int segs = whisper_full_n_segments(ctx);
        for (int i = 0; i < segs; i++) {
            const char *t = whisper_full_get_segment_text(ctx, i);
            if (t && strlen(buf) + strlen(t) < sizeof(buf) - 1) strcat(buf, t);
        }
    }
    (*env)->ReleaseFloatArrayElements(env, audio, samples, JNI_ABORT);
    if (pr) (*env)->ReleaseStringUTFChars(env, prompt, pr);
    (*env)->ReleaseStringUTFChars(env, lang, lg);
    if (rc != 0) return NULL;
    return (*env)->NewStringUTF(env, buf);
}
