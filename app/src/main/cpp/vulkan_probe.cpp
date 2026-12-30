#include <vulkan/vulkan.h>
#include <android/log.h>
#include <dlfcn.h>
#include <string>
#include <vector>

#define LOG_TAG "LocalLLM-VkProbe"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

// Separate translation unit: uses real Vulkan types for a safe runtime probe.
// It only resolves symbols with dlsym() and deliberately defines no vk* symbols,
// so it never collides with the API-26 link shims in llama_jni.cpp.
extern "C" bool localllm_vulkan_runtime_supported() {
    static const bool supported = []() -> bool {
        void * lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (lib == nullptr) {
            LOGW("libvulkan.so not available, CPU only");
            return false;
        }
        auto enumVersion = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(
                dlsym(lib, "vkEnumerateInstanceVersion"));
        auto createInstance = reinterpret_cast<PFN_vkCreateInstance>(
                dlsym(lib, "vkCreateInstance"));
        auto destroyInstance = reinterpret_cast<PFN_vkDestroyInstance>(
                dlsym(lib, "vkDestroyInstance"));
        auto enumPhysicalDevices = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(
                dlsym(lib, "vkEnumeratePhysicalDevices"));
        auto getDeviceProperties = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(
                dlsym(lib, "vkGetPhysicalDeviceProperties"));
        if (enumVersion == nullptr || createInstance == nullptr || destroyInstance == nullptr ||
            enumPhysicalDevices == nullptr || getDeviceProperties == nullptr) {
            LOGW("required Vulkan 1.2 entry points missing");
            return false;
        }
        uint32_t apiVersion = 0;
        if (enumVersion(&apiVersion) != VK_SUCCESS) {
            LOGW("vkEnumerateInstanceVersion failed");
            return false;
        }
        // ggml-vulkan at llama.cpp b4900 calls GGML_ABORT("fatal error") when
        // vk::enumerateInstanceVersion() < VK_API_VERSION_1_2. Never let ggml
        // reach that path on unsupported devices.
        if (apiVersion < VK_API_VERSION_1_2) {
            LOGW("Vulkan API %u.%u.%u < 1.2 required by ggml-vulkan, disabling GPU",
                 VK_VERSION_MAJOR(apiVersion), VK_VERSION_MINOR(apiVersion),
                 VK_VERSION_PATCH(apiVersion));
            return false;
        }
        VkApplicationInfo app{};
        app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
        app.pApplicationName = "LocalLLM";
        app.apiVersion = VK_API_VERSION_1_2;
        VkInstanceCreateInfo info{};
        info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
        info.pApplicationInfo = &app;
        VkInstance instance = VK_NULL_HANDLE;
        if (createInstance(&info, nullptr, &instance) != VK_SUCCESS || instance == VK_NULL_HANDLE) {
            LOGW("vkCreateInstance failed, driver unusable; disabling GPU");
            return false;
        }
        uint32_t devCount = 0;
        VkResult devRc = enumPhysicalDevices(instance, &devCount, nullptr);
        std::vector<VkPhysicalDevice> devices(devCount);
        if (devRc != VK_SUCCESS || devCount == 0 ||
            enumPhysicalDevices(instance, &devCount, devices.data()) != VK_SUCCESS) {
            destroyInstance(instance, nullptr);
            LOGW("no usable Vulkan physical devices; disabling GPU");
            return false;
        }
        bool usable = false;
        for (VkPhysicalDevice dev : devices) {
            VkPhysicalDeviceProperties props{};
            getDeviceProperties(dev, &props);
            std::string name = props.deviceName != nullptr ? props.deviceName : "";
            bool software = name.find("SwiftShader") != std::string::npos ||
                            name.find("llvmpipe") != std::string::npos ||
                            name.find("Software") != std::string::npos;
            if (props.deviceType != VK_PHYSICAL_DEVICE_TYPE_CPU && !software) {
                usable = true;
                LOGI("Vulkan GPU: %s (API %u.%u.%u)", name.c_str(),
                     VK_VERSION_MAJOR(apiVersion), VK_VERSION_MINOR(apiVersion),
                     VK_VERSION_PATCH(apiVersion));
                break;
            }
        }
        destroyInstance(instance, nullptr);
        if (!usable) {
            LOGW("only software/CPU Vulkan devices present; disabling GPU");
            return false;
        }
        return true;
    }();
    return supported;
}
