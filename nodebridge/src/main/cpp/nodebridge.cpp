// Embeds nodejs-mobile (libnode) and bridges JSON strings between Kotlin and JS.
//
// Threads:
//   * "node" pthread  : runs node::Start() (blocks until the event loop ends).
//   * logcat pthread  : forwards Node's stdout/stderr to logcat.
//   * any Kotlin thread calls nativePost(); delivery to JS goes through a
//     napi_threadsafe_function so JS always runs on the Node thread.
//
// node::Start() may only be called once per process; Kotlin hosts this in an
// isolated ":node" process and "restart" recycles that process.

#include <jni.h>
#include <android/log.h>
#include <node_api.h>
#include <pthread.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

// Declared here so we do not need V8 headers; matches NODE_EXTERN int Start(int, char**).
namespace node {
__attribute__((visibility("default"))) int Start(int argc, char* argv[]);
}

#define TAG "NodeBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

constexpr unsigned kLinkedModuleFlag = 0x02;  // node::ModuleFlags::kLinked
constexpr const char* kModuleName = "musichub_bridge";
constexpr const char* kNativeClass = "com/musichub/nodebridge/NodeNative";

struct Message {
    std::string channel;
    std::string json;
};

JavaVM* g_vm = nullptr;
jclass g_class = nullptr;  // global ref to NodeNative
jmethodID g_onMessage = nullptr;
jmethodID g_onExit = nullptr;

std::atomic<bool> g_started{false};
std::mutex g_mutex;
napi_threadsafe_function g_receiver = nullptr;  // guarded by g_mutex
std::deque<Message> g_pending;                  // queued until JS calls setReceiver

std::string g_scriptArgs[4];

// ---- JNI helpers ---------------------------------------------------------

std::string toStd(JNIEnv* env, jstring s) {
    if (s == nullptr) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

// ---- JS -> Kotlin --------------------------------------------------------

napi_value jsSend(napi_env env, napi_callback_info info) {
    size_t argc = 2;
    napi_value argv[2];
    if (napi_get_cb_info(env, info, &argc, argv, nullptr, nullptr) != napi_ok || argc < 2) {
        napi_throw_type_error(env, nullptr, "send(channel, json) expects two strings");
        return nullptr;
    }
    auto read = [&](napi_value v, std::string* out) {
        size_t len = 0;
        if (napi_get_value_string_utf8(env, v, nullptr, 0, &len) != napi_ok) return false;
        out->resize(len);
        return napi_get_value_string_utf8(env, v, out->data(), len + 1, &len) == napi_ok;
    };
    Message m;
    if (!read(argv[0], &m.channel) || !read(argv[1], &m.json)) {
        napi_throw_type_error(env, nullptr, "send(channel, json) expects two strings");
        return nullptr;
    }
    JNIEnv* jenv = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&jenv), JNI_VERSION_1_6) != JNI_OK) {
        if (g_vm->AttachCurrentThread(&jenv, nullptr) != JNI_OK) return nullptr;
    }
    jstring jc = jenv->NewStringUTF(m.channel.c_str());
    jstring jj = jenv->NewStringUTF(m.json.c_str());
    jenv->CallStaticVoidMethod(g_class, g_onMessage, jc, jj);
    if (jenv->ExceptionCheck()) {
        jenv->ExceptionClear();
        LOGE("Kotlin onMessage threw for channel '%s'", m.channel.c_str());
    }
    jenv->DeleteLocalRef(jc);
    jenv->DeleteLocalRef(jj);
    return nullptr;
}

// ---- Kotlin -> JS --------------------------------------------------------

void callIntoJs(napi_env env, napi_value jsCallback, void* /*ctx*/, void* data) {
    std::unique_ptr<Message> m(static_cast<Message*>(data));
    if (env == nullptr || jsCallback == nullptr) return;  // tsfn being torn down
    napi_value args[2];
    napi_create_string_utf8(env, m->channel.c_str(), m->channel.size(), &args[0]);
    napi_create_string_utf8(env, m->json.c_str(), m->json.size(), &args[1]);
    napi_value undefined;
    napi_get_undefined(env, &undefined);
    if (napi_call_function(env, undefined, jsCallback, 2, args, nullptr) != napi_ok) {
        bool pending = false;
        napi_is_exception_pending(env, &pending);
        if (pending) {
            napi_value ex;
            napi_get_and_clear_last_exception(env, &ex);  // bridge.js catches; never crash Node
        }
    }
}

bool deliverLocked(std::unique_ptr<Message> m) {
    napi_status st = napi_call_threadsafe_function(g_receiver, m.get(), napi_tsfn_nonblocking);
    if (st == napi_ok) {
        m.release();  // ownership passed to callIntoJs
        return true;
    }
    LOGE("napi_call_threadsafe_function failed: %d", st);
    return false;
}

napi_value jsSetReceiver(napi_env env, napi_callback_info info) {
    size_t argc = 1;
    napi_value argv[1];
    napi_get_cb_info(env, info, &argc, argv, nullptr, nullptr);
    napi_valuetype type;
    if (argc < 1 || napi_typeof(env, argv[0], &type) != napi_ok || type != napi_function) {
        napi_throw_type_error(env, nullptr, "setReceiver(fn) expects a function");
        return nullptr;
    }
    napi_value name;
    napi_create_string_utf8(env, "musichub_bridge_receiver", NAPI_AUTO_LENGTH, &name);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_receiver != nullptr) {
        napi_throw_error(env, nullptr, "receiver already set");
        return nullptr;
    }
    if (napi_create_threadsafe_function(env, argv[0], nullptr, name, 0, 1, nullptr, nullptr,
                                        nullptr, callIntoJs, &g_receiver) != napi_ok) {
        napi_throw_error(env, nullptr, "failed to create threadsafe function");
        return nullptr;
    }
    while (!g_pending.empty()) {
        auto m = std::make_unique<Message>(std::move(g_pending.front()));
        g_pending.pop_front();
        deliverLocked(std::move(m));
    }
    return nullptr;
}

napi_value initModule(napi_env env, napi_value exports) {
    napi_property_descriptor props[] = {
        {"send", nullptr, jsSend, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"setReceiver", nullptr, jsSetReceiver, nullptr, nullptr, nullptr, napi_default, nullptr},
    };
    napi_define_properties(env, exports, 2, props);
    return exports;
}

napi_module g_module = {
    NAPI_MODULE_VERSION, kLinkedModuleFlag, __FILE__, initModule, kModuleName, nullptr, {nullptr},
};

// ---- stdout/stderr -> logcat --------------------------------------------

int g_logPipe[2] = {-1, -1};

void* logThread(void*) {
    char buf[1024];
    ssize_t n;
    while ((n = read(g_logPipe[0], buf, sizeof(buf) - 1)) > 0) {
        buf[n] = '\0';
        __android_log_write(ANDROID_LOG_INFO, "NodeJS", buf);
    }
    return nullptr;
}

void redirectStdio() {
    if (pipe(g_logPipe) != 0) return;
    setvbuf(stdout, nullptr, _IONBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);
    dup2(g_logPipe[1], STDOUT_FILENO);
    dup2(g_logPipe[1], STDERR_FILENO);
    pthread_t t;
    if (pthread_create(&t, nullptr, logThread, nullptr) == 0) pthread_detach(t);
}

// ---- node thread ---------------------------------------------------------

void* nodeThread(void*) {
    JNIEnv* env = nullptr;
    g_vm->AttachCurrentThread(&env, nullptr);

    // libuv requires argv to be one contiguous block (uv_setup_args).
    std::vector<char> block;
    std::vector<size_t> offsets;
    const std::string args[] = {"node", "--require", g_scriptArgs[0], g_scriptArgs[1]};
    for (const auto& a : args) {
        offsets.push_back(block.size());
        block.insert(block.end(), a.begin(), a.end());
        block.push_back('\0');
    }
    std::vector<char*> argv;
    for (size_t off : offsets) argv.push_back(block.data() + off);

    LOGI("starting node: %s", g_scriptArgs[1].c_str());
    int code = node::Start(static_cast<int>(argv.size()), argv.data());
    LOGI("node exited with code %d", code);

    env->CallStaticVoidMethod(g_class, g_onExit, static_cast<jint>(code));
    if (env->ExceptionCheck()) env->ExceptionClear();
    g_vm->DetachCurrentThread();
    return nullptr;
}

// ---- JNI entry points ----------------------------------------------------

jboolean nativeStart(JNIEnv* env, jclass, jstring bridgePath, jstring scriptPath) {
    bool expected = false;
    if (!g_started.compare_exchange_strong(expected, true)) {
        LOGE("node already started in this process");
        return JNI_FALSE;
    }
    g_scriptArgs[0] = toStd(env, bridgePath);
    g_scriptArgs[1] = toStd(env, scriptPath);
    redirectStdio();
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 2 * 1024 * 1024);  // Node needs more than the default
    pthread_t t;
    int rc = pthread_create(&t, &attr, nodeThread, nullptr);
    pthread_attr_destroy(&attr);
    if (rc != 0) {
        g_started = false;
        return JNI_FALSE;
    }
    pthread_detach(t);
    return JNI_TRUE;
}

jboolean nativePost(JNIEnv* env, jclass, jstring channel, jstring json) {
    if (!g_started) return JNI_FALSE;
    auto m = std::make_unique<Message>(Message{toStd(env, channel), toStd(env, json)});
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_receiver == nullptr) {
        g_pending.push_back(std::move(*m));  // JS has not called setReceiver yet
        return JNI_TRUE;
    }
    return deliverLocked(std::move(m)) ? JNI_TRUE : JNI_FALSE;
}

const JNINativeMethod kMethods[] = {
    {"nativeStart", "(Ljava/lang/String;Ljava/lang/String;)Z",
     reinterpret_cast<void*>(nativeStart)},
    {"nativePost", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(nativePost)},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = env->FindClass(kNativeClass);
    if (local == nullptr) return JNI_ERR;
    g_class = static_cast<jclass>(env->NewGlobalRef(local));
    g_onMessage = env->GetStaticMethodID(g_class, "onMessageFromJs",
                                         "(Ljava/lang/String;Ljava/lang/String;)V");
    g_onExit = env->GetStaticMethodID(g_class, "onNodeExit", "(I)V");
    if (g_onMessage == nullptr || g_onExit == nullptr) return JNI_ERR;
    if (env->RegisterNatives(g_class, kMethods, sizeof(kMethods) / sizeof(kMethods[0])) != JNI_OK) {
        return JNI_ERR;
    }
    napi_module_register(&g_module);  // reachable from JS as process._linkedBinding('musichub_bridge')
    return JNI_VERSION_1_6;
}
