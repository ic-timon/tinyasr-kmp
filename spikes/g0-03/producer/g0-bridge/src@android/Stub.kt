package spike

private object NativeCall {
    init { System.loadLibrary("g0stub") }
    external fun read(): Int
}
actual fun stubValue(): Int = NativeCall.read()
