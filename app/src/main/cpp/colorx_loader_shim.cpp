#include <android/dlext.h>
#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

#define COLORX_EXPORT __attribute__((visibility("default")))

namespace {

constexpr const char* kLogTag = "ColorXLoaderShim";

// Verified from Colorx.apk!/lib/arm64-v8a/libcolorx-loader.so (.rodata 0x58f0, 0x3c08, 0xadb0).
constexpr const char* kVkLayerName = "VK_LAYER_ANDROID_OLAYERNAME";
constexpr const char* kVkLayerDescription = "OGVHL";
constexpr uint32_t kVkLayerSpecVersion = 0x00400000u;  // VK_MAKE_VERSION(1, 0, 0)
constexpr uint32_t kVkLayerImplVersion = 1u;

constexpr int32_t kVkSuccess = 0;
constexpr int32_t kVkIncomplete = 5;
constexpr int32_t kVkErrorInitializationFailed = -3;
constexpr int32_t kVkErrorLayerNotPresent = -6;

// Verified from Colorx.apk!/lib/arm64-v8a/libcolorx.so:
// - GLES game=31 (DNFGLHooks): Memc2DComponent + SRBlackBoxGLComponentCommon + EDRGLComponentCommon,
//   zero custom shader/draw hooks. Its 2nd loadMemcConfig("com.tencent.tmgp.dnf_memc") overwrites
//   thread_name/viper_smart_disable/ai_ui_detection, which shim_eglMakeCurrent restores by
//   reapplying common_memc once s_loadMemcConfig_once completes.
// - Vulkan game=50 (vk::games::Yjwujian / com.netease.l22_vulkan): Memc2DComponent-only (zero
//   3D/VRS/DAPR/shader interference), zero filterEngine/memcmp check (only filterThread from
//   colorx_common_config["vulkan"]["yjwujian"], relaxed to ".*" via RUS), and embedded
//   com.netease.l22_vulkan_memc sets only {"enable_memc_all_scene": true}.
constexpr int32_t kGlesGenericGameId = 31;
constexpr int32_t kVkGenericGameId = 50;

// Optional libcolorx.so exports used to restore wildcard common_memc after GLES game=31's
// embedded per-game JSON overlay (verified in Colorx.apk!/lib/arm64-v8a/libcolorx.so).
constexpr const char* kSymGetCommonMemcRus =
    "_ZN6colorx4ctrl27getCurrentCommonMEMCRusDataEv";
constexpr const char* kSymLoadMemcConfig =
    "_ZN6colorx5games10components16MemcConfigReader14loadMemcConfigEPKc"
    "RKNSt3__112basic_stringIcNS5_11char_traitsIcEENS5_9allocatorIcEEEE"
    "RNS1_4memc10MemcConfigE";
constexpr const char* kSymDebugMemcConfig =
    "_ZN6colorx5games10components4memc14ConfigDatabase17s_DebugMemcConfigE";
constexpr const char* kSymConfigDatabaseLoad =
    "_ZN6colorx5games10components4memc14ConfigDatabase4loadEi";
constexpr const char* kSymLoadMemcConfigOnce =
    "_ZN6colorx5games10components21s_loadMemcConfig_onceE";
constexpr uint64_t kOnceFlagComplete = ~static_cast<uint64_t>(0u);

// ANDROID_NAMESPACE_TYPE_ISOLATED (1) | ANDROID_NAMESPACE_TYPE_SHARED (2)
constexpr uint64_t kNamespaceTypeIsolatedShared = 0x3u;

constexpr size_t kMaxProcNameLen = 255;
constexpr size_t kMaxPathLen = 512;
constexpr size_t kMaxExtPathCheckLen = 4096;
constexpr size_t kMaxIniBufLen = 512;
constexpr size_t kMaxVkDispatchEntries = 64;

constexpr const char* kStockColorxBaseDirs[] = {
    "/product/app/Colorx",
    "/my_stock/app/Colorx",
    "/my_product/app/Colorx",
    "/system_ext/app/Colorx",
};

struct VkLayerPropertiesCompat {
    char layerName[256];
    uint32_t specVersion;
    uint32_t implementationVersion;
    char description[256];
};
static_assert(sizeof(VkLayerPropertiesCompat) == 520, "VkLayerProperties ABI size mismatch");

using PfnVoid = void (*)(void);
using PfnGlesGetProcAddrArg = void* (*)(void*, const char*);

using PfnAndroidCreateNamespace = struct android_namespace_t* (*)(
    const char* name,
    const char* ld_library_path,
    const char* default_library_path,
    uint64_t type,
    const char* permitted_when_isolated_path,
    struct android_namespace_t* parent);

using PfnIniLoad = void* (*)(const char* data, void* memctx);

// libcolorx.so GLES entrypoints (verified from libcolorx-loader.so 0xb530 / 0xb554)
using PfnColorXInitialize = void (*)(void* layer_id, PfnGlesGetProcAddrArg gpa, void* ini);
using PfnColorXGetProcAddress = void* (*)(const char* name, void* next);
using PfnEglMakeCurrent = uint32_t (*)(void* display, void* draw, void* read, void* context);
using PfnGetCommonMemcRusData = const char* (*)(void);
using PfnLoadMemcConfig = bool (*)(const char* key, const void* rus_std_string, void* memc_config);
using PfnConfigDatabaseLoad = void (*)(int32_t mode);

// Matches AArch64 Android NDK libc++ ABI v1 std::__1::basic_string<char> layout
// (verified at libcolorx.so MemcConfigReader::loadMemcConfig 0xa0e544..0xa0e588).
// Passed strictly as const std::__1::string& (read-only, never mutated or freed by callee).
struct alignas(void*) LibcppStringView {
    union {
        struct {
            uint8_t size_tag;
            char data[23];
        } short_str;
        struct {
            size_t cap_flag;
            size_t size;
            const char* data;
        } long_str;
    };
};
static_assert(sizeof(LibcppStringView) == 24, "libc++ std::__1::string ABI size mismatch");
static_assert(alignof(LibcppStringView) == alignof(void*),
              "libc++ std::__1::string ABI align mismatch");

// libcolorx.so Vulkan entrypoints (verified from libcolorx-loader.so 0xaa7c & libcolorx.so 0x84fc20)
using PfnColorXInitVkProgram = bool (*)(int32_t game_id, void* ini);
using PfnVkCreateInstance = int32_t (*)(const void* create_info, const void* allocator, void** instance);
using PfnVkDestroyInstance = void (*)(void* instance, const void* allocator);
using PfnVkCreateDevice = int32_t (*)(void* physical_device, const void* create_info,
                                      const void* allocator, void** device);
using PfnVkDestroyDevice = void (*)(void* device, const void* allocator);
using PfnVkGetDeviceProcAddr = PfnVoid (*)(void* device, const char* name);
using PfnVkGetInstanceProcAddr = PfnVoid (*)(void* instance, const char* name);
using PfnVkEnumerateDeviceExtensionProperties = int32_t (*)(void* physical_device,
                                                            const char* layer_name,
                                                            uint32_t* property_count,
                                                            void* properties);

struct VkDispatchEntry {
    void* key;
    PfnVkEnumerateDeviceExtensionProperties enumerate_device_ext;
};

pthread_mutex_t g_init_mutex = PTHREAD_MUTEX_INITIALIZER;
pthread_mutex_t g_vk_dispatch_mutex = PTHREAD_MUTEX_INITIALIZER;

// Shared state guarded by g_init_mutex.
bool g_core_attempted = false;
void* g_colorx_handle = nullptr;
PfnIniLoad g_ini_load = nullptr;
char g_proc_name[kMaxProcNameLen + 1] = {};

// GLES state (written under g_init_mutex; function pointers also published via release/acquire).
bool g_gl_ready = false;
void* g_gl_ini = nullptr;
PfnColorXInitialize g_gl_initialize = nullptr;
PfnColorXGetProcAddress g_gl_get_proc_address = nullptr;
bool g_gl_can_reapply_memc = false;
bool g_gl_memc_reapplied = false;
PfnEglMakeCurrent g_gl_hook_egl_make_current = nullptr;
PfnGetCommonMemcRusData g_gl_get_common_memc_rus = nullptr;
PfnLoadMemcConfig g_gl_load_memc_config = nullptr;
void* g_gl_debug_memc_config = nullptr;
PfnConfigDatabaseLoad g_gl_config_db_load = nullptr;
const uint64_t* g_gl_load_memc_once = nullptr;

// Vulkan state (written under g_init_mutex; function pointers also published via release/acquire).
bool g_vk_ready = false;
void* g_vk_ini = nullptr;
PfnVkCreateInstance g_vk_create_instance = nullptr;
PfnVkDestroyInstance g_vk_destroy_instance = nullptr;
PfnVkCreateDevice g_vk_create_device = nullptr;
PfnVkDestroyDevice g_vk_destroy_device = nullptr;
PfnVkGetDeviceProcAddr g_vk_get_device_proc_addr = nullptr;
PfnVkGetInstanceProcAddr g_vk_get_instance_proc_addr = nullptr;

// Maps Vulkan loader dispatch table pointer (*(void**)VkInstance / *(void**)VkPhysicalDevice)
// to next-layer vkEnumerateDeviceExtensionProperties, mirroring stock libcolorx-loader.so.
VkDispatchEntry g_vk_dispatch_table[kMaxVkDispatchEntries] = {};

template <typename T>
T atomic_load_acquire(T* ptr) {
    return __atomic_load_n(ptr, __ATOMIC_ACQUIRE);
}

template <typename T>
void atomic_store_release(T* ptr, T value) {
    __atomic_store_n(ptr, value, __ATOMIC_RELEASE);
}

bool is_safe_proc_name_char(unsigned char ch) {
    if (ch < 0x21u || ch >= 0x7fu) {
        return false;
    }
    return ch != '[' && ch != ']' && ch != '=' && ch != ';' && ch != '#';
}

bool read_sanitized_proc_name(char* out, size_t out_size) {
    if (out == nullptr || out_size < 2) {
        return false;
    }
    out[0] = '\0';

    const int fd = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Failed to open /proc/self/cmdline");
        return false;
    }

    char raw[kMaxProcNameLen + 1];
    memset(raw, 0, sizeof(raw));
    const ssize_t nread = read(fd, raw, sizeof(raw) - 1);
    close(fd);
    if (nread <= 0) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Empty /proc/self/cmdline");
        return false;
    }

    // First NUL-terminated argv[0] entry.
    size_t len = strnlen(raw, static_cast<size_t>(nread));
    while (len > 0 && (raw[len - 1] == '\n' || raw[len - 1] == '\r' || raw[len - 1] == ' ')) {
        --len;
    }
    if (len == 0 || len >= out_size) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Invalid process name length: %zu", len);
        return false;
    }

    for (size_t i = 0; i < len; ++i) {
        if (!is_safe_proc_name_char(static_cast<unsigned char>(raw[i]))) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag, "Rejected unsafe process name char");
            return false;
        }
    }

    memcpy(out, raw, len);
    out[len] = '\0';

    if (strcmp(out, "system_server") == 0 || strcmp(out, "zygote") == 0 ||
        strcmp(out, "zygote64") == 0) {
        out[0] = '\0';
        return false;
    }
    return true;
}

PfnAndroidCreateNamespace resolve_android_create_namespace() {
    void* sym = dlsym(RTLD_DEFAULT, "android_create_namespace");
    if (sym != nullptr) {
        return reinterpret_cast<PfnAndroidCreateNamespace>(sym);
    }

    void* dl_android = dlopen("libdl_android.so", RTLD_NOW | RTLD_NOLOAD);
    if (dl_android == nullptr) {
        dl_android = dlopen("libdl_android.so", RTLD_NOW);
    }
    if (dl_android == nullptr) {
        const char* err = dlerror();
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Unable to open libdl_android.so: %s",
                            err ? err : "unknown");
        return nullptr;
    }

    sym = dlsym(dl_android, "android_create_namespace");
    if (sym == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "android_create_namespace not found");
        return nullptr;
    }
    return reinterpret_cast<PfnAndroidCreateNamespace>(sym);
}

void* try_load_colorx_from_dir(PfnAndroidCreateNamespace create_ns, const char* search_dir) {
    if (create_ns == nullptr || search_dir == nullptr || search_dir[0] == '\0') {
        return nullptr;
    }

    char lib_path[kMaxPathLen];
    const int written = snprintf(lib_path, sizeof(lib_path), "%s/libcolorx.so", search_dir);
    if (written <= 0 || static_cast<size_t>(written) >= sizeof(lib_path)) {
        return nullptr;
    }

    struct android_namespace_t* ns = create_ns(
        "oem-colorx",
        search_dir,
        search_dir,
        kNamespaceTypeIsolatedShared,
        nullptr,
        nullptr);
    if (ns == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "android_create_namespace failed for %s", search_dir);
        return nullptr;
    }

    android_dlextinfo extinfo;
    memset(&extinfo, 0, sizeof(extinfo));
    extinfo.flags = ANDROID_DLEXT_USE_NAMESPACE;
    extinfo.library_namespace = ns;

    void* handle = android_dlopen_ext(lib_path, RTLD_NOW, &extinfo);
    if (handle == nullptr) {
        const char* err = dlerror();
        __android_log_print(ANDROID_LOG_DEBUG, kLogTag, "android_dlopen_ext(%s) failed: %s",
                            lib_path, err ? err : "unknown");
        return nullptr;
    }

    __android_log_print(ANDROID_LOG_INFO, kLogTag, "Loaded stock libcolorx.so from %s", search_dir);
    return handle;
}

void* probe_and_load_stock_colorx() {
    PfnAndroidCreateNamespace create_ns = resolve_android_create_namespace();
    if (create_ns == nullptr) {
        return nullptr;
    }

    for (size_t i = 0; i < sizeof(kStockColorxBaseDirs) / sizeof(kStockColorxBaseDirs[0]); ++i) {
        const char* base_dir = kStockColorxBaseDirs[i];

        // Primary path: uncompressed ELF inside Colorx.apk!/lib/arm64-v8a (ColorOS 15-17).
        char apk_path[kMaxPathLen];
        const int apk_len = snprintf(apk_path, sizeof(apk_path), "%s/Colorx.apk", base_dir);
        if (apk_len > 0 && static_cast<size_t>(apk_len) < sizeof(apk_path) &&
            access(apk_path, R_OK) == 0) {
            char apk_lib_dir[kMaxPathLen];
            const int dir_len = snprintf(apk_lib_dir, sizeof(apk_lib_dir),
                                         "%s/Colorx.apk!/lib/arm64-v8a", base_dir);
            if (dir_len > 0 && static_cast<size_t>(dir_len) < sizeof(apk_lib_dir)) {
                void* handle = try_load_colorx_from_dir(create_ns, apk_lib_dir);
                if (handle != nullptr) {
                    return handle;
                }
            }
        }

        // Fallback path: extracted native library directory (/lib/arm64).
        char extracted_so[kMaxPathLen];
        const int so_len = snprintf(extracted_so, sizeof(extracted_so),
                                    "%s/lib/arm64/libcolorx.so", base_dir);
        if (so_len > 0 && static_cast<size_t>(so_len) < sizeof(extracted_so) &&
            access(extracted_so, R_OK) == 0) {
            char extracted_dir[kMaxPathLen];
            const int dir_len = snprintf(extracted_dir, sizeof(extracted_dir),
                                         "%s/lib/arm64", base_dir);
            if (dir_len > 0 && static_cast<size_t>(dir_len) < sizeof(extracted_dir)) {
                void* handle = try_load_colorx_from_dir(create_ns, extracted_dir);
                if (handle != nullptr) {
                    return handle;
                }
            }
        }
    }

    __android_log_print(ANDROID_LOG_WARN, kLogTag,
                        "Unable to locate stock Colorx.apk / libcolorx.so");
    return nullptr;
}

// Caller must hold g_init_mutex.
bool ensure_core_loaded_locked() {
    if (g_core_attempted) {
        return g_colorx_handle != nullptr && g_ini_load != nullptr && g_proc_name[0] != '\0';
    }
    g_core_attempted = true;

    if (!read_sanitized_proc_name(g_proc_name, sizeof(g_proc_name))) {
        return false;
    }

    g_colorx_handle = probe_and_load_stock_colorx();
    if (g_colorx_handle == nullptr) {
        return false;
    }

    void* ini_load_sym = dlsym(g_colorx_handle, "_Z8ini_loadPKcPv");
    if (ini_load_sym == nullptr) {
        ini_load_sym = dlsym(g_colorx_handle, "ini_load");
    }
    if (ini_load_sym == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "Failed to dlsym ini_load from libcolorx.so");
        return false;
    }

    g_ini_load = reinterpret_cast<PfnIniLoad>(ini_load_sym);
    return true;
}

// Caller must hold g_init_mutex.
void* synthesize_ini_locked(int32_t game_id) {
    if (g_ini_load == nullptr || g_proc_name[0] == '\0') {
        return nullptr;
    }

    char ini_buf[kMaxIniBufLen];
    const int written = snprintf(
        ini_buf,
        sizeof(ini_buf),
        "[%s]\ngame=%d\nenabled=1\nruntime_mode=3\n",
        g_proc_name,
        game_id);
    if (written <= 0 || static_cast<size_t>(written) >= sizeof(ini_buf)) {
        return nullptr;
    }

    void* ini = g_ini_load(ini_buf, nullptr);
    if (ini == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "ini_load returned null for %s (game=%d)", g_proc_name, game_id);
    }
    return ini;
}

LibcppStringView make_libcpp_string_view(const char* cstr) {
    LibcppStringView view;
    memset(&view, 0, sizeof(view));
    if (cstr == nullptr) {
        return view;
    }
    const size_t len = strlen(cstr);
    if (len <= 22u) {
        view.short_str.size_tag = static_cast<uint8_t>(len << 1u);
        if (len > 0u) {
            memcpy(view.short_str.data, cstr, len);
        }
        view.short_str.data[len] = '\0';
    } else {
        // libc++ ABI v1 long cap is even (stored with LSB=1); ensure cap >= len + 1.
        view.long_str.cap_flag = ((len + 2u) & ~static_cast<size_t>(1u)) | 1u;
        view.long_str.size = len;
        view.long_str.data = cstr;
    }
    return view;
}

bool reapply_gles_common_memc_if_ready() {
    if (atomic_load_acquire(&g_gl_memc_reapplied)) {
        return false;
    }

    pthread_mutex_lock(&g_init_mutex);
    if (g_gl_memc_reapplied) {
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }
    if (g_gl_load_memc_once == nullptr || g_gl_get_common_memc_rus == nullptr ||
        g_gl_load_memc_config == nullptr || g_gl_debug_memc_config == nullptr ||
        g_gl_config_db_load == nullptr) {
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    // Wait until Memc2DComponent's std::call_once(s_loadMemcConfig_once) finishes loading
    // common_memc + com.tencent.tmgp.dnf_memc before re-applying wildcard common_memc on top.
    if (__atomic_load_n(g_gl_load_memc_once, __ATOMIC_ACQUIRE) != kOnceFlagComplete) {
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    const char* common_rus = g_gl_get_common_memc_rus();
    if (common_rus == nullptr || common_rus[0] == '\0') {
        atomic_store_release(&g_gl_memc_reapplied, true);
        pthread_mutex_unlock(&g_init_mutex);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "Skipping GLES common_memc reapply for %s: empty RUS payload",
                            g_proc_name);
        return false;
    }

    const LibcppStringView rus_view = make_libcpp_string_view(common_rus);
    const bool loaded = g_gl_load_memc_config("common_memc", &rus_view, g_gl_debug_memc_config);
    if (loaded) {
        g_gl_config_db_load(0);
    }
    atomic_store_release(&g_gl_memc_reapplied, true);
    pthread_mutex_unlock(&g_init_mutex);

    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "Reapplied GLES wildcard common_memc for %s (loaded=%d)",
                        g_proc_name, loaded ? 1 : 0);
    return loaded;
}

uint32_t shim_eglMakeCurrent(void* display, void* draw, void* read, void* context) {
    PfnEglMakeCurrent hook_fn = atomic_load_acquire(&g_gl_hook_egl_make_current);
    if (hook_fn == nullptr) {
        return 0u;
    }
    const uint32_t res = hook_fn(display, draw, read, context);
    if (res != 0u && display != nullptr && context != nullptr &&
        !atomic_load_acquire(&g_gl_memc_reapplied)) {
        if (reapply_gles_common_memc_if_ready()) {
            // Re-run HOOK_eglMakeCurrent once so MemcHook::eglMakeCurrent immediately
            // re-evaluates thread_name (".*") on the active render thread.
            const uint32_t retry_res = hook_fn(display, draw, read, context);
            return retry_res != 0u ? retry_res : res;
        }
    }
    return res;
}

bool init_gles_shim() {
    pthread_mutex_lock(&g_init_mutex);
    if (g_gl_ready) {
        pthread_mutex_unlock(&g_init_mutex);
        return true;
    }

    if (!ensure_core_loaded_locked()) {
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    void* init_sym = dlsym(g_colorx_handle, "colorXInitialize");
    void* gpa_sym = dlsym(g_colorx_handle, "colorXGetProcAddress");
    if (init_sym == nullptr || gpa_sym == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "Failed to dlsym GLES symbols from libcolorx.so");
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    if (g_gl_ini == nullptr) {
        g_gl_ini = synthesize_ini_locked(kGlesGenericGameId);
        if (g_gl_ini == nullptr) {
            pthread_mutex_unlock(&g_init_mutex);
            return false;
        }
    }

    void* get_common_rus_sym = dlsym(g_colorx_handle, kSymGetCommonMemcRus);
    void* load_memc_sym = dlsym(g_colorx_handle, kSymLoadMemcConfig);
    void* debug_memc_cfg_sym = dlsym(g_colorx_handle, kSymDebugMemcConfig);
    void* config_db_load_sym = dlsym(g_colorx_handle, kSymConfigDatabaseLoad);
    void* load_once_sym = dlsym(g_colorx_handle, kSymLoadMemcConfigOnce);
    if (get_common_rus_sym != nullptr && load_memc_sym != nullptr &&
        debug_memc_cfg_sym != nullptr && config_db_load_sym != nullptr &&
        load_once_sym != nullptr) {
        g_gl_get_common_memc_rus = reinterpret_cast<PfnGetCommonMemcRusData>(get_common_rus_sym);
        g_gl_load_memc_config = reinterpret_cast<PfnLoadMemcConfig>(load_memc_sym);
        g_gl_debug_memc_config = debug_memc_cfg_sym;
        g_gl_config_db_load = reinterpret_cast<PfnConfigDatabaseLoad>(config_db_load_sym);
        g_gl_load_memc_once = reinterpret_cast<const uint64_t*>(load_once_sym);
        atomic_store_release(&g_gl_can_reapply_memc, true);
    } else {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "GLES common_memc reapply symbols unavailable on this libcolorx.so");
    }

    atomic_store_release(&g_gl_initialize, reinterpret_cast<PfnColorXInitialize>(init_sym));
    atomic_store_release(&g_gl_get_proc_address,
                         reinterpret_cast<PfnColorXGetProcAddress>(gpa_sym));
    g_gl_ready = true;
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "GLES shim ready for %s (game=%d, memc_reapply=%d)",
                        g_proc_name, kGlesGenericGameId,
                        atomic_load_acquire(&g_gl_can_reapply_memc) ? 1 : 0);
    pthread_mutex_unlock(&g_init_mutex);
    return true;
}

bool init_vulkan_shim() {
    pthread_mutex_lock(&g_init_mutex);
    if (g_vk_ready) {
        pthread_mutex_unlock(&g_init_mutex);
        return true;
    }

    if (!ensure_core_loaded_locked()) {
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    void* init_vk_sym = dlsym(g_colorx_handle, "colorXinitVkProgram");
    void* create_inst_sym = dlsym(g_colorx_handle, "colorXvkCreateInstance");
    void* destroy_inst_sym = dlsym(g_colorx_handle, "colorXvkDestroyInstance");
    void* create_dev_sym = dlsym(g_colorx_handle, "colorXvkCreateDevice");
    void* destroy_dev_sym = dlsym(g_colorx_handle, "colorXvkDestroyDevice");
    void* get_dev_pa_sym = dlsym(g_colorx_handle, "colorXvkGetDeviceProcAddr");
    void* get_inst_pa_sym = dlsym(g_colorx_handle, "colorXvkGetInstanceProcAddr");

    if (init_vk_sym == nullptr || create_inst_sym == nullptr || destroy_inst_sym == nullptr ||
        create_dev_sym == nullptr || destroy_dev_sym == nullptr || get_dev_pa_sym == nullptr ||
        get_inst_pa_sym == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "Failed to dlsym Vulkan symbols from libcolorx.so");
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    if (g_vk_ini == nullptr) {
        g_vk_ini = synthesize_ini_locked(kVkGenericGameId);
        if (g_vk_ini == nullptr) {
            pthread_mutex_unlock(&g_init_mutex);
            return false;
        }
    }

    const auto init_vk_program = reinterpret_cast<PfnColorXInitVkProgram>(init_vk_sym);
    if (!init_vk_program(kVkGenericGameId, g_vk_ini)) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "colorXinitVkProgram(%d) returned false for %s",
                            kVkGenericGameId, g_proc_name);
        pthread_mutex_unlock(&g_init_mutex);
        return false;
    }

    atomic_store_release(&g_vk_create_instance,
                         reinterpret_cast<PfnVkCreateInstance>(create_inst_sym));
    atomic_store_release(&g_vk_destroy_instance,
                         reinterpret_cast<PfnVkDestroyInstance>(destroy_inst_sym));
    atomic_store_release(&g_vk_create_device,
                         reinterpret_cast<PfnVkCreateDevice>(create_dev_sym));
    atomic_store_release(&g_vk_destroy_device,
                         reinterpret_cast<PfnVkDestroyDevice>(destroy_dev_sym));
    atomic_store_release(&g_vk_get_device_proc_addr,
                         reinterpret_cast<PfnVkGetDeviceProcAddr>(get_dev_pa_sym));
    atomic_store_release(&g_vk_get_instance_proc_addr,
                         reinterpret_cast<PfnVkGetInstanceProcAddr>(get_inst_pa_sym));
    g_vk_ready = true;
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "Vulkan shim ready for %s (game=%d)", g_proc_name, kVkGenericGameId);
    pthread_mutex_unlock(&g_init_mutex);
    return true;
}

void store_vk_dispatch(void* key, PfnVkEnumerateDeviceExtensionProperties fn) {
    if (key == nullptr) {
        return;
    }
    pthread_mutex_lock(&g_vk_dispatch_mutex);
    size_t empty_slot = kMaxVkDispatchEntries;
    for (size_t i = 0; i < kMaxVkDispatchEntries; ++i) {
        if (g_vk_dispatch_table[i].key == key) {
            g_vk_dispatch_table[i].enumerate_device_ext = fn;
            pthread_mutex_unlock(&g_vk_dispatch_mutex);
            return;
        }
        if (empty_slot == kMaxVkDispatchEntries && g_vk_dispatch_table[i].key == nullptr) {
            empty_slot = i;
        }
    }
    if (empty_slot < kMaxVkDispatchEntries) {
        g_vk_dispatch_table[empty_slot].key = key;
        g_vk_dispatch_table[empty_slot].enumerate_device_ext = fn;
    } else {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Vulkan dispatch table full");
    }
    pthread_mutex_unlock(&g_vk_dispatch_mutex);
}

void remove_vk_dispatch(void* key) {
    if (key == nullptr) {
        return;
    }
    pthread_mutex_lock(&g_vk_dispatch_mutex);
    for (size_t i = 0; i < kMaxVkDispatchEntries; ++i) {
        if (g_vk_dispatch_table[i].key == key) {
            g_vk_dispatch_table[i].key = nullptr;
            g_vk_dispatch_table[i].enumerate_device_ext = nullptr;
            break;
        }
    }
    pthread_mutex_unlock(&g_vk_dispatch_mutex);
}

PfnVkEnumerateDeviceExtensionProperties lookup_vk_dispatch(void* key) {
    if (key == nullptr) {
        return nullptr;
    }
    PfnVkEnumerateDeviceExtensionProperties found = nullptr;
    pthread_mutex_lock(&g_vk_dispatch_mutex);
    for (size_t i = 0; i < kMaxVkDispatchEntries; ++i) {
        if (g_vk_dispatch_table[i].key == key) {
            found = g_vk_dispatch_table[i].enumerate_device_ext;
            break;
        }
    }
    pthread_mutex_unlock(&g_vk_dispatch_mutex);
    return found;
}

int32_t fill_layer_properties(uint32_t* property_count, VkLayerPropertiesCompat* properties) {
    if (properties == nullptr) {
        if (property_count != nullptr) {
            *property_count = 1u;
        }
        return kVkSuccess;
    }

    if (property_count != nullptr) {
        if (*property_count == 0u) {
            return kVkIncomplete;
        }
        *property_count = 1u;
    }

    memset(properties, 0, sizeof(VkLayerPropertiesCompat));
    strncpy(properties->layerName, kVkLayerName, sizeof(properties->layerName) - 1);
    properties->specVersion = kVkLayerSpecVersion;
    properties->implementationVersion = kVkLayerImplVersion;
    strncpy(properties->description, kVkLayerDescription, sizeof(properties->description) - 1);
    return kVkSuccess;
}

}  // namespace

extern "C" {

// --- GLES Layer Exports ---

COLORX_EXPORT bool ColorX_Check(void* /*colorx_dir_path*/) {
    return init_gles_shim();
}

COLORX_EXPORT void ColorX_Initialize(void* layer_id, PfnGlesGetProcAddrArg get_proc_address) {
    PfnColorXInitialize init_fn = nullptr;
    void* ini = nullptr;
    pthread_mutex_lock(&g_init_mutex);
    init_fn = atomic_load_acquire(&g_gl_initialize);
    ini = g_gl_ini;
    pthread_mutex_unlock(&g_init_mutex);

    if (init_fn != nullptr && ini != nullptr) {
        init_fn(layer_id, get_proc_address, ini);
    }
}

COLORX_EXPORT void* ColorX_GetProcAddress(const char* name, void* next) {
    PfnColorXGetProcAddress gpa_fn = atomic_load_acquire(&g_gl_get_proc_address);
    if (gpa_fn == nullptr) {
        return next;
    }
    void* resolved = gpa_fn(name, next);
    if (name != nullptr && strcmp(name, "eglMakeCurrent") == 0 && resolved != nullptr &&
        resolved != next && resolved != reinterpret_cast<void*>(&shim_eglMakeCurrent) &&
        atomic_load_acquire(&g_gl_can_reapply_memc)) {
        atomic_store_release(&g_gl_hook_egl_make_current,
                             reinterpret_cast<PfnEglMakeCurrent>(resolved));
        return reinterpret_cast<void*>(&shim_eglMakeCurrent);
    }
    return resolved;
}

COLORX_EXPORT void AndroidGLESLayer_Initialize(void* layer_id,
                                               PfnGlesGetProcAddrArg get_proc_address) {
    ColorX_Initialize(layer_id, get_proc_address);
}

COLORX_EXPORT void* AndroidGLESLayer_GetProcAddress(const char* name, void* next) {
    return ColorX_GetProcAddress(name, next);
}

// --- Vulkan Layer Exports ---

COLORX_EXPORT bool ColorX_VK_Check(void* /*colorx_dir_path*/) {
    return init_vulkan_shim();
}

COLORX_EXPORT bool ColorX_VK_Check_Ext(const char* colorx_dir_path) {
    if (colorx_dir_path == nullptr) {
        return false;
    }
    const size_t path_len = strnlen(colorx_dir_path, kMaxExtPathCheckLen);
    if (path_len == 0 || path_len >= kMaxExtPathCheckLen) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Check ext failed for invalid path");
        return false;
    }
    return init_vulkan_shim();
}

COLORX_EXPORT int32_t vkCreateInstance(const void* create_info,
                                       const void* allocator,
                                       void** instance) {
    PfnVkCreateInstance create_fn = atomic_load_acquire(&g_vk_create_instance);
    if (create_fn == nullptr || instance == nullptr) {
        return kVkErrorInitializationFailed;
    }

    const int32_t res = create_fn(create_info, allocator, instance);
    if (res == kVkSuccess && *instance != nullptr) {
        PfnVkGetInstanceProcAddr gipa_fn = atomic_load_acquire(&g_vk_get_instance_proc_addr);
        if (gipa_fn != nullptr) {
            const auto next_enum = reinterpret_cast<PfnVkEnumerateDeviceExtensionProperties>(
                gipa_fn(*instance, "vkEnumerateDeviceExtensionProperties"));
            void* dispatch_key = *reinterpret_cast<void* const*>(*instance);
            store_vk_dispatch(dispatch_key, next_enum);
        }
    }
    return res;
}

COLORX_EXPORT void vkDestroyInstance(void* instance, const void* allocator) {
    if (instance != nullptr) {
        void* dispatch_key = *reinterpret_cast<void* const*>(instance);
        remove_vk_dispatch(dispatch_key);
    }
    PfnVkDestroyInstance destroy_fn = atomic_load_acquire(&g_vk_destroy_instance);
    if (destroy_fn != nullptr) {
        destroy_fn(instance, allocator);
    }
}

COLORX_EXPORT int32_t vkCreateDevice(void* physical_device,
                                     const void* create_info,
                                     const void* allocator,
                                     void** device) {
    PfnVkCreateDevice create_fn = atomic_load_acquire(&g_vk_create_device);
    if (create_fn == nullptr || device == nullptr) {
        return kVkErrorInitializationFailed;
    }
    return create_fn(physical_device, create_info, allocator, device);
}

COLORX_EXPORT void vkDestroyDevice(void* device, const void* allocator) {
    PfnVkDestroyDevice destroy_fn = atomic_load_acquire(&g_vk_destroy_device);
    if (destroy_fn != nullptr) {
        destroy_fn(device, allocator);
    }
}

COLORX_EXPORT int32_t vkEnumerateInstanceLayerProperties(uint32_t* property_count,
                                                         VkLayerPropertiesCompat* properties) {
    return fill_layer_properties(property_count, properties);
}

COLORX_EXPORT int32_t vkEnumerateDeviceLayerProperties(void* /*physical_device*/,
                                                       uint32_t* property_count,
                                                       VkLayerPropertiesCompat* properties) {
    return fill_layer_properties(property_count, properties);
}

COLORX_EXPORT int32_t vkEnumerateInstanceExtensionProperties(const char* layer_name,
                                                             uint32_t* property_count,
                                                             void* /*properties*/) {
    if (layer_name != nullptr && strcmp(layer_name, kVkLayerName) == 0) {
        if (property_count != nullptr) {
            *property_count = 0u;
        }
        return kVkSuccess;
    }
    return kVkErrorLayerNotPresent;
}

COLORX_EXPORT int32_t vkEnumerateDeviceExtensionProperties(void* physical_device,
                                                           const char* layer_name,
                                                           uint32_t* property_count,
                                                           void* properties) {
    if (layer_name != nullptr && strcmp(layer_name, kVkLayerName) == 0) {
        if (property_count != nullptr) {
            *property_count = 0u;
        }
        return kVkSuccess;
    }
    if (physical_device == nullptr) {
        return kVkSuccess;
    }

    void* dispatch_key = *reinterpret_cast<void* const*>(physical_device);
    PfnVkEnumerateDeviceExtensionProperties next_enum = lookup_vk_dispatch(dispatch_key);
    if (next_enum != nullptr) {
        return next_enum(physical_device, layer_name, property_count, properties);
    }

    __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                        "Failed to get next layer vkEnumerateDeviceExtensionProperties");
    if (property_count != nullptr) {
        *property_count = 0u;
    }
    return kVkSuccess;
}

COLORX_EXPORT PfnVoid vkGetDeviceProcAddr(void* device, const char* name) {
    if (name == nullptr) {
        return nullptr;
    }
    if (strcmp(name, "vkDestroyDevice") == 0) {
        return reinterpret_cast<PfnVoid>(&vkDestroyDevice);
    }
    if (strcmp(name, "vkGetDeviceProcAddr") == 0) {
        return reinterpret_cast<PfnVoid>(&vkGetDeviceProcAddr);
    }

    PfnVkGetDeviceProcAddr gdpa_fn = atomic_load_acquire(&g_vk_get_device_proc_addr);
    if (gdpa_fn != nullptr) {
        return gdpa_fn(device, name);
    }
    return nullptr;
}

COLORX_EXPORT PfnVoid vkGetInstanceProcAddr(void* instance, const char* name) {
    if (name == nullptr) {
        return nullptr;
    }
    if (strcmp(name, "vkCreateInstance") == 0) {
        return reinterpret_cast<PfnVoid>(&vkCreateInstance);
    }
    if (strcmp(name, "vkDestroyInstance") == 0) {
        return reinterpret_cast<PfnVoid>(&vkDestroyInstance);
    }
    if (strcmp(name, "vkCreateDevice") == 0) {
        return reinterpret_cast<PfnVoid>(&vkCreateDevice);
    }
    if (strcmp(name, "vkDestroyDevice") == 0) {
        return reinterpret_cast<PfnVoid>(&vkDestroyDevice);
    }
    if (strcmp(name, "vkEnumerateInstanceLayerProperties") == 0) {
        return reinterpret_cast<PfnVoid>(&vkEnumerateInstanceLayerProperties);
    }
    if (strcmp(name, "vkEnumerateDeviceLayerProperties") == 0) {
        return reinterpret_cast<PfnVoid>(&vkEnumerateDeviceLayerProperties);
    }
    if (strcmp(name, "vkEnumerateInstanceExtensionProperties") == 0) {
        return reinterpret_cast<PfnVoid>(&vkEnumerateInstanceExtensionProperties);
    }
    if (strcmp(name, "vkEnumerateDeviceExtensionProperties") == 0) {
        return reinterpret_cast<PfnVoid>(&vkEnumerateDeviceExtensionProperties);
    }
    if (strcmp(name, "vkGetDeviceProcAddr") == 0) {
        return reinterpret_cast<PfnVoid>(&vkGetDeviceProcAddr);
    }
    if (strcmp(name, "vkGetInstanceProcAddr") == 0) {
        return reinterpret_cast<PfnVoid>(&vkGetInstanceProcAddr);
    }

    PfnVkGetInstanceProcAddr gipa_fn = atomic_load_acquire(&g_vk_get_instance_proc_addr);
    if (gipa_fn != nullptr) {
        return gipa_fn(instance, name);
    }
    return nullptr;
}

}  // extern "C"
