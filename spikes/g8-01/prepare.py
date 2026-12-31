#!/usr/bin/env python3
"""Build a scratch proposal graph with the exact accepted G1-02 core."""
import argparse
import shutil
from pathlib import Path

root=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("--core-only",action="store_true")
p.add_argument("--data-plane",action="store_true",help="include staged common G8-02 production data plane")
p.add_argument("--all-targets",action="store_true",help="compile-only projection for current four configured targets")
args=p.parse_args()
if args.core_only and args.data_plane:
    p.error("core-only excludes the optional audio data plane")
args.output.mkdir()
for name in (("core-only",) if args.core_only else ("audio","consumer")):
    shutil.copytree(root/"spikes/g8-01"/name,args.output/name)
shutil.copytree(root/"spikes/g1-02/contract",args.output/"core-contract")
if args.core_only:
    (args.output/"project.yaml").write_text("modules:\n  - core-contract\n  - core-only\n")
else:
    shutil.copy2(root/"spikes/g8-01/project.yaml",args.output/"project.yaml")
if not args.core_only:
    # Historical contract graph only. Reproject the same production common
    # lifecycle/DSP source into its old namespace and remove the new SDK
    # ownership seam (the G1-02 contract here is intentionally a stub).
    for tree, dest in (("src", "src"), ("test", "test"), ("test@jvm", "test@jvm")):
        for file in (root / "tinyasr-audio" / tree).glob("*.kt"):
            if file.name in {"MacMicrophone.kt", "ForegroundAccessController.kt"}:
                continue  # actual public factory and expect/actual gate, not archived stub
            # The archived JVM projection supports only its original scratch
            # WAV test, not production-only factory/packaged-runtime tests.
            if tree == "test@jvm" and file.name != "ExplicitScratchWavTest.kt":
                continue
            contract = file.name in {"CaptureContract.kt", "CaptureScope.kt", "CaptureScopeTest.kt"}
            if not contract and not args.data_plane:
                continue
            target = args.output / "audio" / dest
            if not contract and tree != "test@jvm":
                target = target / "data"
            target.mkdir(parents=True, exist_ok=True)
            text = file.read_text().replace("io.github.ictimon.tinyasr.audio", "io.github.ictimon.tinyasr.audio.proposal")
            text = text.replace("import io.github.ictimon.tinyasr.", "import io.github.ictimon.tinyasr.proposal.")
            text = text.replace("import io.github.ictimon.tinyasr.proposal.audio.", "import io.github.ictimon.tinyasr.audio.")
            if file.name in {"CaptureScope.kt", "WavSink.kt"}:
                for name in ("PcmSource", "OwnedAudioInput", "AsrException"):
                    text = text.replace(f"import io.github.ictimon.tinyasr.proposal.{name}\n", "")
            if file.name == "CaptureScope.kt":
                text = text.replace(") : Microphone, OwnedAudioInput {", ") : Microphone {")
                text = text.replace("private val captureChunks: Flow<PcmChunk>", "override val chunks: Flow<PcmChunk>")
                start = text.index("    override val source: PcmSource =")
                end = text.index("    override suspend fun stop()", start)
                text = text[:start] + text[end:]
                text = text.replace("// Scoped capture lifecycle, independent of permission or OS backend.",
                                    "// Executable proposal semantics with injected fake backend; no OS adapter.")
            if file.name == "CaptureContract.kt":
                text = text.replace("// Optional scoped capture contract. Concrete hardware adapters remain separate.",
                                    "// PROPOSAL ONLY. Fake-backed lifecycle contract, not a microphone SDK.")
            if file.name == "WavSink.kt":
                text = text.replace("object : Microphone by mic, OwnedAudioInput {\n                override val source = PcmSource.singleUse(mic.chunks.onEach { writer.append(it) })\n                override val chunks = source.chunks",
                                    "object : Microphone by mic {\n                override val chunks = mic.chunks.onEach { writer.append(it) }")
            (target / file.name).write_text(text)
if args.all_targets:
    # Projection only: no actual device port or browser runtime.
    names=("core-contract","core-only") if args.core_only else ("core-contract","audio","consumer")
    for name in names:
        module=args.output/name/"module.yaml"
        text=module.read_text()
        text=text.replace("platforms: [jvm, macosArm64]", "platforms: [jvm, android, macosArm64, wasmJs]")
        text += "  android:\n    namespace: io.github.ictimon.tinyasr.g8." + name.replace("-", "") + "\n    minSdk: 23\n    compileSdk: 36\n    targetSdk: 36\n    buildToolsVersion: \"36.0.0\"\n"
        module.write_text(text)
for name in ("kotlin","kotlin.bat"):
    shutil.copy2(root/name,args.output/name)
