@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import kotlinx.coroutines.runBlocking
import kotlinx.cinterop.toKString
import platform.posix.getenv
fun main()=runBlocking {
    val root=checkNotNull(getenv("TINYASR_PUBLIC_FIXTURES")).toKString()
    smoke(root,pcmFile("$root/pcm/en.f32le"))
}
