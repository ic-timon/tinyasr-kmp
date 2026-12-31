package io.github.ictimon.tinyasr.build

import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

// Executable task smoke, not yet native compilation or artifact packaging.
@TaskAction
fun checkBootstrap(
    @Input projectFile: Path,
    @Output outputFile: Path,
) {
    check(projectFile.readText().isNotBlank()) { "Missing toolchain lock" }
    outputFile.parent.createDirectories()
    outputFile.writeText("tinyasr-build bootstrap task executed\n")
    println("tinyasr-build bootstrap task executed")
}
