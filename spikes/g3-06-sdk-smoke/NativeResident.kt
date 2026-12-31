@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import kotlinx.cinterop.*
import platform.posix.*

// Own process RSS only; command contains only the integer current PID.
fun residentBytes(): Long = memScoped {
    val stream = popen("/bin/ps -o rss= -p ${getpid()}", "r") ?: error("ps unavailable")
    val buffer = allocArray<ByteVar>(64)
    val value = try { checkNotNull(fgets(buffer, 64, stream)).toKString().trim().toLong() }
    finally { check(pclose(stream) == 0) }
    check(value > 0)
    value * 1024
}
