# LocalLLM（Android 端侧 GGUF 推理应用）

Kotlin + Jetpack Compose (Material3) + MVVM + Room + Coroutines/Flow + llama.cpp (CMake + JNI)。
模型加载后，对话、历史与参数调整完全离线；仅下载阶段需要网络。

> **v1.2.1 更新（修复本地 API 服务无法启动）**
> - 修复服务启动必现失败：`LocalServerService.onStartCommand` 运行在主线程，`ServerSocket.bind()` /
>   `InetAddress.getByName()` 会触发 `NetworkOnMainThreadException`（被捕获后表现为「启动失败」，
>   服务随即自行停止）。现在端口绑定移到 `LocalApiServer` 的单线程后台执行器，绑定地址改用
>   `InetSocketAddress(port)` 通配地址，不再经过任何域名解析。
> - 前台服务改为 `specialUse`（Android 14+，避免 `dataSync` 的 6 小时/天限制），旧系统仍用 `dataSync`；
>   若系统拒绝前台启动，监听仍留在应用进程内运行，不再连带关闭服务。
> - 局域网地址枚举改到 IO 线程（此前在 Compose 组合阶段于主线程执行，会被系统拦截导致地址列表为空，
>   页面只显示 `127.0.0.1`，电脑自然连不上）；启动状态新增 `starting`。
> - 服务页新增 **「本机自检（GET /health）」** 按钮，直接回显 HTTP 状态码与响应体，一眼区分
>   「服务没起来」还是「局域网不可达」；补充 `POST_NOTIFICATIONS` 与 `FOREGROUND_SERVICE_SPECIAL_USE` 权限声明。

> **v1.2.0 更新（本地 API 服务 / Server 功能）**
> - 新增 **本地 OpenAI 兼容 HTTP 服务**：在「设置 → 本地 API 服务」一键开启，同一 Wi-Fi 下的
>   电脑 / 其他设备可通过 `http://<手机IP>:<端口>/v1` 调用手机上已加载的模型。
> - 支持 `GET /health`、`GET /v1/models`、`POST /v1/chat/completions`、`POST /v1/completions`，
>   对话与补全均支持 `stream=true`（SSE chunked 流式输出）、`stop`、`temperature`、`top_p`、
>   `presence_penalty` / `frequency_penalty`、`max_tokens` 等字段，以及
>   `stream_options.include_usage`。
> - 服务由前台服务（`LocalServerService`，`dataSync` 类型）保活，通知栏显示地址并可一键停止；
>   可自定义端口（默认 `8081`）、复制局域网 / 本机 Base URL、查看最近 100 条请求日志（状态码 / 耗时 / token 数）。
> - 推理通过 `LlamaEngine` 全局 `genLock` 串行化：服务与对话页共享同一模型会话，并发请求自动排队，
>   不会互相破坏 KV 缓存；请求未传入的采样参数沿用应用当前设置，`reasoning_effort` /
>   `thinking_level` 可按请求覆盖思考强度。

> **v1.1.0 更新（界面重设计 + 两个新功能）**
> - **全新应用图标**：深靛蓝渐变底 + 倾斜渐变轨道环 + 发光四角星核心，自适应矢量包含
>   `monochrome` 单色层（Android 13+ 主题图标），并以高分辨率渲染全部密度 PNG。
> - **全新对话界面**：抽屉式会话列表、品牌顶栏与上下文占用条、渐变用户气泡、
>   折叠式「思考过程」区块（自动识别 `` / `[think]` / `<thinking>`）、
>   Markdown-lite 渲染（代码块 + 复制、加粗、行内代码、标题）、空状态引导与快捷提问、
>   圆角输入区与停止按钮。
> - **输出速度**：生成时实时显示 `tok/s`、已生成 token 数，结束后保留「上次输出速度 / 首字延迟」，
>   每条回答底部附带本次速度、token 数与首 token 耗时。
> - **思考强度**：支持 关闭 / 低 / 中 / 高 四档，可在对话页工具栏一键切换或在参数页设置，
>   以系统指令注入提示词，下一次生成立即生效并持久化。
> - **整体 UI 优化**：新的深蓝紫 / 青色主题与 Material3 色彩系统、模型页渐变 Hero 卡片与
>   统计信息、统一圆角卡片与描边、底部导航重绘、解析与输出 / 参数 / 设置页视觉统一。

> **v1.0.6 更新**：修复应用内模型搜索 / 文件列表 / 源探测失败的问题。三路远程数据源的
> OkHttp 阻塞调用此前直接在主线程执行，触发 `NetworkOnMainThreadException`（表现为「搜索失败」、
> 探测全部不可达）；现全部切至 `Dispatchers.IO` 并补充路径 URL 编码、重复下载任务去重、
> 打开页面自动探测线路，以及修正搜索列表占满屏幕导致下载队列被挤出的问题。

> **v1.0.5 更新**：修复集成 GPU（Adreno / Mali）被误判为「Vulkan GPU 不可用」的问题。
> ggml-vulkan 把 Adreno (TM) 825 等移动 GPU 注册为 `GGML_BACKEND_DEVICE_TYPE_IGPU`（而非
> `GGML_BACKEND_DEVICE_TYPE_GPU`），旧版只查询离散 GPU 导致 `gpu_dev=none` 并把卸载层数锁定为 0；
> 现与 `llama_supports_gpu_offload()` 保持一致，同时接受 GPU / IGPU 两类设备，并将默认
> `n_gpu_layers` 设为 99（GPU 不可用时仍自动归零回退 CPU）。

> **v1.0.4 更新**：修复 Android 新系统（如 MagicOS / Android 16+）上 Vulkan GPU 被误判为不可用的问题。
> `vulkan_probe.cpp` 改用官方 `vkGetInstanceProcAddr` 动态解析入口（不再只依赖 `dlsym` 导出符号），
> 并补充设备级 `apiVersion`、`storageBuffer16BitAccess`、`timelineSemaphore`、`bufferDeviceAddress`
> 校验（Android Vulkan loader 报告的版本可能高于真实 GPU 驱动）；后端信息页新增「Vulkan 探测诊断」，
> 可直接看到 GPU 不可用的确切原因，仍不满足时安全回退 CPU。

> **v1.0.3 更新**：升级 llama.cpp 至 `b11960`（v0.8.0），支持 LFM3 / LFM2.5 等新架构 GGUF
> （此前 `b4900` 不认识 LFM3 导致 `llama_model_load_from_file failed`）；JNI 同步适配新版
> `llama_load_mode`、`flash_attn_type`、`llama_sampler_init_penalties`、`llama_memory_clear` API，
> 并把 llama.cpp 的 ERROR 日志附加载入失败提示中；chat template 渲染结果改用
> `parse_special=true` 词元化（修复 LFM3 复读 `<|im_start|>` 标签）；为原生库启用
> `-Wl,-z,max-page-size=16384` 并升级 `androidx.graphics:graphics-path:1.1.0`，
> 完整满足 Android 15/16 的 16 KB 页对齐要求。

> **v1.0.2 更新**：修复加载阶段闪退。ggml-vulkan（当时使用 b4900）在系统 Vulkan < 1.2 或
> `vkCreateInstance` 失败时会调用 `GGML_ABORT("fatal error")` 直接终止进程，Java 层无法捕获。
> 新增独立编译单元 `vulkan_probe.cpp`，在 `nativeBackendInfo` / `nativeLoadModel` 触及
> ggml Vulkan 设备枚举前用真实 Vulkan API 完成版本与实例探测（并过滤软件渲染设备），
> 不满足即强制纯 CPU 加载；同时将 `nativeLoadModel` 移出主线程避免 ANR，增加 GGUF 文件头校验
> 与 C++ 异常捕获，把 GPU 崩溃标记改为 `SharedPreferences.commit()` 同步落盘。

> **v1.0.1 更新**：修复首次对话必然触发的 `llama_decode` 失败（补齐 `batch.n_tokens`）；
> 改用 UTF-16 ↔ 标准 UTF-8 显式转换解决中文/emoji 的 JNI Modified UTF-8 问题；
> 保留 GGUF 自带 RoPE 参数、约束 `n_ubatch <= n_batch <= n_ctx`；
> 生成结束后清理流式气泡、展示原生错误详情，并新增崩溃日志捕获与查看入口；
> 启用全新自适应应用图标（深蓝紫渐变 + 发光芯片神经网络矢量图标 + 各密度 PNG）。

## 1. 第三方二进制获取与目录约定

### 1.1 llama.cpp（固定 commit `b11960`）

本工程 JNI 严格对齐 `ggml-org/llama.cpp` commit `b11960` 的 C API
（`llama_model_load_from_file`、`llama_init_from_model`、`llama_decode`、`llama_sampler_*` 等）。
请将其放入 `app/src/main/cpp/llama.cpp`（作为 git submodule 或固定 commit 拷贝）：

```bash
cd LocalLLM
git init
git submodule add -b b11960 https://github.com/ggml-org/llama.cpp.git app/src/main/cpp/llama.cpp
cd app/src/main/cpp/llama.cpp && git checkout b11960
```

或使用压缩包（无需 git submodule）：

```bash
curl -L https://github.com/ggml-org/llama.cpp/archive/refs/tags/b11960.tar.gz -o llama.tar.gz
mkdir -p app/src/main/cpp/llama.cpp
tar -xzf llama.tar.gz -C app/src/main/cpp/llama.cpp --strip-components=1
```

> 目录约定：`app/src/main/cpp/CMakeLists.txt` 使用 `add_subdirectory(llama.cpp)`，
> 链接 `llama`、`ggml`、`android`、`log` 并产出 `libllama_jni.so`。

### 1.2 Vulkan 着色器编译器 glslc（Vulkan 必需）

commit `b11960` 的 `ggml/src/ggml-vulkan/CMakeLists.txt` 需要 `Vulkan_GLSLC_EXECUTABLE`
与 PATH 中的 `glslc`（Android NDK 不自带 glslc）。推荐使用 Debian `glslc_2023.2-1_amd64.deb`
（与 Android 交叉编译的 `vulkan-shaders-gen` 保持一致；更新版本的 glslc 会启用
cooperative matrix 宏，而 Android 交叉编译的 shader 生成器不会定义同名宏，导致编译不匹配）。

```bash
# Debian/Ubuntu 可直接下载 deb 解包：
curl -LO https://deb.debian.org/debian/pool/main/s/shaderc/glslc_2023.2-1_amd64.deb
curl -LO https://deb.debian.org/debian/pool/main/s/shaderc/libshaderc1_2023.2-1_amd64.deb
dpkg-deb -x glslc_2023.2-1_amd64.deb /opt/glslc
dpkg-deb -x libshaderc1_2023.2-1_amd64.deb /opt/glslc
export PATH="/opt/glslc/usr/bin:$PATH"
export LD_LIBRARY_PATH="/opt/glslc/usr/lib/x86_64-linux-gnu:$LD_LIBRARY_PATH"
```

`local.properties`：

```properties
sdk.dir=/path/to/Android/Sdk
llama.glslc=/opt/glslc/usr/bin/glslc
# 若暂不启用 Vulkan（纯 CPU 调试），可设置：
# llama.vulkan=false
```

`app/src/main/cpp/third_party/vulkan/` 已附带 Khronos Vulkan-Headers v1.3.275 的
C++ 头文件（`vulkan.hpp` 等，Apache-2.0 OR MIT），因为 Android NDK 只提供 `vulkan.h`；
`third_party/SPIRV-Headers/` 与 `third_party/spirv/unified1/spirv.hpp` 则满足 b11960 的
`find_package(SPIRV-Headers CONFIG REQUIRED)`，无需额外安装 Vulkan SDK。

> 运行时说明：ggml-vulkan 要求 Vulkan 1.2 设备特性。`vulkan_probe.cpp` 在触及 ggml 的
> Vulkan 设备枚举前，通过 `vkGetInstanceProcAddr` 动态解析真实 Vulkan API，依次探测 loader
> 版本、`vkCreateInstance`、物理设备及其 `apiVersion` / `storageBuffer16BitAccess` /
> `timelineSemaphore` / `bufferDeviceAddress`，不满足时自动强制纯 CPU 加载，并把完整诊断
> 通过 `vulkan_diag` 显示在「后端信息」页；`llama_jni.cpp` 另通过 `dlopen("libvulkan.so")`
> 动态解析 3 个 Vulkan 1.1 入口点，保证 minSdk 26 可链接。

也可通过环境变量 `LOCALLLM_GLSLC` / `LOCALLLM_VULKAN` 传入。
Gradle 默认传入 `-DLLAMA_VULKAN=ON -DGGML_VULKAN=ON`，并由 CMake 将 `LLAMA_VULKAN` 映射到
commit `b11960` 实际生效的 `GGML_VULKAN` 选项；同时关闭 OpenMP、native 架构自动探测与 x86 专有指令，
在 `arm64-v8a` 启用 `armv8-a`（NEON 基线）。CMake 统一设置
`-Wl,-z,max-page-size=16384`，所有 `.so` 的 ELF LOAD 段按 16 KB 对齐，满足 Android 15/16
的 16 KB 页面大小要求；APK 内 `.so` 由 AGP 8.7.3 以 16 KB ZIP 对齐打包。

### 1.3 Android 环境

- Android Studio Ladybug+ / AGP 8.7.3 / Gradle 8.10.2 / JDK 17
- compileSdk 35, minSdk 26, targetSdk 35
- NDK 27.1.12297006 + CMake 3.22.1
- ABI：`arm64-v8a`（主）、`x86_64`（模拟器调试）

### 1.4 模型文件

推荐先用 ≤1B 或 Q4 量化的 GGUF 验证，例如：

- HuggingFace：`Qwen/Qwen2.5-0.5B-Instruct-GGUF` → `qwen2.5-0.5b-instruct-q4_k_m.gguf`
- 魔搭：`Qwen/Qwen2.5-0.5B-Instruct-GGUF`
- LFM3：`LiquidAI/LFM3-1.7B-GGUF` → `LFM3-1.7B-Q4_K_M.gguf` 或 `LFM3-1.7B-QAD-Q4_0.gguf`（约 1 GB，适合手机）。`LFM3-1.7B-BF16.gguf`（3.23 GB）虽已被 b11960 支持，但在内存较小的设备上仍可能因权重体积过大而加载失败，建议改用 Q4 量化。LFM3 推荐采样：`temp=0.1, top_k=50, top_p=1.0, min_p=0.0, repeat_penalty=1.1`。

应用内「下载/导入」页支持 HF 直连 / hf-mirror.com 镜像 / 魔搭 / 本地 SAF 导入，
带 HTTP Range 断点续传、大小校验、失败重试、并发上限 2、Wi-Fi/移动网络提示。

## 2. 编译

```bash
export PATH="/opt/glslc/usr/bin:$PATH"
export LD_LIBRARY_PATH="/opt/glslc/usr/lib/x86_64-linux-gnu:$LD_LIBRARY_PATH"
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（含 `arm64-v8a` 与 `x86_64` 的 `libllama_jni.so`）。
GitHub Releases 中已提供预编译的 `app-debug.apk`，可直接安装体验。

安装：

```bash
./gradlew installDebug
```

## 3. JNI 接口清单

`app/src/main/cpp/llama_jni.cpp` 仅实现以下 7 个方法，与 `LlamaEngine.kt` 一一对应：

| Kotlin external fun | JNI 符号 |
| --- | --- |
| `nativeInit(): Boolean` | `Java_com_local_llm_engine_LlamaEngine_nativeInit` |
| `nativeBackendInfo(): String` | `Java_com_local_llm_engine_LlamaEngine_nativeBackendInfo` |
| `nativeLoadModel(path, paramsJson): Long` | `Java_com_local_llm_engine_LlamaEngine_nativeLoadModel` |
| `nativeFreeModel(handle)` | `Java_com_local_llm_engine_LlamaEngine_nativeFreeModel` |
| `nativeGenerate(handle, prompt, paramsJson, callback)` | `Java_com_local_llm_engine_LlamaEngine_nativeGenerate` |
| `nativeStop(handle)` | `Java_com_local_llm_engine_LlamaEngine_nativeStop` |
| `nativeModelInfo(handle): String` | `Java_com_local_llm_engine_LlamaEngine_nativeModelInfo` |

`prompt` 为 JSON 消息数组（`[{"role":"user","content":"..."}]`），C++ 侧调用
`llama_chat_apply_template` 应用 GGUF 内置模板（无模板时使用通用回退），
随后完成 tokenize、`llama_batch`、`llama_decode`、采样器链与流式回调。
回调在通过 `AttachCurrentThread` 挂载的线程执行，并在结束时正确 `DetachCurrentThread`。

## 4. GPU 崩溃兜底链路

1. 加载前若 `nGpuLayers > 0` 且未标记崩溃，写入持久化 `pending_gpu_attempt`。
2. 若 `nativeLoadModel` 返回 0，标记 `gpu_crashed=true`，以 `nGpuLayers=0` 立即重试一次并弹出提示。
3. 若进程在 GPU 加载途中被驱动杀死，下次启动 `BackendProbe.recoverFromPendingGpuAttempt()` 自动写入
   `gpu_crashed=true`，避免反复触发驱动崩溃。
4. 设置页与后端信息页均提供「重置 GPU 崩溃标记」。

## 5. 图标与诊断

- 应用图标：`app/src/main/res/mipmap-anydpi-v26/ic_launcher*.xml`（自适应矢量图标，
  前景 `drawable/ic_launcher_foreground.xml`、背景 `drawable/ic_launcher_background.xml`、
  单色层 `drawable/ic_launcher_monochrome.xml`），另附 `mipmap-mdpi` ～ `mipmap-xxxhdpi`
  的全尺寸及圆形 PNG 兜底。
- 崩溃诊断：`App.kt` 安装 `CrashHandler`，未捕获异常（含原生崩溃前的 Java 栈）写入
  `filesDir/crash-last.log`，可在「设置 → 查看最近崩溃日志」中查看与清空。

## 6. 本地 API 服务（OpenAI 兼容）

入口：**设置 → 本地 API 服务**（`ui/server/ServerScreen.kt`），默认端口 `8081`（`AppPrefs.serverPort` 持久化）。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/` | 服务说明与接口列表 |
| GET | `/health` | 健康检查、模型是否已加载、上下文长度 |
| GET | `/v1/models` | 当前模型（OpenAI models 格式，无模型时返回 `local-llm`） |
| POST | `/v1/chat/completions` | 对话补全；`stream=true` 返回 SSE，支持 `stream_options.include_usage` |
| POST | `/v1/completions` | 文本补全；支持 `stream=true` |

实现要点：

- `server/HttpServer.kt`：基于 `ServerSocket` 的极简 HTTP/1.1 服务器（无第三方依赖），
  每个连接一个请求，流式响应使用 `Transfer-Encoding: chunked`，支持 CORS 预检与 chunked 请求体。
- `server/OpenAiApi.kt`：OpenAI 字段映射（`temperature` / `top_p` / `top_k` / `min_p` /
  `max_tokens` / `max_completion_tokens` / `stop` / `seed` / `presence_penalty` /
  `frequency_penalty`），`messages` 支持字符串或 `[{type:"text",text:"..."}]` 数组；
  `reasoning_effort` / `thinking_level` 可覆盖思考强度（`off` / `low` / `medium` / `high`），
  未传时沿用应用当前设置；输出侧的停止序列由 `StopFilter` 截断，不会泄露给客户端。
- `server/LocalApiServer.kt`：服务状态（`ServerStatus`）与最近 100 条请求日志（`RequestLogEntry`）的
  `StateFlow`，以及局域网 IPv4 地址枚举（跳过蜂窝 / VPN / dummy 接口）。
- `server/LocalServerService.kt`：前台服务（`foregroundServiceType="dataSync"`），保持进程与已加载模型存活；
  通知栏显示 `http://127.0.0.1:<端口>/v1`，并提供「停止」操作。
- `LlamaEngine` 新增全局 `genLock`：`generate` / `loadModel` / `unload` 共用同一把互斥锁，
  本地 API 请求、对话页生成、模型加载卸载按顺序执行，避免并发访问同一 KV cache。

> 安全提示：服务无鉴权，仅建议在可信局域网 / 热点使用；不要在公共 Wi-Fi 下开启。

调用示例：

```bash
curl http://127.0.0.1:8081/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}],"stream":true}'
```
