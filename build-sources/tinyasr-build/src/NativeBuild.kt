package io.github.ictimon.tinyasr.build

import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.nio.file.Path

// Amper cannot track external installed compiler/sysroot bytes by YAML paths.
// Opt out of its outer execution avoidance. The native builder always
// validates an input-derived manifest, actual toolchain and cached artifact
// before allowing the platform task to consume the output.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun buildNative(
    @Input script: Path,
    @Input archiveAttestations: Path,
    @Input upstreamLock: Path,
    @Input toolchainLock: Path,
    @Input rustToolchain: Path,
    @Input sourceDir: Path,
    target: String,
    @Output outputDir: Path,
) {
    check(archiveAttestations.toAbsolutePath().normalize() == script.toAbsolutePath().normalize().parent.resolve("archive-attestations.json")) { "Native attestation input must be the reviewed repository file" }
    val command = listOf(
        "python3", script.toString(),
        "--upstream-lock", upstreamLock.toString(),
        "--toolchain-lock", toolchainLock.toString(),
        "--rust-toolchain", rustToolchain.toString(),
        "build", "--source", sourceDir.toString(), "--target", target,
        "--output", outputDir.toString(),
    )
    val process = ProcessBuilder(command).inheritIO().start()
    check(process.waitFor() == 0) { "Native build failed for $target; inspect pinned inputs and use a fresh build directory for stale or damaged outputs" }
}

// Separate Apple-mobile identity domain; G2 native builder/lock bytes stay
// unchanged. Until archive identities are independently reviewed, each
// normal candidate build independently recompiles before cached reuse.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun buildIosNative(
    @Input script: Path,
    @Input baseBuilder: Path,
    @Input archiveAttestations: Path,
    @Input mobileLock: Path,
    @Input upstreamLock: Path,
    @Input toolchainLock: Path,
    @Input rustToolchain: Path,
    @Input sourceDir: Path,
    target: String,
    @Output outputDir: Path,
) {
    val parent = script.toAbsolutePath().normalize().parent
    check(baseBuilder.toAbsolutePath().normalize() == parent.resolve("build.py"))
    check(archiveAttestations.toAbsolutePath().normalize() == parent.resolve("apple-mobile-attestations.json"))
    check(mobileLock.toAbsolutePath().normalize() == parent.resolve("apple-mobile.lock.json"))
    val process = ProcessBuilder(
        "python3", script.toString(), "--upstream-lock", upstreamLock.toString(),
        "--toolchain-lock", toolchainLock.toString(), "--rust-toolchain", rustToolchain.toString(),
        "build", "--source", sourceDir.toString(), "--target", target, "--output", outputDir.toString(),
    ).inheritIO().start()
    check(process.waitFor() == 0) { "iOS native build/link failed for $target; inspect pinned inputs" }
}

// Explicit single-thread Wasm build, not a packaged web resource yet.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun buildWasmNative(
    @Input script: Path,
    @Input baseBuilder: Path,
    @Input wasmLock: Path,
    @Input attestations: Path,
    @Input abiCheck: Path,
    @Input nodeCheck: Path,
    @Input upstreamLock: Path,
    @Input toolchainLock: Path,
    @Input rustToolchain: Path,
    @Input sourceDir: Path,
    @Output outputDir: Path,
) {
    val parent = script.toAbsolutePath().normalize().parent
    check(baseBuilder.toAbsolutePath().normalize() == parent.resolve("build.py"))
    check(wasmLock.toAbsolutePath().normalize() == parent.resolve("wasm.lock.json"))
    check(attestations.toAbsolutePath().normalize() == parent.resolve("wasm-attestations.json"))
    val checks = parent.parent.resolve("spikes/g5-01-wasm")
    check(abiCheck.toAbsolutePath().normalize() == checks.resolve("abi.js"))
    check(nodeCheck.toAbsolutePath().normalize() == checks.resolve("check-node.mjs"))
    val process = ProcessBuilder(
        "python3", script.toString(), "--upstream-lock", upstreamLock.toString(),
        "--toolchain-lock", toolchainLock.toString(), "--rust-toolchain", rustToolchain.toString(),
        "build", "--source", sourceDir.toString(), "--output", outputDir.toString(),
    ).inheritIO().start()
    check(process.waitFor() == 0) { "Wasm native build failed; inspect pinned inputs" }
}

// Toolchain 0.15 requires an exact declared @Output file for generated
// cinteropDefinitions; a child path of an output directory is not enough.
@TaskAction
fun registerMacCinterop(
    @Input nativeDir: Path,
    @Output definition: Path,
) {
    val source = nativeDir.resolve("tinyasr.def")
    // Preserve the byte-attested native builder and its intermediate definition.
    // Normalize only the generated Kotlin binding namespace, not native ABI,
    // archive bytes, headers, paths or any other definition property.
    val legacy = "package = tinyasr.internal.capi\n"
    val registered = "package = io.github.ictimon.tinyasr.internal.capi\n"
    val text = java.nio.file.Files.readString(source)
    check(text.lineSequence().count { it.startsWith("package = ") } == 1 &&
        text.indexOf(legacy) >= 0 && text.indexOf(legacy) == text.lastIndexOf(legacy)) {
        "Unexpected attested intermediate cinterop package"
    }
    val bytes = text.replace(legacy, registered).toByteArray(Charsets.UTF_8)
    java.nio.file.Files.createDirectories(definition.parent)
    check(!java.nio.file.Files.isSymbolicLink(definition)) { "Generated definition may not be a symlink" }
    if (java.nio.file.Files.exists(definition)) {
        check(java.nio.file.Files.readAllBytes(definition).contentEquals(bytes)) { "Stale generated cinterop definition" }
        return
    }
    val temporary = java.nio.file.Files.createTempFile(definition.parent, "tinyasr-", ".def.tmp")
    try {
        java.nio.file.Files.write(temporary, bytes)
        // Same-parent hard link installs atomically without replacing a
        // racing destination, unlike ATOMIC_MOVE replacement semantics.
        java.nio.file.Files.createLink(definition, temporary)
    } finally {
        java.nio.file.Files.deleteIfExists(temporary)
    }
}

// Always revalidate the native artifact and generated resources; the narrow
// adapter refuses stale output instead of silently packaging previous bytes.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun packageJvm(
    @Input script: Path,
    @Input jniLink: Path,
    @Input bridge: Path,
    @Input nativeDir: Path,
    @Output outputDir: Path,
) {
    check(jniLink.toAbsolutePath().normalize() == script.toAbsolutePath().normalize().parent.resolve("jni-link.py"))
    check(bridge.toAbsolutePath().normalize() == script.toAbsolutePath().normalize().parent.resolve("jni/bridge.c"))
    val process = ProcessBuilder("python3", script.toString(), "--archive-dir", nativeDir.toString(), "--output", outputDir.toString()).inheritIO().start()
    check(process.waitFor() == 0) { "JVM native resource packaging failed; use a fresh build directory for stale output" }
}

// Android native resources are intermediate only. Toolchain 0.15 nests
// these in its code JAR; the explicit unsigned AAR stage relocates them.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun packageAndroid(
    @Input script: Path,
    @Input jniLink: Path,
    @Input bridge: Path,
    @Input arm: Path,
    @Input x64: Path,
    @Output outputDir: Path,
) {
    check(jniLink.toAbsolutePath().normalize() == script.toAbsolutePath().normalize().parent.resolve("jni-link.py"))
    check(bridge.toAbsolutePath().normalize() == script.toAbsolutePath().normalize().parent.resolve("jni/bridge.c"))
    val process = ProcessBuilder("python3", script.toString(), "resources", "--arm", arm.toString(), "--x64", x64.toString(), "--output", outputDir.toString()).inheritIO().start()
    check(process.waitFor() == 0) { "Android native resource linking failed; use a fresh build directory for stale output" }
}
