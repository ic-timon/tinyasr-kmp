# Roadmap & milestones

当前：**v0.1.0-alpha.1 本地 core 候选**已实际生成并通过 Mac ARM64 独立消费，Android ARM64 模拟器 core 已有补充实测。实际发行尚未批准。查看 [GitHub Milestones](https://github.com/ic-timon/tinyasr-kmp/milestones) 和 [Issues](https://github.com/ic-timon/tinyasr-kmp/issues)。技术设计见 [实施计划](docs/plan.md)。

## 阶段关口（以证据而非日历推进）

| 里程碑 | 退出条件 | 主要依赖 |
|---|---|---|
| G0 Foundation | 上游/模型许可与 lock、构建及发布可行性、fixture、最小骨架 | 无 |
| G1 Reference & API | C 真推理、common API 样例评审、事件与资源合同测试 | G0 |
| G2 First platforms | Mac ARM64 JVM/Native、Android 真推理、独立消费 | G1 |
| G3 ASR completeness | 模型、LID、TinyPar、流式和稳定性 | G2 |
| G4 Desktop & Apple | iOS、Windows、Linux 逐端真实推理和独立消费 | G2/G3 |
| G5 Web | JS+Wasm Worker 真浏览器推理和独立消费 | G1/G3 |
| G6 Quality & Release | CI、工件、Maven 消费和发布候选审核 | 对应阶段 |
| G7 Maintenance | 上游升级及范围变化的审查制度 | 首个可用版本 |
| G8 Audio & Privacy | 独立录音 API/实现；逐端真实录音、权限、生命周期及 WAV 验证 | G1/各目标 |

G8 不后置：G1 PCM 合同冻结后先实现 G8-01/02，随后按相应目标同步接入。G6 从首个可运行切片开始持续建设，不等所有平台完成。G4/G5 可在共享契约稳定后分别推进。

## 增量版本（候选，不自动发版）

- **M0 / engineering baseline**：G0 完成；不发布。
- **v0.1.0-alpha.1 / vertical slice（当前优先）**：先准备已实测的 Mac ARM64 JVM/Native core 候选；Android ARM64 模拟器为候选评估，非真机支持声明；完整 G2 和发行关口仍需完成，见下方范围。
- **v0.1.0**：G3 完成；Mac ARM64 JVM/Native 与 Android 独立消费、对应 G8 录音/权限验收（或明确不提供该录音产物）、G6 对应产物/CI/许可证/文档验证。 Mac 验收采用维护者批准的固定本机 ARM64 环境，实际编译、归档认证、工件和推理标准不变；GitHub Hosted Mac 是独立后续 CI 目标（仍阻塞，不阻碍本机已验证开发），不能借此替代 Native、公开独立消费、Android 物理 arm64/真实 x86_64 模拟器/同设备 C-JNI 严格一致 或其他平台、录音与发行关口。见 [G6-01 决策与证据](docs/evidence/G6-01.md#owner-approved-v01-local-mac-baseline)。
- **v0.2.0**：G4，iOS、Linux、Windows 逐端扩充；只有 P4/P5 真实通过的 core/audio capability 进入发布矩阵。实验/缺硬件目标独立报阻塞。
- **v0.3.0**：G5，浏览器单线程 SIMD Worker 基线，录音作为独立可验证能力；高级 SIMD/多线程按实测取舍。
- **v1.0.0-rc.1 → v1.0.0**：声明的全部稳定平台通过完整 P4/P5、权限/长期稳定、API 兼容与独立发布消费，未达标目标不列稳定。

### alpha.1 候选范围与检查清单

维护者已同意优先准备 v0.1.0-alpha.1，现批准准确坐标
`top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1` 的本地构建。维护者报告已注册
Maven top.aporia；本项目未独立核验 namespace 归属，不授权创建 tag 或公开发布。Mac ARM64 core 私有 Maven
候选已真实生成：[构建、清单与独立消费](spikes/alpha1-local-maven/README.md)。
维护者更新批准预发行 Kotlin/Android package 与 Maven group 统一为 `top.aporia.tinyasr`（可选 `.audio`、`.packs`，非公开 `.internal`），artifact family 为 `tinyasr-kmp`、`tinyasr-audio`、`tinyasr-model-<pack>`。此前 `io.github.ic-timon` 与 `io.github.ictimon.tinyasr` 私有工件/清单作为历史保留，不混用。
当前证据按平台与能力分别记录：

| 范围 | 当前定位 |
|---|---|
| Mac ARM64 JVM / Native core | 初始候选，实际独立消费、FILE/LIVE、模型组合、Auto、取消/复用/关闭已验证；使用已批准本机环境。 |
| Android ARM64 emulator core | 初步候选评估，[普通 SDK PCM 实测](docs/evidence/G2-07-android-arm64-sdk.md)；Android 真机与 x86_64、完整同设备 V2 C/JNI 和生命周期关口仍未验收，暂不列入可分发候选。 |
| iOS ARM64 Simulator core | 开发预览；[CLI](spikes/g4-01-ios-simulator/README.md) 与 [UIKit](spikes/g4-02-ios-host/README.md) 有实际通过证据，物理 iPhone/iPad 未测。 |
| Chromium Kotlin/Wasm core | 开发预览；使用维护者批准的固定上游预构建 Wasm，非发行输入；[#30 新鲜构建可重现性](docs/evidence/G5-01-wasm-fresh-source.md)仍阻塞。 |
| 可选 audio / 其他目标 | Mac 曾有独立前台录音实测，但当前公开录音工件、隐私反例验收仍未完成；Android/iOS 录音仅编译、Web 模拟媒体。均不纳入初始 core 发行候选。Windows/Linux 实机、Intel Mac、Safari/mobile 等不声明支持。 |

只做有限的 SDK 发布检查，不扩大 ASR 语料或质量评估；复用现有锁定 fixture 与证据，在实际候选提交/工件验收时补必要的回归：

**已完成的本地候选子项（非原工单完整验收）：**

- [x] 明确批准的 Mac ARM64 core-only 范围与本地坐标；实际 Kotlin Toolchain 生成 KMP root metadata、GMM/POM、JVM JAR、macosArm64 主 KLIB 与 cinterop KLIB，无模型权重、audio 或其他 target payload。
- [x] 当前 top.aporia.tinyasr 私有 [工件清单](spikes/alpha1-local-maven/aporia-local-receipt.json)记录 13 个实际工件/元数据的 SHA256、大小及独立许可/NOTICE；ABI10 与锁定上游、Mac ARM64 静态归档认证、JNI 动态库及 Native 内嵌归档已核对。
- [x] [#129](https://github.com/ic-timon/tinyasr-kmp/pull/129)：普通 Gradle KMP root 依赖、Kotlin Toolchain JVM/Native 独立消费，从私有仓库编译/链接并实际运行有限的固定 PCM，均通过 FILE17/LIVE17。 [#130](https://github.com/ic-timon/tinyasr-kmp/pull/130)：新私有仓库复制精确工件，禁止读取原生产目录及联网，普通 Native 消费仍通过；未修改工件。路径元数据的生产可重现性仍待解决。上述原坐标工件保留历史；统一 top.aporia.tinyasr 后新私有仓库独立 JVM/Native FILE17/LIVE17 再次通过。

**正式发行关口仍打开：**

- [ ] 明确 core-only 候选目标、版本、工件清单、ABI、锁定来源、架构、SHA256 与许可/NOTICE（[#25](https://github.com/ic-timon/tinyasr-kmp/issues/25)）；不打包模型权重或未经审定的录音/平台产物。
- [ ] 在固定本机 Mac ARM64 检查实际候选编译、归档认证、独立 JVM/Native 消费及少量已有 FILE/LIVE/Auto/取消/复用/关闭 fixture；已有通过证据不能代替当前工件验收。Hosted Mac CI 继续独立阻塞。
- [ ] 验证候选工件的正常独立消费、版本/namespace、metadata 和 POM（[#41](https://github.com/ic-timon/tinyasr-kmp/issues/41)）；仍需验证正式发行来源/可重现性（Native cinterop 保留生产路径元数据）、namespace 归属、适用发布许可/NOTICE 与源代码/文档工件、签名及暂存。Android D8/minified 兼容性仍未验证，不因模拟器通过而声明发行。
- [ ] 汇总已测/未测、已知限制、CHANGELOG/迁移说明与发行门槛（[#46](https://github.com/ic-timon/tinyasr-kmp/issues/46)）；不提前关闭未完成工单。
- [ ] 维护者另行审定实际拟发行内容、平台、版本及发布位置；未经明确批准，不创建 tag、GitHub Release、公共 Maven 发布或上传模型权重。

候选评估与正式发行是两件事；不改变任何原始工单验收、依赖或稳定平台声明。

版本以 Git tag / Maven artifact 的 SemVer 管理，alpha/rc 是候选验证版本，patch 用于兼容修复，minor 用于新增能力；0.x 的 API 变化必须在 CHANGELOG 中显式记录。G6、G8 是各版的持续关口，不为它们单独发版本。

不先承诺具体日期：G0 得到真实 toolchain、跨平台机器与编译耗时之后，按剩余关键路径设定下一阶段时间窗口；每个关口重新估计。硬件、签名凭据、namespace 等阻塞单独记录，不以其他平台的通过掩盖。

## 实施循环

1. 查看 milestone 和依赖，选一张 `status:ready` 工单。一次只推进一个关键路径工单；可独立验证的工作再并行。
2. 开 feature/spike 分支，标记 in-progress；先复现、写最小验收测试，再完成最薄可工作的端到端路径。
3. 执行工单验收，提交含命令、环境、实际结果、未验证范围的证据；开 PR，关联工单。只有经维护者批准的可合并变更才合并。
4. 通过验收才关闭 issue、解锁依赖；失败标 blocked，增加真实阻塞和下一步。无法取得真机不伪造测试结果。
5. 每个 G 关口提交报告：完成/待测/阻塞、支持矩阵、风险和下一阶段首个 issue。维护者审查是否进入下一关或调整计划。
6. 版本候选通过 release checklist 后另行确认 tag、GitHub Release 和 Maven Central 发布，禁止自动公开发布。

进度只认已验收的关闭工单（GitHub milestone 跨阶段不等于某版本已发布）。验收证据见 [CONTRIBUTING](CONTRIBUTING.md)。具体依赖在每个 issue；多平台合并工单可逐端标记证据，不满足全范围则保持打开，已验证子集可进入对应版本候选。

2026-12-31 14:30 UTC+08 维护者决定以 SDK 回归为重点：有限现有语料即可，不把先前大规模 ASR 标定/跨平台量化阈值作为发布门槛。#22 Mac 独立公开样例先行，Android 真机与对应消费仍需验收，完整工单保持打开。
