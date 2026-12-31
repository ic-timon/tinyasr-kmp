package g8.capture

import org.jetbrains.amper.plugins.*
import java.nio.file.Path
import kotlin.io.path.*

private fun run(vararg arguments: String) {
    val p=ProcessBuilder(arguments.toList()).inheritIO().start()
    check(p.waitFor()==0) { "synthetic capture native task failed: ${arguments.first()}" }
}

@TaskAction
fun nativeFake(@Input sourceDir:Path,@Output definition:Path,@Output libraryDir:Path) {
    check(System.getProperty("os.name")=="Mac OS X" && System.getProperty("os.arch")=="aarch64")
    val xcode=ProcessBuilder("xcodebuild","-version").start()
    val version=xcode.inputStream.bufferedReader().readText().trim()
    check(xcode.waitFor()==0 && version=="Xcode 27.2\nBuild version 27B52")
    libraryDir.createDirectories()
    definition.parent.createDirectories()
    val obj=libraryDir/"capture_bridge.o"
    val archive=libraryDir/"libtinyasr-capture-fake.a"
    run("xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden",
        "-Wall","-Wextra","-Werror","-I"+sourceDir.toString(),"-c",
        (sourceDir/"capture_bridge.c").toString(),"-o",obj.toString())
    run("xcrun","ar","rcs",archive.toString(),obj.toString())
    (sourceDir/"capture_bridge.h").copyTo(libraryDir/"capture_bridge.h",overwrite=true)
    val dir=libraryDir.toAbsolutePath().toString()
    check(!dir.contains('"') && !dir.contains('\n'))
    definition.writeText(
        "headers = capture_bridge.h\nheaderFilter = capture_bridge.h\npackage = io.github.ictimon.tinyasr.desktop.capi\n"+
        "compilerOpts = -I\"$dir\"\nstaticLibraries = libtinyasr-capture-fake.a\n"+
        "libraryPaths = \"$dir\"\n"
    )
}
