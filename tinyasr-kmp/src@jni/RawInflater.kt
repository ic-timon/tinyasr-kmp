package io.github.ictimon.tinyasr

import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal actual fun rawInflater(): RawInflater = object : RawInflater {
    private val inflater = Inflater(true)
    override fun step(input: ByteArray, offset: Int, count: Int, output: ByteArray): InflateStep {
        inflater.setInput(input, offset, count)
        val produced = try { inflater.inflate(output) }
        catch (_: DataFormatException) { throw AsrException.ModelCorrupt("invalid gzip DEFLATE data") }
        if (inflater.needsDictionary()) throw AsrException.ModelCorrupt("gzip dictionary unsupported")
        return InflateStep(count - inflater.remaining, produced, inflater.finished())
    }
    override fun close() = inflater.end()
}
