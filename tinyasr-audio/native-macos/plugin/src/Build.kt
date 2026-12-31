package io.github.ictimon.tinyasr.audio.build

import org.jetbrains.amper.plugins.*
import java.nio.file.Path

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun nativeCapture(@Input sourceDir: Path, @Output libraryDir: Path, @Output definition: Path) {
    val process = ProcessBuilder("python3", sourceDir.resolve("build-static.py").toString(),
        "--source", sourceDir.resolve("upstream").toString(),
        "--library-dir", libraryDir.toString(), "--definition", definition.toString()).inheritIO().start()
    check(process.waitFor() == 0) { "Mac Native audio static build failed; inspect pinned source/toolchain or use a fresh scratch build" }
}
