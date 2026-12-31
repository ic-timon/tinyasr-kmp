# TinyASR KMP 工程实施与验收计划

> 状态：已确认实施目标；工程验证尚未完成。GitHub Issues 是执行状态唯一来源。本文是 2026-12-30 的技术设计与验收基线，API、版本和平台支持仍需按关口验证；不代表 SDK 已可用。

# 1. 目标、边界与交付定义

**目标**：对 Telegram TinyASR 的 Rust 推理库提供一套类型安全、可取消、可释放资源的 Kotlin commonMain API。Android、JVM、Kotlin/Native、浏览器共享识别语义、结果类型、错误类型和模型管理策略；各平台只实现传输与宿主能力。所有识别在本地完成。

首个可用增量 v0.1.0 的候选范围是 Android、JVM/macOS ARM64 和 macOS Native：显式语言的文件/流式识别、词/字级时间戳、结束检测、模型缓存及 TinyLID 基础。包含独立可选 tinyasr-audio 录音模块在这些平台的对应验证，后续随 Apple、Linux、Windows 和浏览器逐步补齐。核心 ASR 始终可在不安装录音模块、没有麦克风权限的环境工作；录音模块单独公布平台支持矩阵。**版本号候选不等于发布授权。** v1.0 的必要条件是声明支持的目标全部通过实际运行和独立消费测试，不能以构建通过代替。

Phase 1 对 TinyASR 的能力逐项覆盖：文件模式、流式模式、上下文偏置、词/字时间戳、标点、TinyLID 自动选语种、VAD 驱动的段落和结束事件；TinyPar 段落模型以明确可选配置接入。独立通用 VAD 原始音频分段接口不是现成等价能力，另行评估，不能冒充 sherpa 接口。

**不在范围**：训练/微调新模型、改写 Rust 推理内核、自研有损音频编解码器、录音 UI/权限弹窗文案、系统级长期后台监听、通话录音/屏幕系统音频回环、TTS、唤醒词、说话人分离、降噪、服务端 API、跨句自动语种切换和模型全量分发。独立 tinyasr-audio 模块纳入前台麦克风采集、权限能力适配和显式本地 WAV 录音导出；宿主应用仍负责用户知情同意、系统权限声明、启动 UI 和前后台服务策略。核心无设备捕获或上传依赖。保留 sherpa-onnx-kmp 作为完整语音工具，不迁移其代码或破坏其 API。

交付物：可重现源仓库、公开 API 与兼容策略、ASR 与可选录音模块的各平台构建产物与校验摘要、示例、独立消费项目、基于真实录音的回归基线、CI、平台能力矩阵、逐端权限与录音集成指南、许可/第三方声明、版本说明。

# 2. 已验证的上游事实与待证假设

- 2026-12-30 检索到的 TinyASR 默认分支最新提交为 [c2e03f26442ab2e4b9e14c3919a85eede2f86d84](https://github.com/dkaraush/tinyasr/commit/c2e03f26442ab2e4b9e14c3919a85eede2f86d84)。当前 Cargo 版本 0.1.0、Rust edition 2024，公开 C API 版本 10。SDK semver 与 upstream Cargo/API/model format 三者独立记录。

- [C API](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/include/tinyasr.h) 明确要求每次识别一个语言；文件输入和实时输入都是 16 kHz mono Float32，合法值 [-1, 1]。返回 UTF-8 JSON 由对象持有、下次调用可能失效；每个对象不可并发操作。模型支持内存加载（复制）与文件流式加载；长期录音采用分片推理，不能在 wrapper 里重新拼成整段录音。

- 文件模式：tinyasr_file_new → push → 循环 next → finish → drain next → free。流式模式：tinyasr_session_new → push → finish → free。流式返回 partial、commit、replace、eou；finish 可能替换既有已确认词，必须正确处理，不得一律 append。

- [TinyLID header](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/include/tinylid.h) 可识别最前 30 秒的语音并按候选语种选择一个。无语音、低置信度和候选不足需分别处理。不是 code-switching。TinyPar 为可选分段模型，与 TinyLID 独立配置。

- [Cargo.toml](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/Cargo.toml) 表明可生成静态库，启用 c-api；无第三方 Cargo 依赖不代表无需系统库、标准库或链接器。上游 release profile panic=abort，不能承诺捕获所有 native crash。

- [上游 Web 构建脚本](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/web/build.sh) 采用 wasm32-unknown-unknown，有 SIMD128、relaxed SIMD 和共享内存多线程变体；多线程额外需要 nightly + rust-src。优先复用稳定单线程路径，不强加 Emscripten 或浏览器隔离头。

- 上游 [12 月 29 日 Apache-2.0 变更](https://github.com/dkaraush/tinyasr/commit/ded454fb883c967cbb970a866170ada4b7f85fc9) 与[官方模型卡](https://huggingface.co/TelegramMessenger/TinyASR)声明代码及模型 Apache-2.0，Silero VAD MIT。旧版 GPL 历史与 GPL 第三方 wrapper 不随 upstream 改许可而自动变化。候选模型 revision 0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239 来自已核实的 Android/Swift 参考项目；本次未能直接读取该 Hugging Face 固定 revision，G0 必须独立验证对应许可、下载实际文件、格式及摘要，禁止当作已验证。

- 现有 [TinyASRAndroid](https://github.com/cayde-6/TinyASRAndroid) 和 [TinyASRSwift](https://github.com/cayde-6/TinyASRSwift) 均采用 Apache-2.0 并使用相同 upstream pin；分别提供 Android AAR 与 Swift/XCFramework，可参考构建与资源所有权设计；不依赖它们的二进制，不直接复制旧 GPL 项目。[.NET 封装](https://github.com/mamadsaeed/Telegram.TinyASR.Net) 可参考多平台封装与模型选择；[Web Worker](https://github.com/SophiaShilkina/tinyasr-web-worker) 仅作行为参考（GPL）。

- [Kotlin/Native 主机与 Target 支持](https://kotlinlang.org/docs/native-target-support.html) 明示 linuxArm64 可作为 target 但 Linux ARM64 不是构建 host；mingwX64 是 Tier 3。分开记录 cross-build 和 real-device inference。不要为了达到矩阵全绿，再制造未实测的 ARM64 发布切片。

**待证**：本机和 CI 具体 toolchain 能否编译链接；Apple 真机运行、Linux ARM64 JVM 与 Native 独立路线、Android 32 位支持、Windows 工具链 ABI 对齐、Web Safari/移动端内存与 SIMD 兼容、TinyLID 对普通话/粤语的路由效果。所有这些在验证前只是待执行验证。

# 3. 工程架构及关键决策

**建议 D1：保持上游 C ABI，首先只做薄传输。** 不沿用 sherpa 的大而通用 C++ resource registry 或 flat option map；TinyASR 已有类型化句柄和稳定 C 函数。对 JNI 包装、cinterop 和 Wasm 出入口统一定义内部 EngineTransport 契约；仅在实际发现必须统一所有权或 ABI 的场景时增加小型 C 桥。不要替代上游推理。

```mermaid
flowchart TD
  A["应用 / 公共 TinyAsr Facade"] --> B["common domain: task orchestration / result reducer / model lifecycle"]
  I["宿主自有 PCM / 文件 / WebRTC"] --> A
  MIC["可选 tinyasr-audio · 前台 mic / WAV"] --> A
  B --> C["EngineTransport (internal)"]
  C --> D["JNI transport (共享)"]
  C --> E["Kotlin/Native cinterop"]
  C --> F["Kotlin/JS · Web Worker"]
  D --> DA["Android · arm64-v8a / x86_64"]
  D --> DJ["JVM Desktop · jvm target"]
  DJ --> DM["macOS · arm64 / x64"]
  DJ --> DL["Linux · x64 / arm64"]
  DJ --> DW["Windows · x64 / arm64 候选"]
  E --> EA["iOS · iosArm64 / iosSimulatorArm64"]
  E --> EM["macOS · macosArm64"]
  E --> EL["Linux · linuxX64 / linuxArm64 候选"]
  E --> EW["Windows · mingwX64"]
  DA --> G["Pinned TinyASR Rust C API"]
  DM --> G
  DL --> G
  DW --> G
  EA --> G
  EM --> G
  EL --> G
  EW --> G
  F --> H["Pinned TinyASR Rust Wasm exports"]
```

**Desktop target 明确区分两条路径：** KMP 的 `jvm()` 只需一个 Kotlin target，但 Windows、Linux、macOS 的 JNI 动态库按 OS/架构分别编译、打包和验证；Kotlin/Native 则分别声明 `macosArm64`、`linuxX64`、`mingwX64` 和待验证的 `linuxArm64`。Intel Mac 优先 JVM；Windows ARM64 为 JVM 候选，不虚构 Native target。Android 平板、iPad 与手机共用对应 Android、iOS target；Windows/Linux 平板共用相应桌面 OS/架构产物，不单独发一套 SDK。

| 桌面 OS | JVM/JNI 分发 | Kotlin/Native target |
|---|---|---|
| macOS | arm64、x64 | macosArm64；Intel 走 JVM |
| Linux | x64、arm64 | linuxX64、linuxArm64（待实测） |
| Windows | x64、arm64（候选） | mingwX64 |

所有目标均为规划候选，不代表现已支持；按 G2、G4 逐项取得真实推理与独立消费证据后再承诺。

**建议 D2：只在 commonMain 中实现通用状态机与 JSON 映射。** JNI/Native/Wasm 负责调用、串行化传递、复制返回值、错误采集和安全释放；不分别实现识别器、事件 reducer 或语言选择，避免 Android 和 Web 形成不一致的第二套行为。

**建议 D3：隔离模型与引擎。** 安装包默认不含 38 套模型。支持外部提供的 ModelSource（路径/已解压字节），提供可选下载与缓存组件。SDK 核心不强制网络。模型下载与推理严格隔离；只连接用户允许的源，校验 SHA-256，先写临时文件、校验解压结果并原子移动；失败时保持旧缓存，不默默换版本。网络失败仍能使用已存在且完整的模型。浏览器允许内存/持久缓存实现，不能假装原生路径可用。

**建议 D4：公开 API 以业务任务为中心，资源生命期由 SDK 托管。** 普通使用者只管理一个可 scoped 的 TinyAsr facade，通过转录、实时识别、语言检测完成任务；默认不需要看到 Model、Session 或 Worker。内部 model lease / FileSession / StreamingSession / LID / Worker 仍明确所有权，模型在子资源存在时不能被释放，每个 session 串行化 native calls。结束、取消或关闭 facade 时释放相应资源；长驻程序可显式预热模型、设定缓存预算并关闭 facade。取消不会抢占正在执行的 Rust 计算，需等待安全返回后释放。禁止把 native pointer、C JSON 或 JS 地址作为公开的使用契约。

**建议 D5：单模型会话与显式语言策略。** 上游每次识别使用一个语言；公开调用者可写 Language.Chinese / Language.English 或 Language.Auto（实际候选语码由配置/模型清单决定），也可传精确 LanguageCode 和 AutoLanguageOptions(candidates, threshold, fallbackPolicy)。短音频不足、无语音与低置信度给出明确结果，不默默选择英语。实时 LID 缓存有界开头 PCM，再对选定 pack 回放；缓存满或超出初始延迟预算时发出明确状态。自动选择不是自动 code-switching。

**建议 D6：核心输入是 PCM 流，不是多媒体播放器。** 核心要求 16 kHz mono Float32，并验证有限值、采样率及通道。tinyasr-audio 可选模块承担采集、声道混合、状态保持式重采样、帧拼装与显式 WAV 录音写入。MP3、AAC、Opus 解码仍由宿主或额外适配器负责。输出时间使用秒/Duration，中文按字符、英语按词，保留 join/边界标识以正确渲染空格和标点。

**建议 D7：单一无 UI ASR 主模块 + 可选 tinyasr-audio；运行时分发拆为平台产物。** 主模块面向 PcmSource/AudioInput，无麦克风、UI、音频设备库或平台权限依赖。tinyasr-audio 依赖主模块的公开音频契约，提供前台麦克风与录音输出；不会反向引入核心。只有模型下载组件或 Web assets 的分发独立确有收益时再拆其他模块。SDK 核心不引用 Compose、Android Context 或 Foundation 到 commonMain 的公开 API。

**建议 D8：Amper / Kotlin Toolchain 作为唯一主构建系统，优先采用 standalone 0.15.0 候选（不是旧版 Gradle-based Amper 插件）。** 使用 `project.yaml` 管理模块，`module.yaml` 声明明确 KMP targets、依赖、aliases、测试与发布；Kotlin 2.5.0 是该版本默认值，最终锁定版本以 G0 验证为准。

用一个仓库内的薄本地构建插件（`jvm/amper-plugin`）声明带 `@Input`/`@Output` 的 task，调用 Cargo、NDK/linker、Rust Wasm 构建脚本；上游编译、SDK 构建和发布保持分离。按 target/ABI 各自输出，不把 host 产物误放另一平台。Kotlin/Native 生成目标专用 `.def` 并使用 `generated.cinteropDefinitions`；JNI 库进入对应 AAR 的 `jni/<abi>/` 与桌面 native JAR 的指定位置；Web worker/Wasm 作为可追溯资源注入。Android 的生成 JNI 原生库接线、独立 desktop native JAR 的发布及跨 host 产物聚合不是仅凭文档就能保证的，须在 G0 先用小型可重现验证项目证明闭环。

Kotlin Toolchain 在 0.11 已支持自定义 cinterop，0.12 已支持多平台库发布；0.15 支持 Kotlin 2.5 和 KAR 消费，但尚不能发布 KAR，出版格式与跨 host 聚合需验证。使用传统 Maven KMP publication，先独立 Gradle 消费测试，因此不要求使用者也改用 Amper。若验证证明某条必要路径不可实现，先提交具体失败日志和替代接线方案，经审定才能使用窄范围 Gradle 发布辅助或改变主工具链，不维持两套完整工程。

资料：[0.15 版本说明](https://blog.jetbrains.com/kotlin/2026/12/kotlin-toolchain-0-15-kotlin-2-5-and-kar-format-support/)，[任务/资源/cinterop 注入](https://kotlin-toolchain.org/latest/user-guide/plugins/topics/tasks/)，[cinterop 官方文档](https://github.com/JetBrains/kotlin-toolchain/blob/main/docs/src/user-guide/advanced/native-interop.md)，[KMP 模块布局](https://github.com/JetBrains/kotlin-toolchain/blob/main/docs/src/user-guide/multiplatform.md)，[库发布](https://github.com/JetBrains/kotlin-toolchain/blob/main/docs/src/user-guide/publishing/libraries.md)。

# 4. 公共 API 草图（需通过 G1 样例审查）

以下只定义可观察语义，名称、类型和参数在G1 接口设计阶段冻结。使用 Kotlin Toolchain 0.15.0 的候选默认 Kotlin 2.5.0，并在 G0 解析、锁定兼容的编译器、JDK、Coroutines、Serialization、Android SDK/NDK 与 Rust 版本；不盲目使用 latest 或复用 sherpa 的 Gradle 版本目录。group 候选为 top.aporia.tinyasr，需核实 Maven namespace 验证归属。

### 首选：一句任务表达，不暴露底层资源层级

```kotlin
// 概念性用法，待 G1 编译验证，不代表现有 API。
// 默认只使用已校验的本地模型；联网由配置显式授权。
val result = withTinyAsr(config) { asr ->
    asr.transcribe(
        audio = pcm,
        language = Language.Chinese
    )
}
println(result.text)

// 流式：在资源 scope 内 collect，取消 scope 即停止输入并安全释放会话。
withTinyAsr(config) { asr ->
    asr.recognize(
        audio = microphone.audioFlow,
        language = Language.Auto
    ).collect { update ->
        render(update.text)
    }
}
```

### 公开 API 合同草图

```kotlin
interface TinyAsr {
    val capabilities: AsrCapabilities

    suspend fun transcribe(
        audio: PcmSource,
        language: Language,
        options: TranscriptionOptions = TranscriptionOptions()
    ): Transcript

    fun transcribeChunks(
        audio: PcmSource,
        language: Language,
        options: TranscriptionOptions = TranscriptionOptions()
    ): Flow<TranscriptChunk>

    fun recognize(
        audio: Flow<PcmChunk>,
        language: Language,
        options: StreamingOptions = StreamingOptions()
    ): Flow<RecognitionUpdate>

    suspend fun detectLanguage(
        audio: PcmSource,
        options: LanguageDetectionOptions
    ): LanguageDetection

    suspend fun prewarm(language: LanguageCode)
    suspend fun close()
}

// 一次任务使用 withTinyAsr(config) { ... }，finally 安全 close。
// 大量任务的应用使用 openTinyAsr(config) 取得长驻实例。
```

### 长驻 / 高级用法

```kotlin
val asr = openTinyAsr(config)
try {
    asr.prewarm(LanguageCode("zh"))
    // 多次 transcribe 或 recognize，共享缓存模型；
    // 调用者不持有模型/识别器/原生 handle。
} finally {
    asr.close()
}
```

低层能力如手动 push/finish、实时中途上下文调整或原始增量事件，需要有明确消费场景与实测，才作为高级可选接口开放，不进入所有用户的基本用法。公开层不应让用户为维护资源树而创建 Engine → Model → Recognizer → Session。

**公开结果与输入：** Transcript 包含 text、时间戳与 language 等结构化结果；RecognitionUpdate 是可直接驱动 UI 的当前识别状态，包含 revision、confirmed、draft、当前 text、EndOfUtterance 等通知。内部 reducer 处理 native partial、commit、replace、eou，词/字 join 与时间基准统一；上游 TinyPar 最后可能替换此前确认的文本，revision 和完整状态应如实反映。长录音通过 transcribeChunks 有界输出，不强制累积完整音频或每次复制整个转录文本；长流的状态使用可共享/增量存储，性能基准验证不产生随录音长度恶化的复制开销。若需要原始 native 事件用于调试，以明确的高级接口输出类型化 domain event，不令 UI 自己解析 JSON。

PcmSource/PcmChunk 使用 16 kHz 单声道 Float32 契约，前者可从已有 PCM、流等可重复或单次消费输入适配；文件容器解码由应用层提供。Flow 为冷流，每次 collection 创建独立 session；对于单次输入，第二次 collection 明确拒绝或要求新输入。withTinyAsr 的 scoped API 必须在 block 内消费 Flow；关闭后继续 collect 明确失败。取消/close 要保证停止输入，等待在途调用，finally 安全释放（必要时用 NonCancellable），不得误报已成功 finish。

AsrCapabilities / EngineInfo 可查询 SDK、上游 API、source revision、后端、可用 feature；内部 model registry 控制加载合并、缓存/内存预算和 lease，不默默自动下载未获配置许可的模型。异常至少区分参数非法、模型不受支持/损坏、无法加载、平台缺失能力、已关闭、协议错误及网络/缓存异常。协程取消遵守 CancellationException 语义，不包装成普通识别失败。

**验收样例**：普通一次性文件使用者只需一个 withTinyAsr 和 transcribe，即能从本地模型获得文本，无需手工创建/销毁模型或会话。实时调用者仅需 collect UI-ready 结果；自动处理 partial/replace/commit。长驻调用者能执行两次转录并共享模型、预热与缓存预算控制；取消、close、重开、无语音、真机资源释放均有证据。再用独立消费工程验证两种使用场景，明确不用 SDK 内部类型就能完成需求。

### 录音 API、数据面与权限合同（tinyasr-audio，G8）

公开麦克风输入与核心 ASR 解耦：统一 AudioInput 与已授权的明确启动边界，不让 asr.open()/loadModel()/detectLanguage() 自动访问设备。

```kotlin
// 概念草图：宿主在用户主动点击「开始录音」时申请或获得授权。
interface AudioInput {
    val format: PcmFormat
    val frames: Flow<PcmFrame>
}
interface Microphone : AudioInput {
    val state: StateFlow<RecordingState>
    suspend fun stop()   // 停止设备、排空缓冲，正常结束 frames
    suspend fun close()  // 幂等释放；异常/取消直接关闭，不偷偷重启
}
// MicPermissionState: Granted / NotDetermined / Denied / Restricted / Unknown
// 权限检查不得产生请求；请求授权使用显式平台操作或宿主 delegate。
// 只在明确授权、用户主动发起的 capture scope 内读取音频。
```

```kotlin
// 这是使用设计而非已运行的 API；按钮、权限解释、具体授权由宿主负责。
withMicrophone(micConfig) { mic ->
    asr.recognize(audio = mic.frames, language = Language.Auto)
        .collect { render(it.text) }
}
// Stop 触发 mic.stop() 并等待最终识别结果；Cancel 取消任务并清理。
// 已有 WebRTC/文件/自定义 mic：直接将其 PCM 流适配为 AudioInput。
```

**显式录音保存**：默认只实时识别，不把原始录音写磁盘、不自动存入媒体库、不上传。调用者主动提供 RecordingSink 和目标（首版 PCM/WAV）才录音保存；使用同一采集流分发给 ASR 与 writer，不再启第二路麦克风，不因保存 IO 阻塞采集。利用有界缓冲、正常停止时写完文件头/数据、失败时明确 partial/failed 并清理未授权临时文件。Android SAF、iOS document picker、macOS sandbox save panel、桌面应用指定可写目录或 Web 用户主动下载分别由宿主提供目标句柄；不要求一揽子文件系统权限。录音和转录的保存、导出、删除由宿主及用户选择。

**通用隐私/权限约束**：权限是宿主级能力和用户决定，而非 SDK 的布尔配置。权限预检查不能弹窗；Unknown 不等于 Granted，授权不等于设备可用。只有用户明确发起录音的调用允许平台提示；前台应用可以用平台权限机制或显式 delegate 申请，App 解释用途。SDK 不自动请求、重复弹窗、修改系统设置、添加后台服务、启动时采集、监听权限恢复自动重录；已有 AudioInput 不触发任何设备权限。权限拒绝/撤回、系统隐私开关、设备不可用、受限策略与系统中断分别报告。所有录音状态必须能回传宿主，宿主有责任显示录音指示、停止按钮及错误；SDK 无隐藏采集、遥测或原始音频日志。

**实时数据面**：平台回调或专用读取线程只拷贝进预分配、有界的单生产者单消费者 buffer（不调用推理、不等待 UI、不在回调里 start/stop/free）。转换线程按设备实际参数做 stateful resample/downmix→16k Mono Float32，输出 20–40ms 候选固定帧、单调 sample index 和 discontinuity。推理/录音 writer 各自消费有界分支；满载明确报告 overrun 并依策略中止/标注 gap，默认不能丢帧后把时间戳当连续，不能无限扩大内存。stop → 停设备 → 排空 → ASR finish 与 WAV finalize；cancel/interruption → 停设备 → 安全释放 → 报告终止原因，不伪造 final。所有临时和 underlying buffers 在 close、失败、拒绝权限后释放。

#### 平台敏感权限与采集差异

| 平台 / Backend | 宿主权限与用户操作 | SDK 实现与限制 |
|---|---|---|
| Android · AudioRecord | Manifest RECORD_AUDIO，API23+ 运行时授权；宿主 Activity/Compose permission launcher 在用户开始录音时触发 | 首版 AudioRecord 专用读取线程，验证实际输入 rate 与格式；区分 denied/disabled/silenced/dead object；拒绝后返回状态，不反复请求。默认前台录音，后台录音需宿主明确设计 Android FGS（Android 14+ microphone 类型、FOREGROUND_SERVICE_MICROPHONE 等要求、while-in-use 条件），SDK 不添加服务、不从后端/开机启动。录音到私有目录或用户选取 SAF URI，无 broad storage permission。 |
| iOS / iPadOS · AVAudioEngine | 宿主 Info.plist NSMicrophoneUsageDescription；iOS17+ AVAudioApplication 申请，低版本 AVAudioSession 兼容；用户可拒绝/在设置撤回 | 宿主管理 AVAudioSession 类别、mode、active 与其他音频会话协调；安装 input tap，基于实际 input format 转换。关注来电/Siri、路由变化、丢失输入、系统中断和退后台。默认不申请 background audio，不擅自激活/恢复 host 已关闭会话。导出由宿主 Document Picker。 |
| macOS · miniaudio / Core Audio（Native、JVM） | macOS TCC 由最终宿主 app/执行环境授权，签名/打包应用提供 NSMicrophoneUsageDescription；沙箱/Hardened Runtime 等适用情形声明 Audio Input entitlement (com.apple.security.device.audio-input) | 复用 capture bridge；宿主/CLI/JVM 的权限归属与 app bundle 分开测试，不用终端已授权替代真实 App 证据；权限拒绝、拔插、系统切换输入正确停止。目标由宿主 save panel/沙箱选择，不要求 Full Disk Access。 |
| Windows · miniaudio / WASAPI（Native、JVM） | Windows 隐私设置、设备与组织策略可能拒绝；有 package identity 的应用按需要声明 microphone DeviceCapability；普通 Win32 不套用 Android runtime permission | 调用 WASAPI shared capture；权限被禁/设备独占/设备删除需明确错误；不改注册表、组策略或隐私开关。若状态查询不足以区别原因，返回 Unknown/Underlying error。 |
| Linux · miniaudio / PulseAudio/ALSA（Native、JVM） | 无统一跨发行版弹窗；受用户 session、音频服务、设备访问和容器/Flatpak/Snap sandbox 约束；宿主配置其环境必要的最小能力 | 默认检测可用 backend，发布明确实际验证的发行版/后端，PipeWire 兼容层需实测；沙箱 portal/音频 socket 权限由宿主处理，不运行 sudo、不修改 chmod、音频设备组或全沙箱权限；设备/服务重启正确报错。 |
| Browser · getUserMedia + AudioWorklet | HTTPS/localhost 等安全上下文；用户对麦克风授权。iframe 还受 Permissions Policy，宿主需正确设置。AudioContext 恢复等须从清晰的用户手势流程发起 | 许可请求与打开 stream 可能是同一步，不伪装成无副作用的预授权。处理 NotAllowed/NotFound/NotReadable/Overconstrained、忽略授权弹窗、track mute/ended/撤回权限、页面后台/关闭。过期请求返回时立即 stop 新 track；关闭时 stop 全部本次取得的 track、disconnect 节点、释放自有 AudioContext/worker，不关闭宿主共享 context。默认无 SharedArrayBuffer 依赖；回调分批传 PCM，经独立 ASR Worker 推理。 |

官方依据：[Android 前台服务 microphone 类型](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Android 后台 FGS 限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) · [Android SAF 文件访问](https://developer.android.com/training/data-storage/shared/documents-files) · [Apple 录音授权](https://developer.apple.com/documentation/avfoundation/requesting-authorization-to-capture-and-save-media) · [Apple Audio Input entitlement](https://developer.apple.com/documentation/BundleResources/Entitlements/com.apple.security.device.audio-input) · [AVAudioApplication](https://developer.apple.com/documentation/avfaudio/avaudioapplication) · [Windows app capability](https://learn.microsoft.com/windows/apps/package-and-deploy/app-capability-declarations) · [Windows desktop privacy access](https://learn.microsoft.com/windows/client-management/manage-desktop-app-privacy-access) · [Flatpak sandbox](https://docs.flatpak.org/en/latest/sandbox-permissions.html) · [miniaudio manual](https://miniaud.io/docs/manual/) · [W3C Media Capture and Streams](https://www.w3.org/TR/mediacapture-streams/) · [W3C Web Audio](https://www.w3.org/TR/webaudio/)。

# 5. 目录和平台构建策略

候选目录是约束而非“先全部创建”清单：

```text
tinyasr-kmp/
  README.md, LICENSE, NOTICE, AGENTS.md
  project.yaml, kotlin, kotlin.bat        # 固定 Kotlin Toolchain 版本
  rust-toolchain.toml, upstream.lock
  docs/{design.md,platform-matrix.md,status.md,testing.md,audio-capture.md,adr/}
  tinyasr-kmp/module.yaml
  tinyasr-kmp/src/                        # 逻辑上的 commonMain
  tinyasr-kmp/src@jvmAndAndroid/          # 自定义 alias，JNI 公共代码
  tinyasr-kmp/src@jvm/                    # 桌面 native loader
  tinyasr-kmp/src@android/
  tinyasr-kmp/src@native/                 # 公共 cinterop 实现
  tinyasr-kmp/src@js/                     # Web transport
  tinyasr-kmp/test/, test@<platform>/
  tinyasr-kmp/cinterop@native/            # .def 模板 / include
  tinyasr-audio/module.yaml            # 可选录音模块，依赖核心音频契约
  tinyasr-audio/src/, src@<platform>/, test/
  native/audio/                         # 桌面 miniaudio capture bridge
  web/audio-worklet/                   # 浏览器采集，与 ASR worker 隔离
  build-sources/tinyasr-build/            # module.yaml / plugin.yaml / Kotlin tasks
  native/jni/                            # JNI 薄包装
  web/worker/                            # worker + wasm assets
  scripts/{fetch-upstream,prepare-models,build-native,package,verify-release}
  samples/{jvm,android,apple,web}/        # 独立 module.yaml
  tests/fixtures/                         # 许可清晰、短 PCM、manifest
  .github/workflows/
```

平台发行候选：

- Android：使用 cargo-ndk 或明确 NDK linker 构建 aarch64-linux-android、x86_64-linux-android，静态 Rust 库链接为 JNI .so，AAR 发布。minSdk 23 候选（参考已实测的另一封装）。16 KiB ELF alignment 以及 APK/AAR 原生库声明单独核实。32 位 ABI 不列为默认支持，后续有真实测试才入表。

- JVM Desktop：复用相同 JNI 源，按 host arch 加载 .dylib/.so/.dll。macOS ARM64 先做端到端；Linux x64/arm64、Windows x64、Intel macOS 都需独立打包 + 对应真实运行证据。不要把 Java 主包和所有 native 平台打进一个大包。native asset loader 严禁无验证向临时路径覆盖或静默错误架构回退。

- macOS/iOS Native：用 Rust 静态库和 cinterop；Apple targets macosArm64、iosArm64、iosSimulatorArm64。链接必要系统 framework/library 实测确认。iOS 真机与 simulator 分别记录；不会因模拟器通过就宣称真实设备推理通过。XCFramework 如有 Swift/ObjC 消费需求再加，KMP 必须先证明 klib 消费方式。

- Linux Native：linuxX64 先验证；linuxArm64 先用受支持的 host 交叉编译，真实 ARM64 机器上运行相同 fixture，未通过就只保留 JVM/JNI 或标为实验，不上稳定发布。

- Windows Native：mingwX64 对照 Rust GNU 工具链与 Kotlin/Native 链接器，避免任意混用 MSVC ABI；JNI 可单独使用合适产物。Windows ARM64 若有需求先验证 JVM 与 Rust target 可用性，不承诺 Kotlin/Native。

- Browser：Kotlin/JS + Web Worker 通过独立 Rust Wasm module 使用 C export 和 wasm allocation。先 SIMD128 的稳定单线程，运行时 feature detection；relaxed SIMD 或多线程优化是后续独立项。没有 cross-origin isolation 时不依赖共享内存；不支持 SIMD 的浏览器要返回明确不支持、不能长时间假卡住。Kotlin/Wasm 包装作为独立选项，必须证明实际消费后再承诺。

平台矩阵证据分六级 P0 无证据、P1 编译、P2 打包/链接、P3 合同测试、P4 真实模型推理、P5 外部独立应用消费。对已声明支持的稳定平台至少需要 P4/P5，真实 iOS/ARM64 的缺失不能被模拟器结果覆盖。

# 6. 具体工单与依赖关系

总计 **50 项**，分 G0 至 G8（含 G8 录音与权限专项 8 项）。每项只做可独立验证的最小变更。初始状态均未实施。完成必须记录 commit、命令、环境、真实结果和证据；下面每条“验收”即关闭门槛。遇到不成立的假设先标阻塞，不增加未授权范围。

## G0 · 固定事实与工程骨架（5 项）

- **G0-01 仓库基线**：核对远程为空与当前本地工作目录，确定新的独立 checkout；读取必要已存在 repo 指南。验收：记录 owner/remote、工作分支、Git 状态，无改其他项目。

- **G0-02 上游锁定与许可**：固定 commit、API v10、源文件摘要、Rust 依赖；独立核实模型 revision、Silero/TinyLID/TinyPar 许可证及第三方 NOTICE。验收：lock + 第三方清单；禁止发布许可未核实的文件。

- **G0-03 可复现工具链与 Amper 可行性门槛**：固定 Kotlin Toolchain 0.15.0 候选、Kotlin/JDK/Rust/Xcode/NDK 与 CI 环境。用最小临时 KMP lib（stub C 函数和最小 worker，不写识别业务）验证本地插件能触发 Cargo/Clang、目标专用 cinterop、Android AAR JNI 正确打包、JVM native JAR loader、Web 资源注入、Maven Local publication 与独立 Gradle/Kotlin Toolchain 消费；检查跨 Windows/Linux/macOS runner 产物聚合和重复输出风险，无法实测的 host 单独标阻塞。验收：交付真实命令、产物清单/检查及成功/失败证据，且清理后可重复执行。先确认可构建并可消费，再冻结主工程工具链。

- **G0-04 模型/音频 fixture**：核实普通话、英语、粤语各模型、语码、格式、来源及摘要。选择最短许可明确的公开真实 fixture、参考文本、静音，必要时自行录制另经授权。验收：manifest 可校验，fixture 不含私有录音，测试可非网络重复运行。

- **G0-05 工程文档与目录**：README、LICENSE、NOTICE、AGENTS、ADR、status、版本 lock、最小 Kotlin Toolchain KMP（project.yaml、module.yaml、src@target、test）和经 G0-03 验证的本地构建插件骨架。验收：kotlin build/test 可运行，无假平台声明；批准后提交首个可审查增量。

**G0 通过条件**：上游源和模型均可追溯、依赖能重现、没有许可未决问题。依赖：用户审定计划与必要访问。

## G1 · 原生参考实现与 API 合同（6 项；依赖 G0）

- **G1-01 Rust/C reference smoke**：在 macOS ARM64 cargo build --release --features c-api；直接调用 tinyasr_version/load/file/session/LID。验收：用 pin 实际取得文本、词时间戳及完成事件；记录内存与速度原始值，作为 wrapper 基线。

- **G1-02 契约设计**：以任务优先的 TinyAsr facade、withTinyAsr/openTinyAsr、transcribe/transcribeChunks/recognize/detectLanguage 为主，拟定 PcmSource、Language、Options、Result、UI-ready RecognitionUpdate、capabilities 和可选预热/缓存控制。验收：一次性调用、Compose 式 Flow collect、长驻复用三个独立消费样例；普通调用无需 Model/Session/Worker 或原生 handle，无平台类型泄漏；保留必要高级控制但不强迫普通用户使用，评审后再冻结 API。

- **G1-03 事件协议**：用 reference 的 JSON 真实样本和边界 fixture 实现 commonMain parser/reducer；区分 commit/partial/replace/eou，支持未知字段的兼容策略。验收：黄金事件序列回放、句尾 replace、重复 partial、join/render 与中文字符时间戳断言。

- **G1-04 Transport contract**：内部定义 create, push, next, finish, close, info，模拟 transport。验收：fake contract tests 能验证异常和结果、不需要模型或环境。

- **G1-05 状态、错误与取消**：定义 ready/running/finished/closed、close/finish 重复与并行行为；每个对象操作串行。验收：异常路径无裸指针暴露、取消和 closing race 全覆盖。

- **G1-06 PCM 输入边界**：16k/mono/f32 有限值校验、空块行为、时间基准、块大小无关性。验收：合法流正确、NaN/错误采样率明确失败、重复 chunk 不重复提交。

**G1 通过条件**：真实 C 基线可重复；API 语义和生命周期足够明确，可以据此实现平台传输。公开 API 冻结前由负责人审查。

## G2 · JVM/macOS 与 Android 首批真实可用（7 项；依赖 G1）

- **G2-01 Native 构建脚本与 Kotlin Toolchain 插件接线**：由声明式 task 根据固定 commit/toolchain/target/ABI 生成静态 Rust 库和必要中间产物，校验 exported symbols 与缓存键，向平台编译/打包注册正确输出；不在编译 task 内发布。验收：清理后可重建，构建环境和依赖完整，变更输入能正确失效，避免跨目标串包。

- **G2-02 JNI 薄桥**：建立 model/file/session/LID JNI 调用层，及时复制所有 native-owned JSON；验证 handle、缓冲及异常转换。验收：异常、close、finish、复用模型可测，JNI 无业务逻辑分叉。

- **G2-03 JVM macOS ARM64**：链接 .dylib、自动架构选择和安全加载，包产物不包含模型。验收：JVM 独立 Gradle/CLI 应用用同一夹具运行两种 ASR、LID，未装 Rust 的消费端也可用。

- **G2-04 Kotlin/Native macOS ARM64**：cinterop 定义与 native wrapper，验证静态链接和错误码。验收：common contract + reference 同音频输出 + 外部小 KMP 应用实测。

- **G2-05 Android AAR 构建**：arm64-v8a、x86_64，NDK linker、native symbols、16KB 对齐、minSdk 候选 23。通过 G0 验证的 Toolchain 接线将每个 .so 打入 AAR 的 jni/<abi>/，而不是普通资源目录。验收：反查实际 AAR 两 ABI、独立 sample 消费，不仅 build 成功。

- **G2-06 Android 实际运行**：模拟器 x86_64 + 可用 arm64 真机（没有即标阻塞），固定真实文件和直播流。验收：文本/时间戳/事件、取消、关闭、前后台资源稳定；模拟器不替代真机。

  **维护者 2026-12-31 13:46 UTC+08 批准的验收方向**：同设备以独立 C 与实际 JNI 的完整 V2 调用/事件链严格一致为 transport gate；跨平台另设多语种真实语料与人类参考的 CER/WER、时间戳对齐覆盖率/误差、partial/EOU/事件顺序和 tail 量化验收，不把 Mac 模型输出视为人工真值。具体语料、分层、指标阈值与 holdout 方案仍须另行审定；在此之前保持原严格 cross-host comparator/阻塞结果，不把已观察到的粤语文本差异或时间差变成通过，也不改 CI 或解锁依赖。实际 arm64 真机及 x86_64 模拟器仍必须运行。见 [跨平台量化验收草案及现有历史证据](evidence/G2-06-quality-protocol.md)。

  **2026-12-31 14:01 UTC+08 标定目标**：维护者批准先按 en/zh/yue 每种语言 ≥120 条独立语句、≥20 个已验证 speaker、≥100 条无语音候选，clean WER/CER 15%/15%/25%、noisy 25%/25%/35% 作标定目标，时间/事件/静音分别核验；正式阈值与 holdout 审定仍待标定结果，目标不是现行通过线。先核实公开来源及逐条许可、身份/会话与语料分布、成本；FLEURS 现有 dev metadata 可供小规模读语音标定准备，但没有 speaker/session、声学条件或人工时间标注，不能当作代表性 holdout。新资产/下载须另授权，#19 真机与原严格 comparator 保持。见 [语料预注册与取得方案](evidence/G2-06-corpus-prereg.md)。

  **2026-12-31 14:30 UTC+08 最新维护者决定（取代上述规模/阈值标定方向）**：重点回归 SDK，本阶段及以后发版不要求扩大 ASR 语料、120/20/100 标定规模、跨平台 WER/CER 阈值或大规模质量 benchmark；先用少量已有锁定 fixture 实测。原差异证据/诊断工具保留为可选分析，不算通过，也不再设为发布前置条件。#19 仍需真实 Android arm64 真机和 x86_64 模拟器、同设备 C/JNI 完整 V2 严格并验证任务生命周期；不能以 Mac 代替。

- **G2-07 小型开发者样例**：外部录音/PCM 输入，示例仅负责平台采集或解码；SDK 不依赖 UI。验收：使用少量公开 API，无须进入私有实现；Kotlin Toolchain 工程和独立 Gradle 消费项目均能用本地发布产物在干净环境集成。Mac ARM64 JVM/Native 已验证平台子项可先行独立验收并启动 #24 开发；Android 对应 #19/#22 关口仍需完成才可关闭完整工单/发布该目标。

**G2 通过条件**：Android、JVM/macOS ARM64 与 macOS Native 的真实行为通过；构建/包装证据分开。此时可由负责人决定是否形成首个 preview。

## G3 · 模型管理及完整 ASR 功能（6 项；依赖 G1/G2，可在已验证平台并行做无冲突项）

- **G3-01 ModelStore 核心**：本地路径/字节、model revision、语言清单、hash；不含强制下载。验收：离线安装、损坏和版本不匹配明确报错。

- **G3-02 可选下载与缓存**：流式 gzip 解压、临时文件与原子完成、跨并发去重，固定源与哈希。验收：断网、半下载、错误哈希、磁盘满、重复下载、取消后重试不污染原缓存。

- **G3-03 TinyLID**：加载和候选限制、置信度/无语音返回、VAD 接入。验收：普通话、英语、粤语 fixture 与无语音反例；阈值策略公开可配置，不静默选择错语种。

- **G3-04 自动语言识别流程**：文件开头有限读取和实时 buffer 回放；选择一个 pack，语码以实际清单为准。验收：复用同一录音且不丢起始音，内存/延迟有上限，失败策略有测试；混语识别不宣传为已支持。

- **G3-05 TinyPar/上下文偏置/结束检测**：可选 TinyPar 与 tinyasr_set_context 映射到通用 API；默认不改变内容，保留原始词。验收：上下文设置/清除、finish replace、结束事件在开启与关闭模式行为明确。

- **G3-06 基准与稳定性**：短/长静音、不同 chunk、长录音、持续多轮模型/会话、取消/并发。验收：相同后端同输入与参考推理结果一致；输出不丢尾、不重复；记录常驻/峰值和热/冷延迟，发现回归则修复或有明确例外。

**G3 通过条件**：模型和资源生命周期可交付；核心功能在至少 G2 P4 平台通过。可准备 v0.1.0，但发布仍需授权。

## G4 · Apple、Linux、Windows 扩展（7 项；依赖 G2 + G3 行为稳定）

- **G4-01 iOS arm64 + simulator arm64**：构建 Rust Apple targets、KMP cinterop、静态链接；系统工具链 pin。验收：Simulator 实测，实体 iPhone 实测另单独标记；独立 iOS Sample 可链接。

- **G4-02 Apple 分发**：测试 Maven KMP publication/klib 及真实私有消费，决定是否附 XCFramework（不是默认依赖）。验收：产物只含目标 slice、部署版本声明明确、模拟器/设备结果区分。

- **G4-03 JVM Linux x64/arm64**：使用对应 native libs，核实 glibc 下限与 JNI 依赖。验收：两个真实 arch 均执行 fixture、错误架构有明确错误；不能仅检查符号。

- **G4-04 Native Linux x64**：cinterop 链接并执行相同测试。验收：同音频/输出/生命周期一致；记录 dynamic/static 链接与 ABI。

- **G4-05 Native Linux ARM64 可行性**：在受支持 host 交叉编译，并在真实 ARM64 机器上执行，不改变原生测试标准。验收：P4/P5 才列稳定；没有可用硬件标阻塞，JVM ARM64 不受影响。

- **G4-06 JVM Windows x64**：生成 JNI DLL，验证 Windows loader 与系统运行库。验收：普通用户环境独立 JVM sample，ARM64 仅在有目标/测试时另行支持。

- **G4-07 mingwX64 Native / Intel Mac**：独立验证 GNU 链接、Kotlin Native 目标支持与 ABI；Intel Mac JVM 包候选。验收：对应物理/原生 host 真实运行；未测或已弃用 target 不发布为稳定。

**G4 通过条件**：每个平台单独 P4/P5 后才加入支持表；不让低价值未知目标阻塞已验证目标。v0.2.0 候选。

## G5 · WebAssembly 与 Worker（5 项；依赖 G1-03/04，G3 模型契约）

- **G5-01 Rust Wasm build**：采用上游 web/wasm source，稳定 Rust + wasm32-unknown-unknown + SIMD128，记录导出/导入；无额外推理依赖。验收：fresh build 产物可校验，浏览器实际 instantiate 且 API v10。

- **G5-02 Worker 协议**：请求 id、handle id、error、events、copy/transfer PCM、生命周期、worker failure。验收：阻塞运算离开 UI 线程；finish/取消/close 及 worker 终止可观测；分离普通协议错误与 fatal trap。

- **G5-03 模型缓存/内存**：加载文件或 bytes，按浏览器能力使用持久缓存，避免反复复制巨型缓冲，处理 wasm memory growth 的 view 失效。验收：相同模型冷/热加载、破损缓存、用户清理、长期流式不会无界增长。

- **G5-04 Kotlin/JS integration + 消费样例**：浏览器入口和 typed API 接线；Web 使用真实 FLEURS/许可 fixture，站点无需上传音频。验收：Chromium + Apple Safari/移动端（有条件）实测；不支持 SIMD 返回可解释错误，录音不是必需测试输入。

- **G5-05 性能增强与兼容**：可选 relaxed SIMD、multithread wasm；能力侦测、共享内存隔离、nightly 工具链、降级单线程；Kotlin/Wasm interop 可行性单独证明。验收：明确优先级，单线程基线始终可用；性能提升需实测，故障不得退化为静默错误。

**G5 通过条件**：至少一个目标浏览器完成独立应用真实推理，并覆盖不支持能力和 worker 失败；不把浏览器 WASM 推理等同于 Kotlin/Wasm target。v0.3.0 候选。

## G6 · 质量、CI、发行工程（4 项；依赖各阶段的相应 P4 结果）

- **G6-01 多平台验证矩阵**：CI 分 commonTest、编译、产物检查、真实 inference；依 CI 环境可用性对 Apple、Android、Windows、Linux、Web 分流。固定 actions、toolchains、cache key；integration fixture 缺失算阻塞/失败不算跳过成功。

  **v0.1 Mac 验收基准（维护者 2026-12-31 13:31 UTC+08 批准）**：以固定本机 macOS ARM64 27.2.1（26B131）/Xcode 27.2（27B52）及既有锁定工具链、原生归档认证为 Mac 验收环境，不以 GitHub Hosted Mac 通过作为本机已验证开发的额外前置条件。真实 commonTest、生产编译、工件/认证与同模式参考 inference 的标准不变，各项必须有当前 commit 的实际通过证据；JVM 和 Native、公开独立消费、录音/权限等各自关口不能互相替代。Hosted Mac CI 保留为独立后续验证目标，现仍阻塞，#20 保持打开，不能标记 CI 已通过；不改构建/认证规则、Actions 配置或依赖解锁条件。Android 真机 arm64、真实 x86_64 模拟器及同设备 C/JNI 严格验收、其他平台与 G6/G8 剩余发行门槛均不变。见 [Mac 本机验收证据与 Hosted 区分](evidence/G6-01.md#owner-approved-v01-local-mac-baseline)。

- **G6-02 发布工件清单**：每平台 native 包、AAR、KMP metadata/klib、Web assets；SHA256SUMS、许可和版本关联。验收：missing/wrong-arch/ABI/version 都拒绝生成 release manifest；不误将模型字段打进 SDK。

- **G6-03 Maven 消费与公开 API**：namespace 归属验证、Kotlin Toolchain publish mavenLocal、KMP common/target metadata/POM/cinterop、签名和 staging 验证；证明多 host 聚合清单无遗漏/同版本多次覆盖，KAR 发布暂不启用。验收：独立 Gradle 和 Kotlin Toolchain 消费者无需 Rust/NDK 编译引擎，JNI/Native/Wasm 包含实际需要的运行时，sample 不访问私有 helper；未获授权不发布公共 registry。

- **G6-04 证据与门槛汇总**：状态表、已知缺口、性能基线、外部消费记录、versioning/CHANGELOG、迁移示例。验收：每条支持声明可关联 run/报告；负责人批准 release 内容、版本与目标发布地后才执行发布。

## G7 · 维护与后续（2 项；依赖首次可用版本）

- **G7-01 Upstream 升级策略**：独立审查新 revision 的许可证、ABI/API/model format，重跑模型测试；记录兼容矩阵。验收：旧 lock 可重现、不自动升级、不自动发布。

- **G7-02 范围外增强评审**：评估独立 VAD、重采样/音频容器支持、语言切换策略、更多 ABI 与 Kotlin/Wasm。验收：必须有明确消费场景、可测需求与成本收益，先写 ADR，再决定开工。

## G8 · 跨平台录音与隐私权限专项（8 项；依赖 G1 PCM 契约及对应 ASR 平台）

- **G8-01 AudioInput 与权限/状态合同**：独立 tinyasr-audio，核心 only PCM，定义 withMicrophone、开/停/关、状态、显式权限 delegate 与后端 capability。验收：无 permission-only 通用假象；未开始录音不访问设备；已有 PCM、无麦克风的 server 仍可消费核心；拒绝后不自动重试。

- **G8-02 Data plane 与录音 sink**：预分配有界 ring buffer、状态式重采样/downmix、PCM frame 序号/断点、可选本地 WAV sink。验收：48k/44.1k →16k、不同 frame size、慢消费者、buffer overrun、磁盘写入中断、明确 stop vs cancel；默认不写原始录音、不上传。

- **G8-03 Desktop shared bridge**：固定 miniaudio revision 和许可证，C capture bridge + JNI/cinterop 复用，分别验证 macOS CoreAudio、Windows WASAPI、Linux PulseAudio/ALSA，JVM 和 Native 同一规则。验收：每个 OS/arch 真实采集，TCC/隐私策略/音频服务/设备拒绝和拔插反例；相应 backend 的 P4/P5 单独记录。

- **G8-04 Android**：AudioRecord、宿主 runtime 请求适配、状态/mute/device routing、读取线程与退出。验收：API23+ 及当前 Android 上授权/拒绝/永久拒绝/权限被撤回/隐私开关、取消和后台切换；前台默认，不引入背景麦克风 FGS 或 broad storage permission，若宿主需 FGS 单独文档。

- **G8-05 iOS / iPadOS**：AVAudioEngine tap、权限 API 按 OS 版本、宿主 AVAudioSession 类别/激活、路由变化与中断。验收：实际 iPhone/iPad 或可用物理设备（缺失标阻塞），麦克风钥匙/权限拒绝/撤回、来电、耳机插拔、App 生命周期，正确恢复 host 资源而不是自动录音。

- **G8-06 Web**：从用户操作发起 getUserMedia、AudioWorklet、音频 buffer 传送与独立 ASR worker；浏览器权限/HTTPS/iframe、不可用设备、Safari/移动端恢复策略。验收：明确允许/拒绝、权限弹窗悬挂后 cancel、track ended、page visibility/navigation、录音结束所有 track 关闭、无 isolation 仍可运行。

- **G8-07 隐私与异常统一测试**：权限撤回/系统静音/设备忙/断连/中断/用户取消/双实例、模型异常导致录音及时停止；核对无隐藏采集、无原始录音日志、无默认落盘、关闭后权限指示终止；测试授权麦克风必须由人明确触发，CI 无麦克风走合成 PCM，不伪造物理设备结果。验收：各平台权限矩阵逐项记录，正常 stop 完成 ASR tail 和 WAV，取消不误报成功；证据不含私人录音。

- **G8-08 发行与文档**：每个 audio target 独立包和 clean consumer，按平台文档提供声明、权限调用、前后台限制、WAV 导出及恢复示例；Android/iOS sample 只在用户主动操作后调用，desktop/Web 复用统一 API。验收：单独依赖 core 无录音库或权限声明；依赖 audio 满足权限引导、开停录音、实时转录或单纯录音、明确可选保存；所有宣称支持目标的真实录音证据可追溯，并进入 G6 发布清单。

**G8 通过条件**：录音权限与设备能力不因 ASR 能运行而自动被视为通过。每个目标录音、ASR 可分别声明能力；仅用户授权前台捕获，录音保存需明确 sink。发布音频模块的某平台前，其对应 G8-03/04/05/06、G8-07、G8-08 P4/P5 必须通过；未验证的标实验或不分发。

G0–G8 顺序：G0 → G1 → G2 → G3；G8-01/02 可在 G1 PCM 接口冻结后实施，G8 各平台在对应 ASR 目标可用时接线验证，Mac/Android 首批、iOS/Linux/Windows/Web 随 G4/G5。G4/G5 可按共享契约独立前进；G6 持续补齐 core/audio 的独立证据和发布门槛；G7 不阻碍首个可用版本。

# 7. 测试矩阵与发布门槛

维护者当前优先准备 **v0.1.0-alpha.1 本地 core 候选**，范围、有限检查清单见 [ROADMAP](../ROADMAP.md#alpha1-候选范围与检查清单)。Mac ARM64 JVM/Native 为初始候选；Android ARM64 模拟器普通 SDK 实测仅作初步候选评估，iOS Simulator 与固定上游 Chromium Wasm 为开发预览。录音、未测目标及未通过工件不纳入初始分发。该优先级不改变 #19/#25/#41/#46 等原工单验收或发行关口，也不授权 tag、公共发布或模型上传。

**不可替代真实推理的测试层**：T0 commonTest（纯逻辑与 fake）→ T1 C/JNI/cinterop/Wasm 边界合同 → T2 真实推理（相同 PCM, 同一模型 SHA，和 C reference 对照）→ T3 packaging/clean consumer → T4 手工设备/长时稳定。CI 只报告实际执行的层级。

关键用例：

- 对正确 PCM：同一 pin 的 C reference 与 KMP file/stream 各自对照；同一模式比较文本/token、顺序、timestamps（容差在 G1 基线冻结），不拿 file 模式强行和 streaming partial 对等。

- 空输入/静音/低音量/背景噪音、错误 PCM 值/采样率、错误语言、缺少/损坏模型、API mismatch、重复 finish/close、错误调用顺序、快速打开关闭、多个 session、cancel in-flight。不得 crash 或泄漏资源；安全处理 C API 的 NULL 和 Rust abort 的边界不同。

- 末尾短语音和非帧对齐 chunk、暂停/恢复/结束，partial→commit→replace 的状态，拼接、标点、中文、英文字、段落、实际样本里的语音起止时间。保存失败最小可重现 fixture。

- 模型缓存下载中断、校验失败、被清理、并发请求、断网后依然识别；不把自动下载变成推理必需。

- 许可证与产物依赖检查，AAR/so 对齐、Apple slice、JNI library path、Wasm headers/exports，独立项目只用 public API 和发行工件进行测试。

- 准确率：普通话与粤语用 CER、英语用 WER；混合语言单独报告。和参考 C 同模式、同模型、同样本；ASR 引擎本身正确率先记录，不宣称一定超过 sherpa。后续 A/B 比较 sherpa 必须冻结模型、设备、采样、线程、文本规范化和样本列表。

- 性能：冷模型加载、首个 partial、末词到达、end-of-turn 延迟、总处理时长/音频时长（RTF）、峰值内存、连续 100 次会话和 1 小时长录音。G1 建立绝对基线与环境；建议同后端同音频的 wrapper 额外耗时不超过 reference 耗时的 10%（噪声过大时先稳定测量），真实设备 streaming RTF < 1 是实时能力底线。延迟/RSS 的设备依赖阈值由实测后冻结，不以宣传数字作为 CI 门槛。泄漏评估要区分分配器保留与真实持续增长。

- 发布停止条件：模型/许可/SDK ABI 不一致；声明平台未完成真实 ASR 或宣称的录音能力未完成实测；丢失或重复最终结果、资源泄漏、进程崩溃、初始化阻塞、未经用户发起采集、取消后麦克风仍活跃、拒绝授权仍尝试录音、默认落盘/上传、清洁消费者无法直接调用；产物缺失或版本/hash 不对应。阻塞时先保定位，不通过减少测试偷偷绿。

证据模板：工单 ID｜commit SHA｜host/OS/arch｜工具链｜model/fixture SHA｜命令｜期待｜实测｜失败或未测｜证据链接｜结论。每次阶段关口给出“已验证、未验证、阻塞、风险与下一工单”，而非“全部完成”。


# 8. 决策与变更控制

已确认目标为独立 KMP SDK、薄平台传输、任务式 Kotlin API、Amper/Kotlin Toolchain 单一主构建系统、offline-first 和独立可选录音模块。所有关键假设由 G0/G1 的验证结果确定；公开 API 冻结、主工具链替换、许可、平台支持承诺及外部成本变化须经维护者审查并记录 ADR。不得因为某端未测试而声称已支持。

执行、证据、发布边界参见 [ROADMAP](../ROADMAP.md) 与 [CONTRIBUTING](../CONTRIBUTING.md)。每个工单须有可核验的合并提交或独立证据；候选版本不代表发布授权。
