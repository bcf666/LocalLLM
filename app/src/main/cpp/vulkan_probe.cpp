#include <vulkan/vulkan.h>
#include <android/log.h>
#include <dlfcn.h>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#define LOG_TAG "LocalLLM-VkProbe"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

// Separate translation unit: uses real Vulkan types for a safe runtime probe.
// It only resolves symbols with dlsym()/vkGetInstanceProcAddr() and deliberately
// defines no vk* symbols, so it never collides with the API-26 link shims in
// llama_jni.cpp.
//
// Android note: the system Vulkan loader (/system/lib64/libvulkan.so) reports an
// instance API version that can be newer than the actual GPU driver's
// VkPhysicalDeviceProperties::apiVersion. ggml-vulkan b11960 requires Vulkan 1.2
// device features (16-bit storage + timeline semaphores + buffer device
// addressing). We therefore check the physical device itself, not just the
// loader, and expose a human-readable diagnosis to the UI.

namespace {

struct VkProbeResult {
    bool supported = false;
    std::string diag;
};

std::string resultToString(VkResult rc) {
    switch (rc) {
        case VK_SUCCESS: return "VK_SUCCESS";
        case VK_ERROR_INCOMPATIBLE_DRIVER: return "VK_ERROR_INCOMPATIBLE_DRIVER";
        case VK_ERROR_INITIALIZATION_FAILED: return "VK_ERROR_INITIALIZATION_FAILED";
        case VK_ERROR_EXTENSION_NOT_PRESENT: return "VK_ERROR_EXTENSION_NOT_PRESENT";
        case VK_ERROR_FEATURE_NOT_PRESENT: return "VK_ERROR_FEATURE_NOT_PRESENT";
        case VK_ERROR_OUT_OF_HOST_MEMORY: return "VK_ERROR_OUT_OF_HOST_MEMORY";
        default: return "VkResult(" + std::to_string(static_cast<int>(rc)) + ")";
    }
}

std::string apiVersionString(uint32_t v) {
    char buf[64];
    std::snprintf(buf, sizeof(buf), "%u.%u.%u",
                  VK_VERSION_MAJOR(v), VK_VERSION_MINOR(v), VK_VERSION_PATCH(v));
    return buf;
}

bool hasExtension(const std::vector<VkExtensionProperties> & exts, const char * name) {
    for (const auto & e : exts) {
        if (std::strcmp(e.extensionName, name) == 0) return true;
    }
    return false;
}

VkProbeResult probeVulkanRuntime() {
    VkProbeResult out;
    std::string & diag = out.diag;
    void * lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (lib == nullptr) lib = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (lib == nullptr) {
        diag = "dlopen(libvulkan.so) failed: ";
        diag += dlerror() != nullptr ? dlerror() : "unknown error";
        LOGW("%s", diag.c_str());
        return out;
    }

    auto getProcAddr = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
            dlsym(lib, "vkGetInstanceProcAddr"));
    void * enumVersionSym = dlsym(lib, "vkEnumerateInstanceVersion");
    if (enumVersionSym == nullptr && getProcAddr != nullptr) {
        enumVersionSym = reinterpret_cast<void *>(
                getProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
    }
    auto enumVersion = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(enumVersionSym);
    auto createInstance = reinterpret_cast<PFN_vkCreateInstance>(
            dlsym(lib, "vkCreateInstance"));
    auto destroyInstance = reinterpret_cast<PFN_vkDestroyInstance>(
            dlsym(lib, "vkDestroyInstance"));
    auto enumPhysicalDevices = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(
            dlsym(lib, "vkEnumeratePhysicalDevices"));
    if (getProcAddr == nullptr || enumVersion == nullptr || createInstance == nullptr ||
        destroyInstance == nullptr || enumPhysicalDevices == nullptr) {
        diag = "Vulkan loader entry points missing (getProcAddr=" +
               std::to_string(getProcAddr != nullptr) +
               ", enumVersion=" + std::to_string(enumVersion != nullptr) +
               ", createInstance=" + std::to_string(createInstance != nullptr) +
               ", enumDevices=" + std::to_string(enumPhysicalDevices != nullptr) + ")";
        LOGW("%s", diag.c_str());
        return out;
    }

    uint32_t apiVersion = 0;
    VkResult vRc = enumVersion(&apiVersion);
    diag += "loader API ";
    if (vRc != VK_SUCCESS) {
        diag += "query failed (" + resultToString(vRc) + ")";
        LOGW("%s", diag.c_str());
        return out;
    }
    diag += apiVersionString(apiVersion);

    // ggml-vulkan b11960 rejects instance API < 1.2 with vk::SystemError.
    if (apiVersion < VK_API_VERSION_1_2) {
        diag += " < 1.2 required by ggml-vulkan";
        LOGW("%s", diag.c_str());
        return out;
    }

    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "LocalLLM";
    app.apiVersion = VK_API_VERSION_1_2;
    VkInstanceCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    info.pApplicationInfo = &app;
    VkInstance instance = VK_NULL_HANDLE;
    VkResult cRc = createInstance(&info, nullptr, &instance);
    if (cRc != VK_SUCCESS || instance == VK_NULL_HANDLE) {
        diag += "; vkCreateInstance=" + resultToString(cRc);
        LOGW("%s", diag.c_str());
        return out;
    }
    diag += "; instance OK";

    auto enumDeviceExts = reinterpret_cast<PFN_vkEnumerateDeviceExtensionProperties>(
            getProcAddr(instance, "vkEnumerateDeviceExtensionProperties"));
    auto getDeviceProps2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(
            getProcAddr(instance, "vkGetPhysicalDeviceProperties2"));
    auto getDeviceFeats2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(
            getProcAddr(instance, "vkGetPhysicalDeviceFeatures2"));
    auto getDeviceProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(
            getProcAddr(instance, "vkGetPhysicalDeviceProperties"));

    uint32_t devCount = 0;
    VkResult dRc = enumPhysicalDevices(instance, &devCount, nullptr);
    if (dRc != VK_SUCCESS) {
        destroyInstance(instance, nullptr);
        diag += "; vkEnumeratePhysicalDevices=" + resultToString(dRc);
        LOGW("%s", diag.c_str());
        return out;
    }
    diag += "; devices=" + std::to_string(devCount);
    if (devCount == 0) {
        destroyInstance(instance, nullptr);
        LOGW("%s", diag.c_str());
        return out;
    }

    std::vector<VkPhysicalDevice> devices(devCount);
    dRc = enumPhysicalDevices(instance, &devCount, devices.data());
    if (dRc != VK_SUCCESS) {
        destroyInstance(instance, nullptr);
        diag += "; enumerate=" + resultToString(dRc);
        LOGW("%s", diag.c_str());
        return out;
    }

    for (VkPhysicalDevice dev : devices) {
        VkPhysicalDeviceProperties props{};
        if (getDeviceProps2 != nullptr) {
            VkPhysicalDeviceProperties2 props2{};
            props2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
            getDeviceProps2(dev, &props2);
            props = props2.properties;
        } else if (getDeviceProps != nullptr) {
            getDeviceProps(dev, &props);
        } else {
            diag += "; no GetPhysicalDeviceProperties";
            continue;
        }
        std::string name = props.deviceName;
        bool software = props.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU ||
                        name.find("SwiftShader") != std::string::npos ||
                        name.find("llvmpipe") != std::string::npos ||
                        name.find("Software") != std::string::npos ||
                        name.find("Software Adapter") != std::string::npos;
        uint32_t deviceApi = props.apiVersion;

        uint32_t extCount = 0;
        std::vector<VkExtensionProperties> exts;
        if (enumDeviceExts != nullptr &&
            enumDeviceExts(dev, nullptr, &extCount, nullptr) == VK_SUCCESS && extCount > 0) {
            exts.resize(extCount);
            if (enumDeviceExts(dev, nullptr, &extCount, exts.data()) != VK_SUCCESS) exts.clear();
        }

        bool storage16 = false;
        bool timeline = false;
        bool bda = false;
        if (getDeviceFeats2 != nullptr) {
            VkPhysicalDeviceFeatures2 feats2{};
            feats2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
            VkPhysicalDeviceVulkan11Features f11{};
            f11.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES;
            VkPhysicalDeviceVulkan12Features f12{};
            f12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
            f11.pNext = &f12;
            feats2.pNext = &f11;
            getDeviceFeats2(dev, &feats2);
            storage16 = f11.storageBuffer16BitAccess == VK_TRUE;
            timeline = f12.timelineSemaphore == VK_TRUE;
            bda = f12.bufferDeviceAddress == VK_TRUE;
        }
        if (!timeline && hasExtension(exts, "VK_KHR_timeline_semaphore")) timeline = true;
        if (!bda && hasExtension(exts, "VK_KHR_buffer_device_address")) bda = true;
        if (!storage16 && hasExtension(exts, "VK_KHR_16bit_storage")) storage16 = true;

        diag += "; [" + name + " api=" + apiVersionString(deviceApi) +
                " storage16=" + std::to_string(storage16) +
                " timeline=" + std::to_string(timeline) +
                " bda=" + std::to_string(bda) + "]";
        if (software) {
            diag += "(software)";
            continue;
        }
        // ggml-vulkan b11960 unconditionally timeline semaphores and 16-bit
        // storage; Adreno 1.1 drivers without them SIGSEGV inside ggml.
        if (deviceApi < VK_API_VERSION_1_2 || !storage16 || !timeline || !bda) {
            diag += "(unsupported features)";
            continue;
        }
        out.supported = true;
        diag += "; GPU OK";
        LOGI("Vulkan GPU usable: %s (loader %s, device %s)",
             name.c_str(), apiVersionString(apiVersion).c_str(),
             apiVersionString(deviceApi).c_str());
        break;
    }

    destroyInstance(instance, nullptr);
    if (!out.supported) diag += "; no supported Vulkan GPU";
    LOGW("%s", diag.c_str());
    return out;
}

const VkProbeResult & cachedResult() {
    static const VkProbeResult result = probeVulkanRuntime();
    return result;
}

} // namespace

extern "C" bool localllm_vulkan_runtime_supported() {
    return cachedResult().supported;
}

extern "C" const char * localllm_vulkan_diag() {
    return cachedResult().diag.c_str();
}
