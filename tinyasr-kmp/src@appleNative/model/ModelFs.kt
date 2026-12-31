@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.ictimon.tinyasr

import kotlinx.cinterop.*
import platform.CoreCrypto.*
import platform.posix.*

private fun failure(): Nothing {
    if (errno == ENOENT) throw AsrException.ModelMissing("local model file or directory missing")
    throw AsrException.ModelUnavailable("local model filesystem operation failed")
}

private object NativeModelFs : ModelFs {
    private fun parent(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }

    override fun checkDirectory(path: String) = memScoped {
        var current = ""
        val details = alloc<stat>()
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            current += "/$part"
            if (lstat(current, details.ptr) != 0) failure()
            if ((details.st_mode.toInt() and S_IFMT) != S_IFDIR)
                throw AsrException.ModelUnavailable("model directory must not traverse symlinks or non-directories")
        }
    }

    override fun createDirectory(path: String) {
        checkDirectory(parent(path))
        if (mkdir(path, 448u) != 0) failure() // 0700, always exclusive
    }

    override fun read(path: String): StoreReader {
        checkDirectory(parent(path))
        // Reject a stable special file before its open can invoke device-
        // specific behavior. The post-open fstat still checks the handle.
        memScoped {
            val details = alloc<stat>()
            if (lstat(path, details.ptr) != 0) failure()
            if ((details.st_mode.toInt() and S_IFMT) != S_IFREG)
                throw AsrException.ModelUnavailable("model file must be regular and not a symlink")
        }
        val fd = open(path, O_RDONLY or O_NOFOLLOW or O_NONBLOCK)
        if (fd < 0) failure()
        try {
            memScoped {
                val details = alloc<stat>()
                if (fstat(fd, details.ptr) != 0) failure()
                if ((details.st_mode.toInt() and S_IFMT) != S_IFREG)
                    throw AsrException.ModelUnavailable("model file must be regular and not a symlink")
            }
        } catch (e: Throwable) {
            platform.posix.close(fd)
            throw e
        }
        return object : StoreReader {
            override fun read(buffer: ByteArray): Int = buffer.usePinned { pin ->
                var count: Long
                do { count = platform.posix.read(fd, pin.addressOf(0), buffer.size.toULong()) }
                while (count < 0 && errno == EINTR)
                if (count < 0) failure()
                if (count == 0L) -1 else count.toInt()
            }
            override fun close() { if (platform.posix.close(fd) != 0) failure() }
        }
    }

    override fun writeNew(path: String): StoreWriter {
        checkDirectory(parent(path))
        val fd = open(path, O_WRONLY or O_CREAT or O_EXCL or O_NOFOLLOW, 384) // 0600
        if (fd < 0) failure()
        return object : StoreWriter {
            override fun write(buffer: ByteArray, count: Int) = buffer.usePinned { pin ->
                var offset = 0
                while (offset < count) {
                    val n = platform.posix.write(fd, pin.addressOf(offset), (count - offset).toULong())
                    if (n < 0 && errno == EINTR) continue
                    if (n <= 0) failure()
                    offset += n.toInt()
                }
            }
            override fun close() { if (platform.posix.close(fd) != 0) failure() }
        }
    }

    override fun removeFile(path: String) {
        checkDirectory(parent(path))
        if (unlink(path) != 0) failure()
    }

    override fun removeDirectory(path: String) {
        checkDirectory(path)
        if (rmdir(path) != 0) failure()
    }

    override fun sha256(): StoreDigest = object : StoreDigest {
        private val ctx = nativeHeap.alloc<CC_SHA256_CTX>()
        init {
            if (CC_SHA256_Init(ctx.ptr) != 1) {
                nativeHeap.free(ctx)
                throw AsrException.ModelUnavailable("SHA-256 initialization failed")
            }
        }
        override fun update(buffer: ByteArray, count: Int) {
            val result = buffer.usePinned { CC_SHA256_Update(ctx.ptr, it.addressOf(0), count.toUInt()) }
            if (result != 1) throw AsrException.ModelUnavailable("SHA-256 update failed")
        }
        override fun finish(): String {
            val bytes = ByteArray(CC_SHA256_DIGEST_LENGTH.toInt())
            val result = bytes.usePinned { CC_SHA256_Final(it.addressOf(0).reinterpret(), ctx.ptr) }
            if (result != 1) throw AsrException.ModelUnavailable("SHA-256 finalization failed")
            return bytes.hex()
        }
        override fun close() = nativeHeap.free(ctx)
    }
}

internal actual fun modelFs(): ModelFs = NativeModelFs
