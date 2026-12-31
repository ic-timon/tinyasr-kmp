package io.github.ictimon.tinyasr

private const val MAX_LID_MODEL_BYTES = 32 * 1024 * 1024

internal class LidPack(val model: ByteArray, val vad: ByteArray, val classes: List<String>)

/** Read exactly the owned bytes that will be passed to the existing native
 * loader. Only TLID-v1's bounded class-table prefix is inspected here;
 * the native loader remains responsible for full model/VAD validation. */
internal fun localLidPack(roles: LocalRoles): LidPack? {
    val path = roles.lid ?: return null
    val fs = modelFs()
    val bytes = readLidBytes(fs, path)
    val classes = lidClasses(bytes)
    return LidPack(bytes, readLidBytes(fs, roles.vad), classes)
}

private fun readLidBytes(fs: ModelFs, path: String): ByteArray = fs.read(modelPath(path)).use { reader ->
    val blocks = mutableListOf<ByteArray>()
    val block = ByteArray(64 * 1024)
    var size = 0
    while (true) {
        val n = reader.read(block)
        if (n == -1) break
        if (n <= 0 || n > block.size || n > MAX_LID_MODEL_BYTES - size)
            throw AsrException.ModelUnavailable("LID model exceeds local byte limit")
        blocks.add(block.copyOf(n))
        size += n
    }
    if (size == 0) throw AsrException.ModelUnavailable("empty LID model file")
    ByteArray(size).also { result ->
        var offset = 0
        for (part in blocks) { part.copyInto(result, offset); offset += part.size }
    }
}

internal fun lidClasses(bytes: ByteArray): List<String> {
    fun bad(): Nothing = throw AsrException.ModelUnavailable("invalid TLID class metadata")
    var offset = 0
    fun octet(): Int {
        if (offset >= bytes.size) bad()
        return bytes[offset++].toInt() and 255
    }
    fun u32(): Long {
        var value = 0L
        repeat(4) { value = value or (octet().toLong() shl (it * 8)) }
        return value
    }
    if (octet() != 'T'.code || octet() != 'L'.code || octet() != 'I'.code || octet() != 'D'.code || u32() != 1L) bad()
    val mels = u32(); val d = u32(); val heads = u32(); val layers = u32(); val count = u32()
    if (mels !in 1L..1024L || heads == 0L || d % heads != 0L || d % 2 != 0L ||
        d > 8192L || layers > 64L || count !in 1L..4096L) bad()
    repeat(layers.toInt()) { if (u32() > 65536L) bad() }
    val classes = List(count.toInt()) {
        val length = octet()
        if (length == 0 || length > bytes.size - offset) bad()
        val raw = try { bytes.decodeToString(offset, offset + length, throwOnInvalidSequence = true) }
        catch (_: CharacterCodingException) { bad() }
        offset += length
        // Match pinned upstream's names: close-language metadata follows NUL.
        val name = when (val code = raw.substringBefore('\u0000')) {
            "ckb" -> "ku-Sorani"
            "kmr" -> "ku-Kurmanji"
            else -> code
        }
        if (!validLidCode(name)) bad()
        name
    }
    if (classes.distinct().size != classes.size || classes.none { it !in NON_LANGUAGE_CLASSES }) bad()
    return classes
}

internal val NON_LANGUAGE_CLASSES = setOf("other", "nospeech")
internal fun validLidCode(code: String): Boolean = code.length in 1..128 && code.all {
    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
}

// Pinned TinyLID v1 allows(): exact, candidate subtag names a base
// class, or a base candidate allows its model variants.
private fun base(code: String) = code.substringBefore('-').substringBefore('_')
internal fun allowsLid(candidate: String, modelClass: String): Boolean =
    candidate.equals(modelClass, ignoreCase = true) ||
        base(candidate).equals(modelClass, ignoreCase = true) ||
        (base(candidate).length == candidate.length && candidate.equals(base(modelClass), ignoreCase = true))
