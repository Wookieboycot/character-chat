#include <jni.h>
#include <string>
#include "engine.h"
#include "memory.h"

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_io_github_wookieboycot_characterchat_NativeEngine_##name

static std::string bytes(JNIEnv * env, jbyteArray a) {
    std::string s((size_t) env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<jbyte *>(s.data()));
    return s;
}
static Engine * of(jlong h) { return reinterpret_cast<Engine *>(h); }

JNI(jlong, create)(JNIEnv *, jobject) { return reinterpret_cast<jlong>(new Engine()); }
JNI(void, destroy)(JNIEnv *, jobject, jlong h) { delete of(h); give_back_memory(); }
JNI(void, cancel)(JNIEnv *, jobject, jlong h) { of(h)->cancel(); }
JNI(void, forget)(JNIEnv *, jobject, jlong h) { of(h)->forget(); }
JNI(void, setThreads)(JNIEnv *, jobject, jlong h, jint write, jint read) { of(h)->set_threads(write, read); }
JNI(jint, count)(JNIEnv * env, jobject, jlong h, jbyteArray text) { return of(h)->count(bytes(env, text)); }

JNI(jstring, load)(JNIEnv * env, jobject, jlong h, jbyteArray path, jint ctx, jint threads, jboolean ownCopy, jobject listener) {
    jmethodID on = env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(F)Z");
    std::string e = of(h)->load(bytes(env, path), ctx, threads, ownCopy, [&](float v) {
        jboolean go = env->CallBooleanMethod(listener, on, v);
        return !env->ExceptionCheck() && go;
    });
    if (env->ExceptionCheck()) return nullptr;
    return env->NewStringUTF(e.c_str());
}

// out: prompt tokens, reused tokens, new tokens, prompt ms, writing ms, stopped
JNI(jstring, generate)(JNIEnv * env, jobject, jlong h, jbyteArray system, jbyteArray chat, jbyteArray tail,
                       jbyteArray stateFile, jfloat temp, jint topK, jfloat topP, jfloat minP,
                       jfloat repeat, jint maxTokens, jobject listener, jdoubleArray out) {
    GenParams p;
    p.temp = temp; p.top_k = topK; p.top_p = topP; p.min_p = minP; p.repeat = repeat; p.max_tokens = maxTokens;
    jmethodID on = env->GetMethodID(env->GetObjectClass(listener), "onPiece", "([B)Z");
    GenStats s;
    std::string e = of(h)->generate({bytes(env, system), bytes(env, chat), bytes(env, tail)}, bytes(env, stateFile), p, [&](const std::string & piece) {
        jbyteArray a = env->NewByteArray((jsize) piece.size());
        env->SetByteArrayRegion(a, 0, (jsize) piece.size(), reinterpret_cast<const jbyte *>(piece.data()));
        jboolean go = env->CallBooleanMethod(listener, on, a);
        env->DeleteLocalRef(a);
        return !env->ExceptionCheck() && go;
    }, s);
    if (env->ExceptionCheck()) return nullptr;
    const jdouble v[6] = {(double) s.prompt_tokens, (double) s.reused_tokens, (double) s.new_tokens, s.prompt_ms, s.gen_ms, s.stopped ? 1.0 : 0.0};
    env->SetDoubleArrayRegion(out, 0, 6, v);
    return env->NewStringUTF(e.c_str());
}
