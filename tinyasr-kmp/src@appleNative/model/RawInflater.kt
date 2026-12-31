@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.ictimon.tinyasr

import kotlinx.cinterop.*
import platform.zlib.*

internal actual fun rawInflater(): RawInflater = object : RawInflater {
    private val state = nativeHeap.alloc<z_stream>()
    init {
        state.zalloc = null
        state.zfree = null
        state.opaque = null
        state.next_in = null
        state.avail_in = 0u
        state.next_out = null
        state.avail_out = 0u
        if (inflateInit2_(state.ptr, -15, zlibVersion(), sizeOf<z_stream>().toInt()) != Z_OK) {
            nativeHeap.free(state)
            throw AsrException.ModelUnavailable("gzip decoder initialization failed")
        }
    }
    override fun step(input: ByteArray, offset: Int, count: Int, output: ByteArray): InflateStep =
        input.usePinned { src ->
            output.usePinned { dst ->
                state.next_in = if (count == 0) null else src.addressOf(offset).reinterpret()
                state.avail_in = count.toUInt()
                state.next_out = dst.addressOf(0).reinterpret()
                state.avail_out = output.size.toUInt()
                try {
                    val rc = inflate(state.ptr, Z_NO_FLUSH)
                    if (rc != Z_OK && rc != Z_STREAM_END && rc != Z_BUF_ERROR)
                        throw AsrException.ModelCorrupt("invalid gzip DEFLATE data")
                    InflateStep(count - state.avail_in.toInt(), output.size - state.avail_out.toInt(), rc == Z_STREAM_END)
                } finally {
                    // Never retain Kotlin array pointers outside this pinned call.
                    state.next_in = null
                    state.next_out = null
                }
            }
        }
    override fun close() {
        inflateEnd(state.ptr)
        nativeHeap.free(state)
    }
}
