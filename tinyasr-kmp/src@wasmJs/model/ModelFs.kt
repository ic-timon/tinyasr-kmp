package tinyasr
internal actual fun modelFs(): ModelFs = throw AsrException.Unsupported("local model store not implemented on this target")
