package spike

import org.jetbrains.amper.plugins.*
import java.nio.file.Path
import kotlin.io.path.*

private fun runNative(source: Path, vararg args: String) {
    val command = listOf("bash", (source / "build.sh").toString()) + args
    println("G0 native step: ${args.first()}")
    val process = ProcessBuilder(command).directory(source.toFile()).inheritIO().start()
    check(process.waitFor() == 0) { "G0 native task failed: ${args.first()}" }
}

@TaskAction
fun buildResource(
    @Input sourceDir: Path,
    mode: String,
    @Output outputDir: Path,
) {
    runNative(sourceDir, mode, outputDir.toString())
}

@TaskAction
fun buildCinterop(
    @Input sourceDir: Path,
    @Output definition: Path,
    @Output libraryDir: Path,
) {
    runNative(sourceDir, "cinterop", libraryDir.toString(), definition.toString())
}
