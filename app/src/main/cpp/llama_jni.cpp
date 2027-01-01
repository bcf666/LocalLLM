#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <sys/system_properties.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include "llama.h"
#include "ggml.h"
#include "ggml-backend.h"

#define LOG_TAG "LocalLLM-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

void appendUtf8(std::string & out, uint32_t cp);

// ---------------------------------------------------------------------------
// Minimal JSON reader/writer (no third-party dependency)
// ---------------------------------------------------------------------------
struct JVal {
    enum Type { Null, Bool, Num, Str, Arr, Obj };
    Type type = Null;
    bool b = false;
    double num = 0.0;
    std::string str;
    std::vector<JVal> arr;
    std::map<std::string, JVal> obj;

    bool has(const std::string & key) const {
        return type == Obj && obj.find(key) != obj.end();
    }
    const JVal * get(const std::string & key) const {
        if (type != Obj) return nullptr;
        auto it = obj.find(key);
        return it == obj.end() ? nullptr : &it->second;
    }
    int getInt(const std::string & key, int def) const {
        const JVal * v = get(key);
        return (v && v->type == Num) ? static_cast<int>(v->num) : def;
    }
    int64_t getInt64(const std::string & key, int64_t def) const {
        const JVal * v = get(key);
        return (v && v->type == Num) ? static_cast<int64_t>(v->num) : def;
    }
    float getFloat(const std::string & key, float def) const {
        const JVal * v = get(key);
        return (v && v->type == Num) ? static_cast<float>(v->num) : def;
    }
    bool getBool(const std::string & key, bool def) const {
        const JVal * v = get(key);
        return (v && v->type == Bool) ? v->b : def;
    }
    std::string getStr(const std::string & key, const std::string & def) const {
        const JVal * v = get(key);
        return (v && v->type == Str) ? v->str : def;
    }
};

class JsonParser {
public:
    explicit JsonParser(const std::string & s) : s_(s) {}

    JVal parse() {
        ws();
        return value();
    }

private:
    const std::string & s_;
    size_t i_ = 0;

    void ws() {
        while (i_ < s_.size() && std::isspace(static_cast<unsigned char>(s_[i_]))) ++i_;
    }
    bool consume(char c) {
        if (i_ < s_.size() && s_[i_] == c) { ++i_; return true; }
        return false;
    }
    uint32_t hex4() {
        uint32_t v = 0;
        for (int k = 0; k < 4 && i_ < s_.size(); ++k) {
            char c = s_[i_++];
            v <<= 4;
            if (c >= '0' && c <= '9') v |= static_cast<uint32_t>(c - '0');
            else if (c >= 'a' && c <= 'f') v |= static_cast<uint32_t>(c - 'a' + 10);
            else if (c >= 'A' && c <= 'F') v |= static_cast<uint32_t>(c - 'A' + 10);
        }
        return v;
    }
    std::string string() {
        std::string out;
        if (!consume('"')) return out;
        while (i_ < s_.size()) {
            char c = s_[i_++];
            if (c == '"') break;
            if (c != '\\') { out.push_back(c); continue; }
            if (i_ >= s_.size()) break;
            char e = s_[i_++];
            switch (e) {
                case '"': out.push_back('"'); break;
                case '\\': out.push_back('\\'); break;
                case '/': out.push_back('/'); break;
                case 'b': out.push_back('\b'); break;
                case 'f': out.push_back('\f'); break;
                case 'n': out.push_back('\n'); break;
                case 'r': out.push_back('\r'); break;
                case 't': out.push_back('\t'); break;
                case 'u': {
                    uint32_t cp = hex4();
                    if (cp >= 0xD800 && cp <= 0xDBFF && i_ + 1 < s_.size() &&
                        s_[i_] == '\\' && s_[i_ + 1] == 'u') {
                        i_ += 2;
                        uint32_t lo = hex4();
                        if (lo >= 0xDC00 && lo <= 0xDFFF) {
                            cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                        }
                    }
                    appendUtf8(out, cp);
                    break;
                }
                default: out.push_back(e); break;
            }
        }
        return out;
    }
    JVal value() {
        ws();
        JVal v;
        if (i_ >= s_.size()) return v;
        char c = s_[i_];
        if (c == '"') { v.type = JVal::Str; v.str = string(); return v; }
        if (c == '{') {
            v.type = JVal::Obj;
            ++i_;
            ws();
            if (consume('}')) return v;
            while (i_ < s_.size()) {
                ws();
                std::string k = string();
                ws();
                consume(':');
                v.obj[k] = value();
                ws();
                if (consume(',')) continue;
                consume('}');
                break;
            }
            return v;
        }
        if (c == '[') {
            v.type = JVal::Arr;
            ++i_;
            ws();
            if (consume(']')) return v;
            while (i_ < s_.size()) {
                v.arr.push_back(value());
                ws();
                if (consume(',')) continue;
                consume(']');
                break;
            }
            return v;
        }
        if (s_.compare(i_, 4, "true") == 0) { i_ += 4; v.type = JVal::Bool; v.b = true; return v; }
        if (s_.compare(i_, 5, "false") == 0) { i_ += 5; v.type = JVal::Bool; v.b = false; return v; }
        if (s_.compare(i_, 4, "null") == 0) { i_ += 4; v.type = JVal::Null; return v; }
        size_t start = i_;
        while (i_ < s_.size() && (std::isdigit(static_cast<unsigned char>(s_[i_])) ||
                                  s_[i_] == '-' || s_[i_] == '+' || s_[i_] == '.' ||
                                  s_[i_] == 'e' || s_[i_] == 'E')) ++i_;
        if (i_ > start) {
            v.type = JVal::Num;
            v.num = std::strtod(s_.substr(start, i_ - start).c_str(), nullptr);
            return v;
        }
        ++i_;
        return v;
    }
};

std::string jsonEscape(const std::string & s) {
    std::string out;
    out.reserve(s.size() + 16);
    for (unsigned char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
        }
    }
    return out;
}

// JNI's GetStringUTFChars/NewStringUTF use Modified UTF-8 (CESU-8 for
// surrogate pairs), while llama.cpp requires/consumes standard UTF-8.
// Convert through UTF-16 explicitly so Chinese text, emoji and NUL survive.
void appendUtf8(std::string & out, uint32_t cp) {
    if (cp > 0x10FFFF) cp = 0xFFFD;
    if (cp <= 0x7F) {
        out.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7FF) {
        out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp <= 0xFFFF) {
        out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
        out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
}

std::string utf16ToUtf8(const jchar * chars, jsize len) {
    std::string out;
    out.reserve(static_cast<size_t>(len) * 3);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < len &&
            chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            uint32_t lo = chars[++i];
            cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        appendUtf8(out, cp);
    }
    return out;
}

jstring utf8ToJstring(JNIEnv * env, const std::string & s) {
    std::vector<jchar> utf16;
    utf16.reserve(s.size());
    size_t i = 0;
    while (i < s.size()) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        uint32_t cp = 0;
        int extra = 0;
        if (c < 0x80) {
            cp = c;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < s.size()) {
            cp = c & 0x1Fu; extra = 1;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < s.size()) {
            cp = c & 0x0Fu; extra = 2;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < s.size()) {
            cp = c & 0x07u; extra = 3;
        } else {
            cp = 0xFFFD;
        }
        ++i;
        bool invalid = false;
        for (int k = 0; k < extra; ++k) {
            unsigned char cc = static_cast<unsigned char>(s[i++]);
            if ((cc & 0xC0) != 0x80) { invalid = true; break; }
            cp = (cp << 6) | (cc & 0x3Fu);
        }
        if (invalid || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

std::string jstringToStd(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    const jsize len = env->GetStringLength(s);
    if (len <= 0) return {};
    std::vector<jchar> chars(static_cast<size_t>(len));
    env->GetStringRegion(s, 0, len, chars.data());
    return utf16ToUtf8(chars.data(), len);
}

jstring stdToJstring(JNIEnv * env, const std::string & s) {
    return utf8ToJstring(env, s);
}

void throwJava(JNIEnv * env, const char * msg) {
    if (env->ExceptionCheck()) return;
    jclass ex = env->FindClass("java/lang/RuntimeException");
    if (ex != nullptr) {
        env->ThrowNew(ex, msg);
        env->DeleteLocalRef(ex);
    }
}

// ---------------------------------------------------------------------------
// Parameters
// ---------------------------------------------------------------------------
struct LoadParams {
    int32_t n_ctx = 4096;
    int32_t n_threads = 4;
    int32_t n_threads_batch = 4;
    int32_t n_gpu_layers = 0;
    int32_t n_batch = 512;
    int32_t n_ubatch = 512;
    bool flash_attn = false;
    bool mlock = false;
    bool mmap = true;
    std::string kv_cache_type = "f16";
    int32_t main_gpu = 0;
    std::string split_mode = "layer";
    float rope_freq_base = 10000.0f;
    float rope_freq_scale = 1.0f;
    bool log_enabled = false;

    static LoadParams fromJson(const std::string & json) {
        JVal root = JsonParser(json).parse();
        LoadParams p;
        p.n_ctx = std::max(256, root.getInt("n_ctx", p.n_ctx));
        p.n_threads = std::max(1, root.getInt("n_threads", p.n_threads));
        p.n_threads_batch = std::max(1, root.getInt("n_threads_batch", p.n_threads_batch));
        p.n_gpu_layers = std::max(0, root.getInt("n_gpu_layers", p.n_gpu_layers));
        p.n_batch = std::max(32, root.getInt("n_batch", p.n_batch));
        p.n_ubatch = std::max(32, root.getInt("n_ubatch", p.n_ubatch));
        p.flash_attn = root.getBool("flash_attn", p.flash_attn);
        p.mlock = root.getBool("mlock", p.mlock);
        p.mmap = root.getBool("mmap", p.mmap);
        p.kv_cache_type = root.getStr("kv_cache_type", p.kv_cache_type);
        p.main_gpu = std::max(0, root.getInt("main_gpu", p.main_gpu));
        p.split_mode = root.getStr("split_mode", p.split_mode);
        p.rope_freq_base = root.getFloat("rope_freq_base", p.rope_freq_base);
        p.rope_freq_scale = root.getFloat("rope_freq_scale", p.rope_freq_scale);
        p.log_enabled = root.getBool("log_enabled", p.log_enabled);
        return p;
    }
};

struct SampleParams {
    int32_t n_predict = 512;
    float temp = 0.7f;
    int32_t top_k = 40;
    float top_p = 0.95f;
    float min_p = 0.05f;
    float repeat_penalty = 1.1f;
    int32_t repeat_last_n = 64;
    float frequency_penalty = 0.0f;
    float presence_penalty = 0.0f;
    int64_t seed = -1;
    std::vector<std::string> stop;
    std::string grammar;

    static SampleParams fromJson(const std::string & json) {
        JVal root = JsonParser(json).parse();
        SampleParams p;
        p.n_predict = std::max(1, root.getInt("n_predict", p.n_predict));
        p.temp = std::max(0.0f, root.getFloat("temp", p.temp));
        p.top_k = std::max(0, root.getInt("top_k", p.top_k));
        p.top_p = root.getFloat("top_p", p.top_p);
        p.min_p = std::max(0.0f, root.getFloat("min_p", p.min_p));
        p.repeat_penalty = std::max(1.0f, root.getFloat("repeat_penalty", p.repeat_penalty));
        p.repeat_last_n = root.getInt("repeat_last_n", p.repeat_last_n);
        p.frequency_penalty = root.getFloat("frequency_penalty", p.frequency_penalty);
        p.presence_penalty = root.getFloat("presence_penalty", p.presence_penalty);
        p.seed = root.getInt64("seed", p.seed);
        p.grammar = root.getStr("grammar", "");
        const JVal * stops = root.get("stop");
        if (stops && stops->type == JVal::Arr) {
            for (const auto & s : stops->arr) {
                if (s.type == JVal::Str && !s.str.empty()) p.stop.push_back(s.str);
            }
        }
        return p;
    }
};

struct ChatMsg {
    std::string role;
    std::string content;
};

std::vector<ChatMsg> parseMessages(const std::string & json) {
    std::vector<ChatMsg> out;
    JVal root = JsonParser(json).parse();
    if (root.type != JVal::Arr) return out;
    for (const auto & item : root.arr) {
        if (item.type != JVal::Obj) continue;
        ChatMsg m;
        m.role = item.getStr("role", "user");
        m.content = item.getStr("content", "");
        out.push_back(std::move(m));
    }
    return out;
}

// ---------------------------------------------------------------------------
// Session registry
// ---------------------------------------------------------------------------
struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    LoadParams load;
    std::atomic<bool> stop{false};
    std::thread worker;
};

std::mutex g_mutex;
std::unordered_map<jlong, std::shared_ptr<Session>> g_sessions;
std::atomic<jlong> g_nextHandle{1};
std::once_flag g_backendInit;
std::atomic<bool> g_logEnabled{false};
std::string g_lastError;
std::string g_recentError;
std::mutex g_errorMutex;

extern "C" void llamaLogCallback(ggml_log_level level, const char * text, void * user_data) {
    (void) user_data;
    if (text == nullptr) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        std::lock_guard<std::mutex> lock(g_errorMutex);
        if (g_recentError.size() < 1024) {
            g_recentError += text;
            if (g_recentError.size() > 1024) g_recentError.resize(1024);
        }
    }
    if (!g_logEnabled.load()) return;
    int prio = ANDROID_LOG_INFO;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_DEBUG) prio = ANDROID_LOG_DEBUG;
    __android_log_write(prio, "llama.cpp", text);
}

std::string takeRecentError() {
    std::lock_guard<std::mutex> lock(g_errorMutex);
    std::string out = g_recentError;
    g_recentError.clear();
    return out;
}

bool abortCallback(void * data) {
    auto * session = static_cast<Session *>(data);
    return session != nullptr && session->stop.load();
}

bool progressCallback(float progress, void * data) {
    (void) data;
    static std::atomic<int> lastBucket{-1};
    int bucket = static_cast<int>(progress * 10.0f);
    int expected = lastBucket.load();
    if (bucket != expected && lastBucket.compare_exchange_strong(expected, bucket)) {
        LOGI("model load progress: %d%%", std::min(100, bucket * 10));
    }
    return true;
}

std::shared_ptr<Session> findSession(jlong handle) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto it = g_sessions.find(handle);
    return it == g_sessions.end() ? nullptr : it->second;
}

// ---------------------------------------------------------------------------
// JNI callback invocation with guaranteed Attach/Detach
// ---------------------------------------------------------------------------
void invokeCallbackString(JavaVM * vm, jobject callback, const char * methodName,
                          const std::string & arg) {
    if (vm == nullptr || callback == nullptr) return;
    JNIEnv * env = nullptr;
    int status = vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    bool attached = false;
    if (status == JNI_EDETACHED) {
#ifdef __ANDROID__
        if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
#else
        if (vm->AttachCurrentThread(reinterpret_cast<void **>(&env), nullptr) != JNI_OK) {
#endif
            LOGW("AttachCurrentThread failed");
            return;
        }
        attached = true;
    } else if (status != JNI_OK) {
        return;
    }
    jclass cls = env->GetObjectClass(callback);
    if (cls != nullptr) {
        jmethodID mid = env->GetMethodID(cls, methodName, "(Ljava/lang/String;)V");
        if (mid != nullptr) {
            jstring jarg = stdToJstring(env, arg);
            env->CallVoidMethod(callback, mid, jarg);
            if (env->ExceptionCheck()) {
                env->ExceptionDescribe();
                env->ExceptionClear();
            }
            env->DeleteLocalRef(jarg);
        }
        env->DeleteLocalRef(cls);
    }
    if (attached) vm->DetachCurrentThread();
}

// ---------------------------------------------------------------------------
// Model info helpers
// ---------------------------------------------------------------------------
const char * ftypeName(int32_t ftype) {
    switch (ftype) {
        case LLAMA_FTYPE_ALL_F32: return "F32";
        case LLAMA_FTYPE_MOSTLY_F16: return "F16";
        case LLAMA_FTYPE_MOSTLY_Q4_0: return "Q4_0";
        case LLAMA_FTYPE_MOSTLY_Q4_1: return "Q4_1";
        case LLAMA_FTYPE_MOSTLY_Q8_0: return "Q8_0";
        case LLAMA_FTYPE_MOSTLY_Q5_0: return "Q5_0";
        case LLAMA_FTYPE_MOSTLY_Q5_1: return "Q5_1";
        case LLAMA_FTYPE_MOSTLY_Q2_K: return "Q2_K";
        case LLAMA_FTYPE_MOSTLY_Q3_K_S: return "Q3_K_S";
        case LLAMA_FTYPE_MOSTLY_Q3_K_M: return "Q3_K_M";
        case LLAMA_FTYPE_MOSTLY_Q3_K_L: return "Q3_K_L";
        case LLAMA_FTYPE_MOSTLY_Q4_K_S: return "Q4_K_S";
        case LLAMA_FTYPE_MOSTLY_Q4_K_M: return "Q4_K_M";
        case LLAMA_FTYPE_MOSTLY_Q5_K_S: return "Q5_K_S";
        case LLAMA_FTYPE_MOSTLY_Q5_K_M: return "Q5_K_M";
        case LLAMA_FTYPE_MOSTLY_Q6_K: return "Q6_K";
        case LLAMA_FTYPE_MOSTLY_IQ2_XXS: return "IQ2_XXS";
        case LLAMA_FTYPE_MOSTLY_IQ2_XS: return "IQ2_XS";
        case LLAMA_FTYPE_MOSTLY_Q2_K_S: return "Q2_K_S";
        case LLAMA_FTYPE_MOSTLY_IQ3_XS: return "IQ3_XS";
        case LLAMA_FTYPE_MOSTLY_IQ3_XXS: return "IQ3_XXS";
        case LLAMA_FTYPE_MOSTLY_IQ1_S: return "IQ1_S";
        case LLAMA_FTYPE_MOSTLY_IQ4_NL: return "IQ4_NL";
        case LLAMA_FTYPE_MOSTLY_IQ3_S: return "IQ3_S";
        case LLAMA_FTYPE_MOSTLY_IQ3_M: return "IQ3_M";
        case LLAMA_FTYPE_MOSTLY_IQ2_S: return "IQ2_S";
        case LLAMA_FTYPE_MOSTLY_IQ2_M: return "IQ2_M";
        case LLAMA_FTYPE_MOSTLY_IQ4_XS: return "IQ4_XS";
        case LLAMA_FTYPE_MOSTLY_IQ1_M: return "IQ1_M";
        case LLAMA_FTYPE_MOSTLY_BF16: return "BF16";
        default: return "UNKNOWN";
    }
}

std::string quantTypeOf(const llama_model * model) {
    char buf[64] = {};
    if (llama_model_meta_val_str(model, "general.file_type", buf, sizeof(buf)) > 0) {
        return ftypeName(std::atoi(buf));
    }
    return "UNKNOWN";
}

// ---------------------------------------------------------------------------
// Prompt formatting + sampling chain + generation
// ---------------------------------------------------------------------------
std::string formatPrompt(const llama_model * model, const std::vector<ChatMsg> & messages) {
    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && tmpl[0] != '\0') {
        std::vector<llama_chat_message> cm;
        cm.reserve(messages.size());
        for (const auto & m : messages) {
            cm.push_back({m.role.c_str(), m.content.c_str()});
        }
        int32_t len = static_cast<int32_t>(2 * (messages.size() + 1) * 1024 + 4096);
        for (int attempt = 0; attempt < 2; ++attempt) {
            std::vector<char> buf(static_cast<size_t>(len));
            int32_t written = llama_chat_apply_template(
                    tmpl, cm.data(), cm.size(), true, buf.data(), len);
            if (written > 0 && written <= len) {
                return std::string(buf.data(), static_cast<size_t>(written));
            }
            if (written > len) {
                len = written + 16;
                continue;
            }
            break;
        }
    }
    // Universal text fallback when the GGUF carries no chat template.
    std::string out;
    for (const auto & m : messages) {
        if (m.role == "system") out += "System:\n" + m.content + "\n\n";
        else if (m.role == "assistant") out += "Assistant:\n" + m.content + "\n\n";
        else out += "User:\n" + m.content + "\n\n";
    }
    out += "Assistant:\n";
    return out;
}

llama_sampler * buildSampler(const llama_vocab * vocab, const SampleParams & p) {
    llama_sampler_chain_params cparams = llama_sampler_chain_default_params();
    llama_sampler * chain = llama_sampler_chain_init(cparams);
    if (chain == nullptr) return nullptr;

    if (p.repeat_last_n != 0 || p.repeat_penalty > 1.0f ||
        p.frequency_penalty != 0.0f || p.presence_penalty != 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab),
                p.repeat_last_n, p.repeat_penalty, p.frequency_penalty, p.presence_penalty));
    }
    if (!p.grammar.empty()) {
        llama_sampler_chain_add(chain, llama_sampler_init_grammar(vocab, p.grammar.c_str(), "root"));
    }
    if (p.temp <= 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
        return chain;
    }
    if (p.top_k > 0) {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(p.top_k));
    }
    if (p.top_p > 0.0f && p.top_p < 1.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(p.top_p, 1));
    }
    if (p.min_p > 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_min_p(p.min_p, 1));
    }
    llama_sampler_chain_add(chain, llama_sampler_init_temp(p.temp));
    uint32_t seed = p.seed >= 0 ? static_cast<uint32_t>(p.seed) : LLAMA_DEFAULT_SEED;
    llama_sampler_chain_add(chain, llama_sampler_init_dist(seed));
    return chain;
}

void runGeneration(const std::shared_ptr<Session> & session,
                   const std::string & messagesJson,
                   const SampleParams & p,
                   JavaVM * vm,
                   jobject callback) {
    g_lastError.clear();
    std::string reason = "done";
    llama_sampler * sampler = nullptr;

    auto finish = [&](const std::string & r) {
        if (sampler != nullptr) llama_sampler_free(sampler);
        invokeCallbackString(vm, callback, "onDone", r);
    };

    if (session == nullptr || session->ctx == nullptr || session->model == nullptr) {
        finish("error");
        return;
    }
    if (session->stop.load()) {
        finish("stopped");
        return;
    }

    std::vector<ChatMsg> messages = parseMessages(messagesJson);
    if (messages.empty()) {
        finish("error");
        return;
    }

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    std::string prompt = formatPrompt(session->model, messages);
    if (prompt.empty()) {
        finish("error");
        return;
    }

    // llama_chat_apply_template emits literal special markers such as
    // "<|im_start|>" and "<|im_end|>". They must be tokenized with
    // parse_special=true so llama.cpp maps them to real special token IDs;
    // otherwise models like LFM3 echo the literal markers forever.
    const char * tmpl = llama_model_chat_template(session->model, nullptr);
    const bool useTemplate = tmpl != nullptr && tmpl[0] != '\0';
    const bool addBos = useTemplate ? false : llama_vocab_get_add_bos(vocab);
    int32_t rawCount = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                                      nullptr, 0, addBos, true);
    int32_t capacity = std::abs(rawCount) + 64;
    std::vector<llama_token> tokens(static_cast<size_t>(capacity));
    int32_t nPrompt = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                                     tokens.data(), capacity, addBos, true);
    if (nPrompt < 0) {
        finish("error");
        return;
    }
    tokens.resize(static_cast<size_t>(nPrompt));

    uint32_t nCtx = llama_n_ctx(session->ctx);
    int32_t reserve = std::min<int32_t>(p.n_predict, 128) + 1;
    int32_t maxPrompt = std::max<int32_t>(32, static_cast<int32_t>(nCtx) - reserve);
    if (nPrompt > maxPrompt) {
        int32_t start = nPrompt - maxPrompt;
        if (addBos && start > 0) {
            ++start;
        }
        std::vector<llama_token> trimmed(tokens.begin() + start, tokens.end());
        if (addBos && !tokens.empty()) {
            trimmed.insert(trimmed.begin(), tokens[0]);
        }
        tokens = std::move(trimmed);
        nPrompt = static_cast<int32_t>(tokens.size());
        LOGW("prompt truncated to %d tokens (n_ctx=%u)", nPrompt, nCtx);
    }

    llama_memory_clear(llama_get_memory(session->ctx), true);
    int32_t nBatch = std::max(1, std::min({p.n_predict > 0 ? static_cast<int32_t>(llama_n_batch(session->ctx)) : 512,
                                           static_cast<int32_t>(llama_n_ubatch(session->ctx)),
                                           static_cast<int32_t>(tokens.size())}));
    for (int32_t offset = 0; offset < nPrompt; offset += nBatch) {
        if (session->stop.load()) { finish("stopped"); return; }
        int32_t count = std::min(nBatch, nPrompt - offset);
        llama_batch batch = llama_batch_init(count, 0, 1);
        // llama_batch_init leaves n_tokens = 0; llama_decode uses it as the
        // token count and asserts n_tokens_all <= n_batch. Missing this line
        // makes every prompt decode fail (or abort) at runtime.
        batch.n_tokens = count;
        for (int32_t j = 0; j < count; ++j) {
            batch.token[j] = tokens[static_cast<size_t>(offset + j)];
            batch.pos[j] = offset + j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j] = (offset + j == nPrompt - 1) ? 1 : 0;
        }
        int32_t rc = llama_decode(session->ctx, batch);
        llama_batch_free(batch);
        if (rc != 0) {
            g_lastError = "llama_decode prompt failed: " + std::to_string(rc);
            LOGE("%s", g_lastError.c_str());
            finish("error");
            return;
        }
    }

    sampler = buildSampler(vocab, p);
    if (sampler == nullptr) {
        finish("error");
        return;
    }

    std::string accumulated;
    std::vector<char> piece(128);
    for (int32_t i = 0; i < p.n_predict; ++i) {
        if (session->stop.load()) { reason = "stopped"; break; }
        llama_token id = llama_sampler_sample(sampler, session->ctx, -1);
        if (id < 0 || llama_vocab_is_eog(vocab, id)) { reason = "eos"; break; }

        int32_t nBytes = llama_token_to_piece(vocab, id, piece.data(),
                                              static_cast<int32_t>(piece.size()), 0, false);
        if (nBytes < 0) {
            piece.resize(static_cast<size_t>(-nBytes) + 8);
            nBytes = llama_token_to_piece(vocab, id, piece.data(),
                                          static_cast<int32_t>(piece.size()), 0, false);
        }
        if (nBytes <= 0) continue;
        std::string token(piece.data(), static_cast<size_t>(nBytes));
        accumulated += token;
        invokeCallbackString(vm, callback, "onToken", token);

        bool hitStop = false;
        for (const auto & s : p.stop) {
            if (!s.empty() && accumulated.find(s) != std::string::npos) {
                hitStop = true;
                break;
            }
        }
        if (hitStop) { reason = "stop"; break; }

        llama_sampler_accept(sampler, id);
        llama_batch next = llama_batch_get_one(&id, 1);
        if (llama_decode(session->ctx, next) != 0) {
            g_lastError = "llama_decode token failed";
            LOGE("%s", g_lastError.c_str());
            reason = "error";
            break;
        }
    }
    finish(reason);
}

} // namespace

// ---------------------------------------------------------------------------
// Vulkan 1.1 entry points: Android API 26 ships libvulkan.so with Vulkan 1.0
// only. Resolve the real symbols at runtime when the OS provides them so the
// NDK API-26 link succeeds while newer devices still get full Vulkan 1.1.
// ---------------------------------------------------------------------------
#if defined(LOCALLLM_VULKAN) && LOCALLLM_VULKAN
namespace {
void * resolveVulkanSymbol(const char * name) {
    static void * lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (lib == nullptr) return nullptr;
    void * fn = dlsym(lib, name);
    if (fn == nullptr) {
        // Android's Vulkan loader exposes 1.1+ core entry points through
        // vkGetInstanceProcAddr even when they are not exported as symbols.
        using GetProcAddr = void * (*)(void *, const char *);
        auto gpa = reinterpret_cast<GetProcAddr>(dlsym(lib, "vkGetInstanceProcAddr"));
        if (gpa != nullptr) fn = gpa(nullptr, name);
    }
    if (fn == nullptr) LOGW("Vulkan entry point missing: %s", name);
    return fn;
}
} // namespace

extern "C" {
__attribute__((visibility("default")))
int vkEnumerateInstanceVersion(void * pApiVersion) {
    using Fn = int (*)(void *);
    auto fn = reinterpret_cast<Fn>(resolveVulkanSymbol("vkEnumerateInstanceVersion"));
    return fn != nullptr ? fn(pApiVersion) : -9; // VK_ERROR_INCOMPATIBLE_DRIVER
}
__attribute__((visibility("default")))
void vkGetPhysicalDeviceFeatures2(void * device, void * pFeatures) {
    using Fn = void (*)(void *, void *);
    auto fn = reinterpret_cast<Fn>(resolveVulkanSymbol("vkGetPhysicalDeviceFeatures2"));
    if (fn != nullptr) fn(device, pFeatures);
}
__attribute__((visibility("default")))
void vkGetPhysicalDeviceProperties2(void * device, void * pProperties) {
    using Fn = void (*)(void *, void *);
    auto fn = reinterpret_cast<Fn>(resolveVulkanSymbol("vkGetPhysicalDeviceProperties2"));
    if (fn != nullptr) fn(device, pProperties);
}
}
#endif

static int androidSdkInt() {
    char prop[PROP_VALUE_MAX] = {};
    if (__system_property_get("ro.build.version.sdk", prop) <= 0) return 0;
    return std::atoi(prop);
}

extern "C" bool localllm_vulkan_runtime_supported();
extern "C" const char * localllm_vulkan_diag();

static bool vulkanRuntimeSupported() {
    // ggml-vulkan b11960 throws vk::SystemError / GGML_ABORT when the Vulkan
    // runtime or device lacks 1.2 capabilities. Probe through real Vulkan APIs
    // first so ggml's Vulkan device enumeration is never reached on such devices.
    return androidSdkInt() >= 29 && localllm_vulkan_runtime_supported();
}

// ---------------------------------------------------------------------------
// JNI entry points (exact 7 methods declared in com.local.llm.engine.LlamaEngine)
// ---------------------------------------------------------------------------
extern "C" JNIEXPORT jboolean JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeInit(JNIEnv * env, jclass) {
    try {
        std::call_once(g_backendInit, []() {
            llama_log_set(llamaLogCallback, nullptr);
            llama_backend_init();
        });
        return JNI_TRUE;
    } catch (...) {
        throwJava(env, "llama_backend_init failed");
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeBackendInfo(JNIEnv * env, jclass) {
    bool cpu = ggml_backend_reg_by_name("CPU") != nullptr;
    bool vulkan = false;
    std::string gpuName;
    int maxDevices = 1;
    std::string diag = localllm_vulkan_diag() != nullptr ? localllm_vulkan_diag() : "";
    try {
        // GGML_ABORT on unsupported Vulkan drivers is uncatchable from Java.
        // Only touch ggml's Vulkan device enumeration after the real Vulkan 1.2
        // runtime + device capability probe succeeds.
#if defined(LOCALLLM_VULKAN) && LOCALLLM_VULKAN
        diag += "; sdk=" + std::to_string(androidSdkInt());
        bool runtimeOk = vulkanRuntimeSupported();
        diag += "; runtime=" + std::string(runtimeOk ? "ok" : "no");
        bool regOk = runtimeOk && ggml_backend_reg_by_name("Vulkan") != nullptr;
        diag += "; ggml_reg=" + std::string(regOk ? "ok" : "no");
        if (regOk) {
            // Adreno / Mali are integrated GPUs: ggml-vulkan reports them as
            // GGML_BACKEND_DEVICE_TYPE_IGPU, not GGML_BACKEND_DEVICE_TYPE_GPU.
            // Mirror llama_supports_gpu_offload() and accept both types.
            ggml_backend_dev_t gpuDev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
            const char * devKind = "gpu";
            if (gpuDev == nullptr) {
                gpuDev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
                devKind = "igpu";
            }
            bool offload = llama_supports_gpu_offload();
            diag += "; gpu_dev=" + std::string(gpuDev != nullptr ? devKind : "none") +
                    "; offload=" + std::string(offload ? "ok" : "no");
            vulkan = gpuDev != nullptr && offload;
            if (gpuDev != nullptr) {
                const char * desc = ggml_backend_dev_description(gpuDev);
                if (desc == nullptr || desc[0] == '\0') desc = ggml_backend_dev_name(gpuDev);
                if (desc != nullptr) gpuName = desc;
            }
        }
#else
        diag += "; built without Vulkan";
#endif
        maxDevices = llama_max_devices();
    } catch (...) {
        vulkan = false;
        g_lastError = "backend probe failed";
        diag += "; exception";
    }
    const char * sysInfo = llama_print_system_info();
    std::string out = "{";
    out += "\"cpu\":" + std::string(cpu ? "true" : "false") + ",";
    out += "\"vulkan\":" + std::string(vulkan ? "true" : "false") + ",";
    out += "\"gpu_name\":\"" + jsonEscape(gpuName) + "\",";
    out += "\"max_devices\":" + std::to_string(maxDevices) + ",";
    out += "\"supports_mmap\":" + std::string(llama_supports_mmap() ? "true" : "false") + ",";
    out += "\"supports_mlock\":" + std::string(llama_supports_mlock() ? "true" : "false") + ",";
    out += "\"last_error\":\"" + jsonEscape(g_lastError) + "\",";
    out += "\"vulkan_diag\":\"" + jsonEscape(diag) + "\",";
    out += "\"system_info\":\"" + jsonEscape(sysInfo ? sysInfo : "") + "\"";
    out += "}";
    return stdToJstring(env, out);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeLoadModel(JNIEnv * env, jclass,
                                                      jstring path, jstring paramsJson) {
    std::string cPath = jstringToStd(env, path);
    std::string cParams = jstringToStd(env, paramsJson);
    g_lastError.clear();
    takeRecentError();
    if (cPath.empty()) {
        g_lastError = "empty model path";
        return 0;
    }
    try {
    // Reject non-GGUF or unreadable files before llama.cpp reaches an abort path.
    FILE * fp = std::fopen(cPath.c_str(), "rb");
    if (fp == nullptr) {
        g_lastError = "cannot open model file: " + cPath;
        return 0;
    }
    char magic[4] = {};
    size_t nRead = std::fread(magic, 1, sizeof(magic), fp);
    std::fclose(fp);
    if (nRead != sizeof(magic) || std::memcmp(magic, "GGUF", 4) != 0) {
        g_lastError = "invalid GGUF file header";
        LOGE("%s", g_lastError.c_str());
        return 0;
    }

    LoadParams p = LoadParams::fromJson(cParams);
    g_logEnabled.store(p.log_enabled);
    if (p.n_gpu_layers > 0 && !vulkanRuntimeSupported()) {
        // Do not fail loading: fall back to CPU when the Vulkan 1.2 runtime
        // check fails, avoiding driver exceptions inside ggml-vulkan.
        LOGW("Vulkan 1.2 runtime unavailable, forcing n_gpu_layers=0 (CPU)");
        p.n_gpu_layers = 0;
    }
    if (p.main_gpu < 0 || p.main_gpu >= static_cast<int32_t>(llama_max_devices())) {
        p.main_gpu = 0;
    }

    auto session = std::make_shared<Session>();
    session->load = p;
    session->stop.store(false);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = p.n_gpu_layers;
    mparams.main_gpu = p.main_gpu;
    // b11960 replaced use_mmap/use_mlock booleans with llama_load_mode.
    if (p.mmap && p.mlock) mparams.load_mode = LLAMA_LOAD_MODE_MMAP_MLOCK;
    else if (p.mmap) mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    else if (p.mlock) mparams.load_mode = LLAMA_LOAD_MODE_MLOCK;
    else mparams.load_mode = LLAMA_LOAD_MODE_NONE;
    mparams.progress_callback = progressCallback;
    mparams.split_mode = LLAMA_SPLIT_MODE_LAYER;
    if (p.split_mode == "none") mparams.split_mode = LLAMA_SPLIT_MODE_NONE;
    else if (p.split_mode == "row") mparams.split_mode = LLAMA_SPLIT_MODE_ROW;

    LOGI("loading model=%s n_ctx=%d n_gpu_layers=%d", cPath.c_str(), p.n_ctx, p.n_gpu_layers);
    session->model = llama_model_load_from_file(cPath.c_str(), mparams);
    if (session->model == nullptr) {
        std::string detail = takeRecentError();
        g_lastError = "llama_model_load_from_file failed (n_gpu_layers=" +
                      std::to_string(p.n_gpu_layers) + ")";
        if (!detail.empty()) g_lastError += ": " + detail;
        LOGE("%s", g_lastError.c_str());
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(std::max(256, p.n_ctx));
    // llama_decode asserts n_tokens_all <= n_batch; n_batch > n_ctx can also
    // overflow the KV cache. Keep ubatch <= batch <= ctx regardless of UI input.
    cparams.n_batch = static_cast<uint32_t>(std::max(32, std::min(p.n_batch, static_cast<int32_t>(cparams.n_ctx))));
    cparams.n_ubatch = static_cast<uint32_t>(std::max(32, std::min(std::min(p.n_ubatch, p.n_batch),
                                                                    static_cast<int32_t>(cparams.n_batch))));
    cparams.n_threads = p.n_threads;
    cparams.n_threads_batch = p.n_threads_batch;
    cparams.flash_attn_type = p.flash_attn
                              ? LLAMA_FLASH_ATTN_TYPE_ENABLED
                              : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    // 0 = inherit RoPE frequencies from GGUF metadata (critical for Llama 3 /
    // Qwen / DeepSeek). Only override when the user explicitly changed them.
    if (std::fabs(p.rope_freq_base - 10000.0f) > 1e-3f ||
        std::fabs(p.rope_freq_scale - 1.0f) > 1e-4f) {
        cparams.rope_freq_base = p.rope_freq_base;
        cparams.rope_freq_scale = p.rope_freq_scale;
    }
    cparams.type_k = (p.kv_cache_type == "q8_0") ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
    cparams.type_v = (p.kv_cache_type == "q8_0") ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
    cparams.abort_callback = abortCallback;
    cparams.abort_callback_data = session.get();

    session->ctx = llama_init_from_model(session->model, cparams);
    if (session->ctx == nullptr) {
        std::string detail = takeRecentError();
        g_lastError = "llama_init_from_model failed (n_gpu_layers=" +
                      std::to_string(p.n_gpu_layers) + ")";
        if (!detail.empty()) g_lastError += ": " + detail;
        LOGE("%s", g_lastError.c_str());
        llama_model_free(session->model);
        session->model = nullptr;
        return 0;
    }

    jlong handle = g_nextHandle.fetch_add(1);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_sessions[handle] = session;
    }
    LOGI("model loaded handle=%jd", static_cast<intmax_t>(handle));
    return handle;
    } catch (const std::exception & e) {
        g_lastError = std::string("native load exception: ") + e.what();
        LOGE("%s", g_lastError.c_str());
        return 0;
    } catch (...) {
        g_lastError = "native load unknown exception";
        LOGE("%s", g_lastError.c_str());
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeFreeModel(JNIEnv *, jclass, jlong handle) {
    std::shared_ptr<Session> session;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        auto it = g_sessions.find(handle);
        if (it == g_sessions.end()) return;
        session = it->second;
        g_sessions.erase(it);
    }
    session->stop.store(true);
    if (session->worker.joinable()) session->worker.join();
    if (session->ctx != nullptr) llama_free(session->ctx);
    if (session->model != nullptr) llama_model_free(session->model);
    LOGI("model freed handle=%jd", static_cast<intmax_t>(handle));
}

extern "C" JNIEXPORT void JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeGenerate(JNIEnv * env, jclass,
                                                     jlong handle, jstring prompt,
                                                     jstring paramsJson, jobject callback) {
    auto session = findSession(handle);
    if (session == nullptr || callback == nullptr) {
        throwJava(env, "invalid handle or callback");
        return;
    }
    if (session->worker.joinable()) {
        // Wait for previous generation to finish before starting a new one.
        session->worker.join();
    }

    JavaVM * vm = nullptr;
    if (env->GetJavaVM(&vm) != JNI_OK) {
        throwJava(env, "GetJavaVM failed");
        return;
    }
    std::string messagesJson = jstringToStd(env, prompt);
    SampleParams params = SampleParams::fromJson(jstringToStd(env, paramsJson));
    jobject cbGlobal = env->NewGlobalRef(callback);
    session->stop.store(false);

    session->worker = std::thread([session, messagesJson, params, vm, cbGlobal]() {
        runGeneration(session, messagesJson, params, vm, cbGlobal);
        JNIEnv * tEnv = nullptr;
        int st = vm->GetEnv(reinterpret_cast<void **>(&tEnv), JNI_VERSION_1_6);
        bool attached = false;
        if (st == JNI_EDETACHED) {
#ifdef __ANDROID__
            if (vm->AttachCurrentThread(&tEnv, nullptr) == JNI_OK) {
#else
            if (vm->AttachCurrentThread(reinterpret_cast<void **>(&tEnv), nullptr) == JNI_OK) {
#endif
                attached = true;
            }
        }
        if (tEnv != nullptr) tEnv->DeleteGlobalRef(cbGlobal);
        if (attached) vm->DetachCurrentThread();
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeStop(JNIEnv *, jclass, jlong handle) {
    auto session = findSession(handle);
    if (session != nullptr) session->stop.store(true);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_local_llm_engine_LlamaEngine_nativeModelInfo(JNIEnv * env, jclass, jlong handle) {
    auto session = findSession(handle);
    if (session == nullptr || session->model == nullptr) {
        return stdToJstring(env, "{}");
    }
    const llama_model * model = session->model;
    std::string out = "{";
    out += "\"nCtx\":" + std::to_string(llama_n_ctx(session->ctx)) + ",";
    out += "\"nVocab\":" + std::to_string(llama_vocab_n_tokens(llama_model_get_vocab(model))) + ",";
    out += "\"nLayer\":" + std::to_string(llama_model_n_layer(model)) + ",";
    out += "\"nParams\":" + std::to_string(llama_model_n_params(model)) + ",";
    out += "\"modelSize\":" + std::to_string(llama_model_size(model)) + ",";
    out += "\"quantType\":\"" + jsonEscape(quantTypeOf(model)) + "\",";
    out += "\"hasChatTemplate\":" +
           std::string(llama_model_chat_template(model, nullptr) != nullptr ? "true" : "false") + ",";
    out += "\"gpuLayers\":" + std::to_string(session->load.n_gpu_layers);
    out += "}";
    return stdToJstring(env, out);
}
