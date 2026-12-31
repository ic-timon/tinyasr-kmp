# Roadmap & milestones

当前：M0 工程基础；最小工程及本机工具链已验证，ASR/录音功能尚未验证。查看 [GitHub Milestones](https://github.com/ic-timon/tinyasr-kmp/milestones) 和 [Issues](https://github.com/ic-timon/tinyasr-kmp/issues)。技术设计见 [实施计划](docs/plan.md)。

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
- **v0.1.0-alpha.1 / vertical slice**：G1+G2；真实 PCM → 公开 API → 原生推理 → 独立应用，先做 Mac ARM64 JVM，再 Native/Android。
- **v0.1.0**：G3 完成；Mac ARM64 JVM/Native 与 Android 独立消费、对应 G8 录音/权限验收（或明确不提供该录音产物）、G6 对应产物/CI/许可证/文档验证。 Mac 验收采用维护者批准的固定本机 ARM64 环境，实际编译、归档认证、工件和推理标准不变；GitHub Hosted Mac 是独立后续 CI 目标（仍阻塞，不阻碍本机已验证开发），不能借此替代 Native、公开独立消费、Android 物理 arm64/真实 x86_64 模拟器/同设备 C-JNI 严格一致 或其他平台、录音与发行关口。见 [G6-01 决策与证据](docs/evidence/G6-01.md#owner-approved-v01-local-mac-baseline)。
- **v0.2.0**：G4，iOS、Linux、Windows 逐端扩充；只有 P4/P5 真实通过的 core/audio capability 进入发布矩阵。实验/缺硬件目标独立报阻塞。
- **v0.3.0**：G5，浏览器单线程 SIMD Worker 基线，录音作为独立可验证能力；高级 SIMD/多线程按实测取舍。
- **v1.0.0-rc.1 → v1.0.0**：声明的全部稳定平台通过完整 P4/P5、权限/长期稳定、API 兼容与独立发布消费，未达标目标不列稳定。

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
