package io.github.ictimon.tinyasr

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.io.IOException

private inline fun <T> fileIo(action: () -> T): T = try { action() }
catch (_: NoSuchFileException) { throw AsrException.ModelMissing("local model file or directory missing") }
catch (_: IOException) { throw AsrException.ModelUnavailable("local model filesystem operation failed") }
catch (_: SecurityException) { throw AsrException.ModelUnavailable("local model filesystem access denied") }

private object JvmModelFs : ModelFs {
    private fun toPath(value: String) = Path.of(modelPath(value))
    private fun attributes(p: Path) = Files.readAttributes(p, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

    private fun directory(p: Path) {
        var current = p.root
        for (part in p) {
            current = current.resolve(part)
            if (!attributes(current).isDirectory)
                throw AsrException.ModelUnavailable("model directory must not traverse symlinks or non-directories")
        }
    }

    override fun checkDirectory(path: String) = fileIo { directory(toPath(path)) }

    override fun createDirectory(path: String) = fileIo {
        val p = toPath(path)
        directory(p.parent)
        Files.createDirectory(p, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        Unit
    }

    override fun read(path: String): StoreReader = fileIo {
        val p = toPath(path)
        directory(p.parent)
        if (!attributes(p).isRegularFile) throw AsrException.ModelUnavailable("model file must be regular and not a symlink")
        val input = Files.newInputStream(p, READ, NOFOLLOW_LINKS)
        object : StoreReader {
            override fun read(buffer: ByteArray): Int = fileIo { input.read(buffer) }
            override fun close() = fileIo { input.close() }
        }
    }

    override fun writeNew(path: String): StoreWriter = fileIo {
        val p = toPath(path)
        directory(p.parent)
        val output = Files.newOutputStream(p, CREATE_NEW, WRITE, NOFOLLOW_LINKS)
        object : StoreWriter {
            override fun write(buffer: ByteArray, count: Int) = fileIo { output.write(buffer, 0, count) }
            override fun close() = fileIo { output.close() }
        }
    }

    override fun removeFile(path: String) = fileIo {
        val p = toPath(path); directory(p.parent)
        Files.delete(p)
    }
    override fun removeDirectory(path: String) = fileIo {
        val p = toPath(path); directory(p.parent)
        if (!attributes(p).isDirectory) throw AsrException.ModelUnavailable("owned model directory changed")
        Files.delete(p)
    }

    override fun sha256(): StoreDigest = object : StoreDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        override fun update(buffer: ByteArray, count: Int) = digest.update(buffer, 0, count)
        override fun finish() = digest.digest().hex()
        override fun close() = Unit
    }
}

internal actual fun modelFs(): ModelFs = JvmModelFs
