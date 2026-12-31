package g8.capture

import org.jetbrains.amper.plugins.*
import java.nio.file.Path
import kotlin.io.path.*

private fun run(vararg arguments: String) {
    val p=ProcessBuilder(arguments.toList()).inheritIO().start()
    check(p.waitFor()==0) { "Mac desktop native compile task failed: ${arguments.first()}" }
}

@TaskAction
fun nativeFake(@Input sourceDir:Path,@Output definition:Path,@Output libraryDir:Path) {
    check(System.getProperty("os.name")=="Mac OS X" && System.getProperty("os.arch")=="aarch64")
    val xcode=ProcessBuilder("xcodebuild","-version").start()
    val version=xcode.inputStream.bufferedReader().readText().trim()
    check(xcode.waitFor()==0 && version=="Xcode 27.2\nBuild version 27B52")
    run("python3",(sourceDir/"verify-miniaudio.py").toString(),(sourceDir/"upstream").toString())
    libraryDir.createDirectories()
    definition.parent.createDirectories()
    val cc=listOf("xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden","-I"+sourceDir)
    val flags=listOf("-DMA_ENABLE_ONLY_SPECIFIC_BACKENDS","-DMA_ENABLE_COREAUDIO","-DMA_NO_NULL",
        "-DMA_NO_DECODING","-DMA_NO_ENCODING","-DMA_NO_ENGINE","-DMA_NO_RESOURCE_MANAGER",
        "-DMA_NO_NODE_GRAPH","-DMA_NO_GENERATION","-DMA_NO_RUNTIME_LINKING")
    val objects=listOf("capture_bridge","mac_capture","mac_miniaudio","miniaudio","ForegroundCapture","native_foreground_host").map{libraryDir/"$it.o"}
    for(name in listOf("capture_bridge","mac_capture"))run(*(cc+listOf("-Wall","-Wextra","-Werror","-c",
        (sourceDir/"$name.c").toString(),"-o",(libraryDir/"$name.o").toString())).toTypedArray())
    run(*(cc+flags+listOf("-Wall","-Wextra","-Werror","-I"+(sourceDir/"upstream"),"-c",
        (sourceDir/"mac_miniaudio.c").toString(),"-o",objects[2].toString())).toTypedArray())
    run(*(cc+flags+listOf("-c",(sourceDir/"upstream/miniaudio.c").toString(),"-o",objects[3].toString())).toTypedArray())
    for(name in listOf("ForegroundCapture","native_foreground_host"))
        run("xcrun","clang","-arch","arm64","-fobjc-arc","-O2","-Wall","-Wextra","-Werror",
            "-DTC_NATIVE_FOREGROUND","-I"+sourceDir,"-I"+(sourceDir/"host"),"-c",
            (sourceDir/"host/$name.m").toString(),"-o",(libraryDir/"$name.o").toString())
    (sourceDir/"host/native_foreground_host.h").copyTo(libraryDir/"native_foreground_host.h",overwrite=true)
    val archive=libraryDir/"libtinyasr-mac-capture.a"
    run(*(listOf("xcrun","ar","rcs",archive.toString())+objects.map{it.toString()}).toTypedArray())
    for(name in listOf("capture_bridge.h","mac_capture.h"))(sourceDir/name).copyTo(libraryDir/name,overwrite=true)
    val dir=libraryDir.toAbsolutePath().toString()
    check(!dir.contains('"') && !dir.contains('\n'))
    definition.writeText(
        "headers = capture_bridge.h mac_capture.h native_foreground_host.h\nheaderFilter = capture_bridge.h mac_capture.h native_foreground_host.h\npackage = io.github.ictimon.tinyasr.desktop.capi\n"+
        "compilerOpts = -I\"$dir\"\nstaticLibraries = libtinyasr-mac-capture.a\n"+
        "libraryPaths = \"$dir\"\nlinkerOpts = -framework CoreFoundation -framework CoreAudio -framework AudioToolbox -framework AppKit -framework AVFoundation -framework Foundation -lobjc\n")
}
