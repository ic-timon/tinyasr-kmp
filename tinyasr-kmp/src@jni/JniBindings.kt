package io.github.ictimon.tinyasr.internal.jni

/** JNI signatures are internal implementation details shared by JVM/Android.
 * Positive opaque tokens, never C pointers; raw handles do not cross the
 * internal RecognitionTransport boundary. The JVM adapter resolves the packaged runtime; Android packaging is a
 * later gate. Raw JNI tests explicitly load a scratch-built library.
 */
internal object JniBindings {
    const val MODEL = 1
    const val FILE = 2
    const val LIVE = 3
    const val LID = 4
    const val MAX_PUSH_FRAMES = 16_000
    const val MAX_LID_FRAMES = 480_000

    external fun version(): Int
    external fun openModel(asrPath: ByteArray, vadPath: ByteArray, paraPath: ByteArray?): Long
    external fun modelLangCount(model: Long): Int
    external fun modelLang(model: Long, index: Int): ByteArray
    external fun modelChunkMs(model: Long): Int
    external fun openLid(model: ByteArray, vad: ByteArray): Long
    fun createSession(model: Long, mode: Int, lang: ByteArray, beam: Int,
                      title: ByteArray? = null, description: ByteArray? = null,
                      caption: ByteArray? = null, score: Float = 0f): Long =
        createSessionWithContext(model, mode, lang, beam, title, description, caption, score)
    private external fun createSessionWithContext(model: Long, mode: Int, lang: ByteArray, beam: Int,
                                                   title: ByteArray?, description: ByteArray?,
                                                   caption: ByteArray?, score: Float): Long
    external fun push(session: Long, mode: Int, pcm: FloatArray, offset: Int, count: Int): ByteArray?
    external fun fileNext(session: Long): ByteArray?
    external fun finish(session: Long, mode: Int): ByteArray?
    external fun detect(lid: Long, pcm: FloatArray, offset: Int, count: Int, candidates: ByteArray, probability: FloatArray): ByteArray?
    external fun closeHandle(handle: Long, kind: Int)
}

// Constructed via JNI ThrowNew with ASCII-only diagnostic strings.
internal class NativeProtocolException(message: String) : Exception(message)
internal class NativeLimitException(message: String) : Exception(message)
