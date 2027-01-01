import top.aporia.tinyasr.*
import top.aporia.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/** Ordinary public factory consumer, no test-only/friend source or raw JNI.
 * Uses only host-supplied simulated state. Never arm and consume a grant. */
fun main() = runBlocking {
    val access = LinuxMicrophoneAccess()
    val host = createLinuxMicrophoneHost(access)
    access.foreground(true)
    check(host.inspect().permission == PermissionObservation.Unknown)
    check(runCatching { host.withMicrophone { error("unarmed") } }
        .exceptionOrNull().let { it is CaptureException && it.fault == CaptureFault.ScopeExpired })
    check(access.beginPermissionCheck())
    access.foreground(false) // simulated permission dialog focus transition
    check(!access.permissionResult(PermissionObservation.Denied))
    access.foreground(true)
    check(!access.explicitStart())
    host.withAuthorization {
        check(it is AuthorizationResult.Rejected && it.reason == CaptureFault.PermissionDenied)
    }
    val pending = LinuxMicrophoneAccess()
    val pendingHost = createLinuxMicrophoneHost(pending)
    pending.foreground(true)
    check(pending.beginPermissionCheck())
    pending.foreground(false)
    check(pending.permissionResult(PermissionObservation.Granted))
    check(!pending.explicitStart()) // dialog is not a foreground Start
    pending.foreground(true)
    check(pending.explicitStart())
    pending.foreground(false) // actual loss simulated BEFORE consuming grant
    pending.foreground(true)
    pendingHost.withAuthorization {
        check(it is AuthorizationResult.Rejected && it.reason == CaptureFault.HostInactive)
    }

    println("PASS source-free Linux PulseAudio public gates; no device")
    linkOnly()
}

/** Deliberate internal model-free loader probe, not public API use. Invokes
 * only version and stale token status; neither can initialize CoreAudio.
 * Never call prepare/start or any OS permission/device query. */
fun linkOnly() {
    if(System.getenv("TINYASR_AUDIO_EXPECT_ARCH")=="arm64") wrongArchExtraction()
    val runtime = Class.forName("top.aporia.tinyasr.audio.AudioJvmRuntime")
    val owner = runtime.getField("INSTANCE").get(null)
    runtime.getMethod("ensureLoaded").invoke(owner)
    runtime.getMethod("ensureLoaded").invoke(owner)
    val bindings = Class.forName("top.aporia.tinyasr.audio.MacJniBindings")
    val receiver = bindings.getField("INSTANCE").get(null)
    check(bindings.getMethod("version").invoke(receiver) == 1)
    check(bindings.getMethod("status", Long::class.javaPrimitiveType).invoke(receiver, 0L) == 11)
    println("PASS packaged same-codeSource audio JNI ABI1 and stale token; no device")
}

/** Actual packaged ARM64 header, opposite machine in an inert 64-byte
 * fixture. Exercise extraction guard directly, never call System.load. */
fun wrongArchExtraction() {
    val pkg="top.aporia.tinyasr.audio."
    val runtime=Class.forName(pkg+"AudioJvmRuntime")
    val path=Path.of(runtime.protectionDomain.codeSource.location.toURI())
    val header=java.util.jar.JarFile(path.toFile()).use { jar ->
        jar.getInputStream(jar.getJarEntry("tinyasr/audio/runtime/linux-arm64/libtinyasr-linux-capture.so")).use {
            it.readNBytes(64)
        }
    }
    check(header.size==64 && ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getShort(18).toInt()==183)
    val manifestClass=Class.forName(pkg+"AudioRuntimeManifest")
    fun manifest(bytes:ByteArray):Any {
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        return manifestClass.getConstructor(Int::class.javaPrimitiveType,String::class.java).newInstance(64,digest)
    }
    val platformClass=Class.forName(pkg+"AudioJvmPlatform")
    val platform=platformClass.enumConstants.single { (it as Enum<*>).name=="LINUX_ARM64" }
    val extraction=Class.forName(pkg+"AudioRuntimeExtraction")
    val companion=extraction.getField("Companion").get(null)
    val root=Path.of(checkNotNull(System.getenv("TINYASR_AUDIO_TEST_TMP")))
    val method=companion.javaClass.getMethod("extract",Path::class.java,manifestClass,java.io.InputStream::class.java,platformClass)
    // Positive control: same inert header, same root, same resource
    // extraction path. Successful extraction is not native code loading.
    (method.invoke(companion,root,manifest(header),header.inputStream(),platform) as AutoCloseable).close()
    Files.newDirectoryStream(root).use { check(!it.iterator().hasNext()) }
    val wrong=header.copyOf()
    ByteBuffer.wrap(wrong).order(ByteOrder.LITTLE_ENDIAN).putShort(18,62.toShort())
    val failure=runCatching {
        val value=method.invoke(companion,root,manifest(wrong),wrong.inputStream(),platform)
        (value as AutoCloseable).close()
        error("wrong architecture admitted")
    }.exceptionOrNull()
    check(failure is java.lang.reflect.InvocationTargetException && failure.cause is IllegalArgumentException &&
        failure.cause?.message=="audio ELF architecture/header mismatch")
    Files.newDirectoryStream(root).use { check(!it.iterator().hasNext()) }
    println("PASS ARM64 audio opposite ELF architecture rejected by extraction; no load (positive inert control and specific header rejection)")
}
