package io.github.ictimon.tinyasr

/** Platform DEFLATE engines; the common framing enforces one complete gzip
 * member, RFC1952 header/trailer, CRC32, ISIZE, and no trailing bytes. */
internal data class InflateStep(val consumed: Int, val produced: Int, val finished: Boolean)
internal interface RawInflater : AutoCloseable {
    fun step(input: ByteArray, offset: Int, count: Int, output: ByteArray): InflateStep
}
internal expect fun rawInflater(): RawInflater

private val CRC_TABLE = IntArray(256) { index ->
    var n = index
    repeat(8) { n = if (n and 1 != 0) (n ushr 1) xor 0xedb88320.toInt() else n ushr 1 }
    n
}
private fun crcByte(crc: Int, byte: Int) = CRC_TABLE[(crc xor byte) and 255] xor (crc ushr 8)
private fun corrupt(): Nothing = throw AsrException.ModelCorrupt("invalid or incomplete gzip member")

internal class GzipReader(private val source: StoreReader, private val inflater: RawInflater) : StoreReader {
    private val data = ByteArray(64 * 1024)
    private var offset = 0
    private var end = 0
    private var eof = false
    private var headerRead = false
    private var finished = false
    private var crc = -1
    private var size = 0

    private fun refill() {
        if (offset == end && !eof) {
            val n = source.read(data)
            if (n == -1) eof = true
            else if (n <= 0 || n > data.size) corrupt()
            else { offset = 0; end = n }
        }
    }
    private fun byte(): Int {
        refill()
        if (offset == end) corrupt()
        return data[offset++].toInt() and 255
    }
    private fun little32(): Int {
        var value = 0
        repeat(4) { value = value or (byte() shl (it * 8)) }
        return value
    }
    private fun header() {
        var headerBytes = 0
        var headerCrc = -1
        fun next(): Int {
            // Bounded optional metadata; no unbounded filename/comment scan.
            if (++headerBytes > 64 * 1024) corrupt()
            return byte().also { headerCrc = crcByte(headerCrc, it) }
        }
        if (next() != 0x1f || next() != 0x8b || next() != 8) corrupt()
        val flags = next()
        if (flags and 0xe0 != 0) corrupt()
        repeat(6) { next() } // MTIME, XFL, OS
        if (flags and 4 != 0) {
            val lo = next()
            val hi = next()
            repeat(lo or (hi shl 8)) { next() }
        }
        if (flags and 8 != 0) while (next() != 0) { /* name */ }
        if (flags and 16 != 0) while (next() != 0) { /* comment */ }
        if (flags and 2 != 0) {
            val lo = byte()
            val hi = byte()
            if ((lo or (hi shl 8)) != (headerCrc.inv() and 0xffff)) corrupt()
        }
        headerRead = true
    }

    override fun read(buffer: ByteArray): Int {
        if (finished) return -1
        if (buffer.isEmpty()) corrupt()
        if (!headerRead) header()
        while (true) {
            refill()
            val step = inflater.step(data, offset, end - offset, buffer)
            if (step.consumed !in 0..(end - offset) || step.produced !in 0..buffer.size) corrupt()
            offset += step.consumed
            for (i in 0 until step.produced) crc = crcByte(crc, buffer[i].toInt())
            size += step.produced // RFC1952 ISIZE is modulo 2^32.
            if (step.finished) {
                if (little32() != crc.inv() || little32() != size) corrupt()
                refill()
                if (!eof || offset != end) corrupt() // no concatenation or trailing data
                finished = true
            }
            if (step.produced > 0) return step.produced
            if (finished) return -1
            if (step.consumed == 0) corrupt()
        }
    }

    override fun close() = inflater.close()
}
