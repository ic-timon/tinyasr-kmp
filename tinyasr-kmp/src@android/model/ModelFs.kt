package io.github.ictimon.tinyasr

import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import java.io.IOException
import java.security.MessageDigest

/** Android API21 POSIX descriptors, not API26 java.nio.file.
 * ModelStore expects a host-owned, physically resolved private directory;
 * like the other local adapters, this is not a hostile concurrent-writer
 * filesystem security boundary.
 */
private inline fun <T> fileIo(action: () -> T): T = try { action() }
catch (e: ErrnoException) {
    if (e.errno == ENOENT) throw AsrException.ModelMissing("local model file or directory missing")
    throw AsrException.ModelUnavailable("local model filesystem operation failed")
}
catch (_: IOException) { throw AsrException.ModelUnavailable("local model filesystem operation failed") }
catch (_: SecurityException) { throw AsrException.ModelUnavailable("local model filesystem access denied") }

// O_CLOEXEC is a public Android constant only since API27.
private fun closeOnExecFlag(): Int = if (Build.VERSION.SDK_INT >= 27) O_CLOEXEC else 0

private fun parent(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }

private fun directory(path: String) {
    var current = ""
    for (part in path.split('/').filter { it.isNotEmpty() }) {
        current += "/$part"
        if (!S_ISDIR(Os.lstat(current).st_mode))
            throw AsrException.ModelUnavailable("model directory must not traverse symlinks or non-directories")
    }
}

private fun regular(path: String) {
    directory(parent(path))
    if (!S_ISREG(Os.lstat(path).st_mode))
        throw AsrException.ModelUnavailable("model file must be regular and not a symlink")
}

internal fun checkAndroidModelFile(path: String) = fileIo {
    val local = modelPath(path)
    regular(local)
    if (!Os.access(local, R_OK)) throw AsrException.ModelUnavailable("local model file is not readable")
}

private object AndroidModelFs : ModelFs {
    override fun checkDirectory(path: String) = fileIo { directory(modelPath(path)) }

    override fun createDirectory(path: String) = fileIo {
        val local = modelPath(path)
        directory(parent(local))
        Os.mkdir(local, 448) // 0700, exclusive
    }

    override fun read(path: String): StoreReader = fileIo {
        val local = modelPath(path)
        regular(local) // reject stable special files before opening
        val fd = Os.open(local, O_RDONLY or O_NOFOLLOW or O_NONBLOCK or closeOnExecFlag(), 0)
        try {
            if (!S_ISREG(Os.fstat(fd).st_mode))
                throw AsrException.ModelUnavailable("model file must be regular and not a symlink")
        } catch (failure: Throwable) {
            try { Os.close(fd) } catch (cleanup: Throwable) { if (failure !== cleanup) failure.addSuppressed(cleanup) }
            throw failure
        }
        object : StoreReader {
            override fun read(buffer: ByteArray): Int = fileIo {
                var n: Int
                while (true) {
                    try { n = Os.read(fd, buffer, 0, buffer.size); break }
                    catch (e: ErrnoException) { if (e.errno != EINTR) throw e }
                }
                if (n == 0) -1 else n
            }
            override fun close() = fileIo { Os.close(fd) }
        }
    }

    override fun writeNew(path: String): StoreWriter = fileIo {
        val local = modelPath(path)
        directory(parent(local))
        val fd = Os.open(local, O_WRONLY or O_CREAT or O_EXCL or O_NOFOLLOW or closeOnExecFlag(), 384) // 0600
        object : StoreWriter {
            override fun write(buffer: ByteArray, count: Int) = fileIo {
                var offset = 0
                while (offset < count) {
                    val n = try { Os.write(fd, buffer, offset, count - offset) }
                    catch (e: ErrnoException) { if (e.errno == EINTR) continue else throw e }
                    if (n <= 0) throw AsrException.ModelUnavailable("local model write made no progress")
                    offset += n
                }
            }
            override fun close() = fileIo { Os.close(fd) }
        }
    }

    override fun removeFile(path: String) = fileIo {
        val local = modelPath(path)
        regular(local)
        Os.remove(local)
    }
    override fun removeDirectory(path: String) = fileIo {
        val local = modelPath(path)
        directory(local)
        Os.remove(local)
    }

    override fun sha256(): StoreDigest = object : StoreDigest {
        private val digest = MessageDigest.getInstance("SHA-256")
        override fun update(buffer: ByteArray, count: Int) = digest.update(buffer, 0, count)
        override fun finish() = digest.digest().hex()
        override fun close() = Unit
    }
}

internal actual fun modelFs(): ModelFs = AndroidModelFs
