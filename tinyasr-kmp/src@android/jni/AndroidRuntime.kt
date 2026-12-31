package io.github.ictimon.tinyasr.internal.jni

import android.os.Build
import android.os.Process
import io.github.ictimon.tinyasr.internal.transport.TransportFailure
import io.github.ictimon.tinyasr.internal.transport.TransportFailureKind
import io.github.ictimon.tinyasr.internal.transport.TransportOperation

private fun unsupported(message: String) = TransportFailure(
    TransportOperation.CREATE, TransportFailureKind.UNSUPPORTED, message,
)

/** Process bitness and advertised ABIs gate entry. Android's own linker
 * selects the executable ABI in the app's native library namespace. */
internal fun checkAndroidRuntime(sdk: Int, is64Bit: Boolean, supportedAbis: List<String>) {
    if (sdk < 23 || !is64Bit || supportedAbis.none { it == "arm64-v8a" || it == "x86_64" })
        throw unsupported("unsupported Android API/ABI")
}

/** Synchronized admission usable by deterministic host tests, with no
 * native execution. Production binds its sole instance to the fixed
 * Android loader below. */
internal class AndroidAdmission {
    private val gate = Any()
    private var attempted = false
    private var loaded = false
    private var failure: TransportFailure? = null

    fun ensureLoaded(checkPlatform: () -> Unit, load: () -> Unit, version: () -> Int) = synchronized(gate) {
        if (loaded) return@synchronized
        failure?.let { throw it }
        if (attempted) throw unsupported("Android JNI runtime admission already attempted")
        attempted = true
        try {
            checkPlatform()
            load()
            if (version() != 10) throw unsupported("unsupported Android native ABI")
            loaded = true
        } catch (e: TransportFailure) {
            failure = e
            throw e
        } catch (_: UnsatisfiedLinkError) {
            throw unsupported("Android JNI runtime could not be linked").also { failure = it }
        } catch (e: Exception) {
            throw unsupported("Android JNI runtime unavailable: ${e::class.simpleName}").also { failure = it }
        }
    }
}

/** Package loader, not user-path discovery. Exactly one admission per
 * classloader; never mix manual/raw JNI loads with this entry. */
internal object AndroidRuntime {
    private val admission = AndroidAdmission()

    fun ensureLoaded() = admission.ensureLoaded(
        checkPlatform = {
            checkAndroidRuntime(Build.VERSION.SDK_INT, Process.is64Bit(), Build.SUPPORTED_64_BIT_ABIS.toList())
            check(AndroidRuntime::class.java.classLoader === JniBindings::class.java.classLoader) { "split JNI bindings" }
        },
        load = { System.loadLibrary("tinyasr-jni") },
        version = JniBindings::version,
    )
}

internal object AndroidTransport {
    fun open(asrPath: String, vadPath: String, paragraphPath: String? = null,
             lidModel: ByteArray? = null, lidVad: ByteArray? = null): JniTransport {
        AndroidRuntime.ensureLoaded()
        return JniTransport.open(asrPath, vadPath, paragraphPath, lidModel, lidVad)
    }
}
