# Engineering status

Last confirmed checkpoint: 2026-12-30.

- G0-01: repository baseline, [evidence](evidence/G0-01.md).
- G0-02: verified upstream C API v10 / source / model pins and separate
  third-party license inventory, [evidence](evidence/G0-02.md).
- G0-03: host-local feasibility accepted, [original controls](evidence/G0-03.md)
  and [approved adapters](evidence/G0-03-adapters.md). Direct JNI nesting
  and implicit Web asset injection still fail; the approved alternatives
  worked with actual independent stub consumption.
- G0-04: actual model language metadata and licensed offline reproducible
  PCM fixtures, [evidence](evidence/G0-04.md).
- G0-05: minimal main library/build plugin and build/test evidence in this
  increment, [evidence](evidence/G0-05.md), accepted; G0 completed.
- G1-01: real upstream C reference smoke [evidence](evidence/G1-01.md), accepted; direct C evidence only.
- G1-02: [core contract](api-contract.md) accepted by Timon on
  2026-12-30 18:25 (UTC+08), [compile evidence](evidence/G1-02.md).
  Accepted initial configurable LID minimum confidence default 0.5; exact
  detection horizon and evidence-based future threshold tuning remain open.
  Production implementation and provisional model/capture details remain open.
- G1-03 through G1-06: parser/reducer, transport, scoped lifecycle and
  canonical PCM boundary accepted; [G1-03](evidence/G1-03.md),
  [G1-04](evidence/G1-04.md), [G1-05](evidence/G1-05.md),
  [G1-06](evidence/G1-06.md). G1 completed, no real Kotlin ASR yet.
- G2-01 native static build and model-free Mac cinterop ABI proof in this
  increment ([evidence](evidence/G2-01.md)); Android static archive/link
  checks only, JNI bridge/runtime packaging remain separate gates.
- G2-02: internal thin JNI transport, actual Mac JNI model/file/live/LID
  reference and both Android ABI link checks in this increment
  ([evidence](evidence/G2-02.md)); no automatic runtime loader, public
  facade, Android runtime or package/consumer proof yet.
- G2-04: macOS arm64 Native transport with actual same-mode C reference
  parity and independent scratch KLIB internal friend consumer in this
  increment ([evidence](evidence/G2-04.md)); normal public consumer #22
  remains outstanding.
- G2-03: JVM macOS arm64 attested JNI runtime in the actual local JVM
  artifact, secure extraction/loading and independent scratch CLI internal
  friend consumer ([evidence](evidence/G2-03.md)); actual same-mode FILE,
  LIVE and LID reference parity, normal public SDK consumer #22 remains
  outstanding. Only current Mac ARM64/JDK21 host verified.
- G2-05: actual local unsigned Android AAR contains two attested JNI ABI
  shared libraries and narrow consumer keep rules; independent AGP debug
  APK exact bytes and 16 KiB ZIP alignment ([evidence](evidence/G2-05.md)).
  Actual device #19, normal Kotlin/public consumer #22 and minified
  compatibility/release #41 remain outstanding; AGP9.2.1 D8 reports Kotlin
  2.5 metadata rewrite warnings despite debug APK build success.
- G2-06: [partial Android actual runtime evidence](evidence/G2-06.md).
  Real isolated ARM64 16 KiB emulator, all same-device direct C vs
  packaged JNI packets/final units exact, cancellation/close and
  three Activity stop/start cycles verified. Strict same-mode Mac C
  parity fails in four cases (three 40ms timing differences by
  fixture/mode and one Cantonese LIVE text difference); direct Android
  C reproduces them. Required physical arm64 and x86_64 emulator
  missing, #19 stays open pending real target access and contract review.
- All ASR and audio capabilities remain P0; see [matrix](platform-matrix.md).
  Windows/Linux real cross-host producer/aggregate validation is deferred
  to the specific G4/G6 issues #37/#39/#40/#41, not silently passed.
- No shipped public SDK implementation, SDK version, published native runtime package or release date.

Live issues and milestones are the work tracker; update this file only at
verified gate checkpoints. See [roadmap](../ROADMAP.md).
