/** Deliberate internal model-free loader probe, not public API use. Invokes
 * only version and stale token status; neither can initialize CoreAudio.
 * Never call prepare/start or any OS permission/device query. */
fun main() {
    val runtime = Class.forName("io.github.ictimon.tinyasr.audio.AudioJvmRuntime")
    val owner = runtime.getField("INSTANCE").get(null)
    runtime.getMethod("ensureLoaded").invoke(owner)
    runtime.getMethod("ensureLoaded").invoke(owner)
    val bindings = Class.forName("io.github.ictimon.tinyasr.audio.MacJniBindings")
    val receiver = bindings.getField("INSTANCE").get(null)
    check(bindings.getMethod("version").invoke(receiver) == 1)
    check(bindings.getMethod("status", Long::class.javaPrimitiveType).invoke(receiver, 0L) == 11)
    println("PASS packaged same-codeSource audio JNI ABI1 and stale token; no device")
}
