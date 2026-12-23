#include "LlamaEngine.h"

#include <android/log.h>
#include <jni.h>

#include <exception>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

constexpr const char* kLogTag = "Cartridge";

void logError(const char* operation, const std::exception& ex) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s: %s", operation, ex.what());
}

void throwJava(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) {
        return;
    }
    jclass type = env->FindClass("java/lang/RuntimeException");
    if (type) {
        env->ThrowNew(type, message ? message : "native error");
        env->DeleteLocalRef(type);
    }
}

std::string fromJstring(JNIEnv* env, jstring value) {
    if (!value) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) {
        throw std::runtime_error("failed to read Java string");
    }
    std::string copy(chars);
    env->ReleaseStringUTFChars(value, chars);
    return copy;
}

struct JavaUtf8 {
    jclass string_class = nullptr;
    jmethodID ctor = nullptr;
    jstring charset = nullptr;
    std::once_flag once;

    void ensure(JNIEnv* env) {
        std::call_once(once, [&]() {
            jclass local = env->FindClass("java/lang/String");
            if (!local) {
                throw std::runtime_error("java.lang.String is unavailable");
            }
            string_class = static_cast<jclass>(env->NewGlobalRef(local));
            env->DeleteLocalRef(local);
            ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
            jstring name = env->NewStringUTF("UTF-8");
            if (name) {
                charset = static_cast<jstring>(env->NewGlobalRef(name));
                env->DeleteLocalRef(name);
            }
        });
    }

    jstring make(JNIEnv* env, const std::string& text) {
        ensure(env);
        if (!string_class || !ctor || !charset) {
            throw std::runtime_error("java.lang.String is unavailable");
        }
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(text.size()));
        if (!bytes) {
            throw std::runtime_error("failed to allocate token bytes");
        }
        if (!text.empty()) {
            env->SetByteArrayRegion(
                bytes,
                0,
                static_cast<jsize>(text.size()),
                reinterpret_cast<const jbyte*>(text.data()));
        }
        jobject created = env->NewObject(string_class, ctor, bytes, charset);
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck() || !created) {
            throw std::runtime_error("failed to build Java string");
        }
        return static_cast<jstring>(created);
    }
};

JavaUtf8& utf8() {
    static JavaUtf8 factory;
    return factory;
}

bool emitToken(JNIEnv* env, jobject callback, jmethodID method, const std::string& piece) {
    jstring text = utf8().make(env, piece);
    const jboolean keep = env->CallBooleanMethod(callback, method, text);
    env->DeleteLocalRef(text);
    if (env->ExceptionCheck()) {
        throw std::runtime_error("token callback threw");
    }
    return keep == JNI_TRUE;
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_loadBaseModel(JNIEnv* env, jclass, jstring path, jboolean paged) {
    try {
        LlamaEngine::instance().loadBaseModel(fromJstring(env, path), paged == JNI_TRUE);
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "base model loaded");
    } catch (const std::exception& ex) {
        logError("loadBaseModel", ex);
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_cartridge_engine_NativeEngine_switchCartridge(
    JNIEnv* env,
    jclass,
    jstring lora_path,
    jfloat scale,
    jstring grammar_path) {
    try {
        const int64_t elapsed = LlamaEngine::instance().switchCartridge(
            fromJstring(env, lora_path),
            scale,
            fromJstring(env, grammar_path));
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "switchCartridge %lld ms", static_cast<long long>(elapsed));
        return static_cast<jlong>(elapsed);
    } catch (const std::exception& ex) {
        logError("switchCartridge", ex);
        throwJava(env, ex.what());
        return -1;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_unloadLora(JNIEnv* env, jclass, jstring lora_path) {
    try {
        LlamaEngine::instance().unloadLora(fromJstring(env, lora_path));
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
    }
}

std::vector<ChatTurn> readTurns(JNIEnv* env, jobjectArray roles, jobjectArray contents) {
    if (!roles || !contents) {
        throw std::runtime_error("chat messages are missing");
    }
    const jsize count = env->GetArrayLength(roles);
    if (count <= 0 || count != env->GetArrayLength(contents)) {
        throw std::runtime_error("chat roles and contents have different lengths");
    }
    std::vector<ChatTurn> turns;
    turns.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto role = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto content = static_cast<jstring>(env->GetObjectArrayElement(contents, i));
        turns.push_back(ChatTurn{fromJstring(env, role), fromJstring(env, content)});
        if (role) {
            env->DeleteLocalRef(role);
        }
        if (content) {
            env->DeleteLocalRef(content);
        }
    }
    return turns;
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_cartridge_engine_NativeEngine_applyChatTemplate(
    JNIEnv* env,
    jclass,
    jobjectArray roles,
    jobjectArray contents) {
    try {
        const std::string prompt = LlamaEngine::instance().applyChatTemplate(readTurns(env, roles, contents));
        return utf8().make(env, prompt);
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_generateStream(
    JNIEnv* env,
    jclass,
    jstring prompt,
    jfloat temperature,
    jfloat top_p,
    jint top_k,
    jint max_tokens,
    jlong session_id,
    jstring system_prompt,
    jobject callback) {
    try {
        if (!callback) {
            throw std::runtime_error("token callback is null");
        }
        jclass type = env->GetObjectClass(callback);
        jmethodID method = env->GetMethodID(type, "onToken", "(Ljava/lang/String;)Z");
        env->DeleteLocalRef(type);
        if (!method) {
            throw std::runtime_error("TokenCallback.onToken(String) was not found");
        }

        SamplingParams sampling;
        sampling.temperature = temperature;
        sampling.top_p = top_p;
        sampling.top_k = static_cast<int32_t>(top_k);
        sampling.max_tokens = static_cast<int32_t>(max_tokens);
        const std::string text = fromJstring(env, prompt);
        const std::string system = fromJstring(env, system_prompt);
        LlamaEngine::instance().generateStream(
            text,
            sampling,
            [&](const std::string& piece) { return emitToken(env, callback, method, piece); },
            static_cast<int64_t>(session_id),
            system);
    } catch (const std::exception& ex) {
        if (!env->ExceptionCheck()) {
            logError("generateStream", ex);
            throwJava(env, ex.what());
        }
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_loadMmproj(JNIEnv* env, jclass, jstring path) {
    try {
        LlamaEngine::instance().loadMmproj(fromJstring(env, path));
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "mmproj loaded");
    } catch (const std::exception& ex) {
        logError("loadMmproj", ex);
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_unloadMmproj(JNIEnv* env, jclass) {
    try {
        LlamaEngine::instance().unloadMmproj();
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_cartridge_engine_NativeEngine_hasMmproj(JNIEnv*, jclass) {
    return LlamaEngine::instance().hasMmproj() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_cartridge_engine_NativeEngine_mediaMarker(JNIEnv* env, jclass) {
    try {
        return utf8().make(env, LlamaEngine::instance().mediaMarker());
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_generateStreamWithImage(
    JNIEnv* env,
    jclass,
    jstring prompt,
    jfloat temperature,
    jfloat top_p,
    jint top_k,
    jint max_tokens,
    jlong session_id,
    jstring system_prompt,
    jstring image_path,
    jobject callback) {
    try {
        if (!callback) {
            throw std::runtime_error("media callback is null");
        }
        jclass type = env->GetObjectClass(callback);
        jmethodID encoding = env->GetMethodID(type, "onEncodingImage", "()V");
        jmethodID token = env->GetMethodID(type, "onToken", "(Ljava/lang/String;)Z");
        env->DeleteLocalRef(type);
        if (!encoding || !token) {
            throw std::runtime_error("MediaCallback methods were not found");
        }

        SamplingParams sampling;
        sampling.temperature = temperature;
        sampling.top_p = top_p;
        sampling.top_k = static_cast<int32_t>(top_k);
        sampling.max_tokens = static_cast<int32_t>(max_tokens);
        const std::string text = fromJstring(env, prompt);
        const std::string system = fromJstring(env, system_prompt);
        const std::string image = fromJstring(env, image_path);
        LlamaEngine::instance().generateStream(
            text,
            sampling,
            [&](const std::string& piece) { return emitToken(env, callback, token, piece); },
            static_cast<int64_t>(session_id),
            system,
            image,
            [&]() {
                env->CallVoidMethod(callback, encoding);
                if (env->ExceptionCheck()) {
                    throw std::runtime_error("encoding callback threw");
                }
            });
    } catch (const std::exception& ex) {
        if (!env->ExceptionCheck()) {
            logError("generateStreamWithImage", ex);
            throwJava(env, ex.what());
        }
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_cancel(JNIEnv*, jclass) {
    LlamaEngine::instance().cancel();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_releaseAll(JNIEnv* env, jclass) {
    try {
        LlamaEngine::instance().releaseAll();
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_release(JNIEnv* env, jclass) {
    try {
        LlamaEngine::instance().release();
    } catch (const std::exception& ex) {
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_cartridge_engine_NativeEngine_lastSwitchMillis(JNIEnv*, jclass) {
    return static_cast<jlong>(LlamaEngine::instance().lastSwitchMillis());
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_cartridge_engine_NativeEngine_tokensPerSecond(JNIEnv*, jclass) {
    return LlamaEngine::instance().tokensPerSecond();
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_cartridge_engine_NativeEngine_nativeMemoryMb(JNIEnv*, jclass) {
    return LlamaEngine::instance().nativeMemoryMb();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_setThreads(JNIEnv* env, jclass, jint count) {
    try {
        LlamaEngine::instance().setThreads(static_cast<int32_t>(count));
    } catch (const std::exception& ex) {
        logError("setThreads", ex);
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_cartridge_engine_NativeEngine_threadCount(JNIEnv*, jclass) {
    return static_cast<jint>(LlamaEngine::instance().threadCount());
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_setContextTokens(JNIEnv* env, jclass, jint tokens) {
    try {
        LlamaEngine::instance().setContextTokens(static_cast<int32_t>(tokens));
    } catch (const std::exception& ex) {
        logError("setContextTokens", ex);
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_cartridge_engine_NativeEngine_lastTtftMillis(JNIEnv*, jclass) {
    return static_cast<jlong>(LlamaEngine::instance().lastTtftMillis());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_cartridge_engine_NativeEngine_hasVulkan(JNIEnv*, jclass) {
#if CARTRIDGE_HAS_VULKAN
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_setInferenceBackend(JNIEnv* env, jclass, jint backend) {
    try {
        const InferenceBackend choice = backend == static_cast<jint>(InferenceBackend::Vulkan)
            ? InferenceBackend::Vulkan
            : InferenceBackend::Cpu;
        LlamaEngine::instance().setInferenceBackend(choice);
    } catch (const std::exception& ex) {
        logError("setInferenceBackend", ex);
        throwJava(env, ex.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_onTrimMemory(JNIEnv*, jclass, jint level) {
    LlamaEngine::instance().onTrimMemory(static_cast<int32_t>(level));
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_updateThermalState(JNIEnv*, jclass, jint status, jfloat battery_temp_c) {
    LlamaEngine::instance().updateThermalState(static_cast<int32_t>(status), battery_temp_c);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_cartridge_engine_NativeEngine_setExpertCacheEnabled(JNIEnv*, jclass, jboolean enabled) {
    LlamaEngine::instance().setExpertCacheEnabled(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_cartridge_engine_NativeEngine_runtimeTelemetry(JNIEnv* env, jclass) {
    try {
        const RuntimeTelemetryInfo info = LlamaEngine::instance().runtimeTelemetry();
        jclass type = env->FindClass("dev/cartridge/engine/RuntimeTelemetrySnapshot");
        if (!type) {
            return nullptr;
        }
        jmethodID ctor = env->GetMethodID(
            type,
            "<init>",
            "(JFFFFFFFJFIJZZLjava/lang/String;Ljava/lang/String;)V");
        if (!ctor) {
            env->DeleteLocalRef(type);
            return nullptr;
        }
        jstring backend = utf8().make(env, info.backend_label);
        jstring load_mode = utf8().make(env, info.load_mode);
        jobject created = env->NewObject(
            type,
            ctor,
            static_cast<jlong>(info.model_bytes),
            info.rss_mb,
            info.anon_mb,
            info.file_mb,
            info.cache_budget_mb,
            info.cache_used_mb,
            info.cache_hit_rate,
            info.flash_mb_per_tok,
            static_cast<jlong>(info.ttft_ms),
            info.tokens_per_sec,
            static_cast<jint>(info.thermal_status),
            static_cast<jlong>(info.swap_delta_pages),
            info.expert_cache_active ? JNI_TRUE : JNI_FALSE,
            info.has_arm_i8mm ? JNI_TRUE : JNI_FALSE,
            backend,
            load_mode);
        env->DeleteLocalRef(backend);
        env->DeleteLocalRef(load_mode);
        env->DeleteLocalRef(type);
        return created;
    } catch (const std::exception& ex) {
        logError("runtimeTelemetry", ex);
        throwJava(env, ex.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_cartridge_engine_NativeEngine_vulkanDeviceInfo(JNIEnv* env, jclass) {
    try {
        const GpuDeviceInfo info = LlamaEngine::instance().vulkanDevice();
        jclass type = env->FindClass("dev/cartridge/engine/VulkanDeviceInfo");
        if (!type) {
            return nullptr;
        }
        jmethodID ctor = env->GetMethodID(type, "<init>", "(ZLjava/lang/String;Ljava/lang/String;)V");
        if (!ctor) {
            env->DeleteLocalRef(type);
            return nullptr;
        }
        jstring name = utf8().make(env, info.name);
        jstring memory = utf8().make(env, info.memory);
        jobject created = env->NewObject(
            type,
            ctor,
            info.available ? JNI_TRUE : JNI_FALSE,
            name,
            memory);
        env->DeleteLocalRef(name);
        env->DeleteLocalRef(memory);
        env->DeleteLocalRef(type);
        return created;
    } catch (const std::exception& ex) {
        logError("vulkanDeviceInfo", ex);
        throwJava(env, ex.what());
        return nullptr;
    }
}
