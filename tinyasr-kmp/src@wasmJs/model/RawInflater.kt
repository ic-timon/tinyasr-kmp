package io.github.ictimon.tinyasr
internal actual fun rawInflater(): RawInflater = throw AsrException.Unsupported("gzip model install not implemented on this target")
