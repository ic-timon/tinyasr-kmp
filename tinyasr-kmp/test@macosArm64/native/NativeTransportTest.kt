@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.ictimon.tinyasr.internal.nativebridge

import kotlinx.cinterop.*
import kotlin.test.*
import io.github.ictimon.tinyasr.internal.events.NativeEventParser
import io.github.ictimon.tinyasr.internal.transport.*

/** Model-free tests of the actual Native C-string ownership boundary.
 * Real model contract tests run in the independent artifact consumer.
 */
class NativeTransportTest {
    @Test fun strictUtf8AndOwnedNativeCopy() = memScoped {
        val value = "粤語🙂 e\u0301"
        val bytes = nativeUtf8Input(value, TransportOperation.CREATE, 4096)
        assertContentEquals(byteArrayOf(0xF0.toByte(),0x9F.toByte(),0x99.toByte(),0x82.toByte()), nativeUtf8Input("🙂",TransportOperation.CREATE,16))
        val buf = allocArray<ByteVar>(bytes.size + 1)
        for (i in bytes.indices) buf[i] = bytes[i]
        buf[bytes.size] = 0
        val copy = ownedNativeText(buf,TransportOperation.NEXT,4096)
        for (i in bytes.indices) buf[i] = 0
        assertEquals(value,copy)
        assertEquals("",ownedNativeText(buf,TransportOperation.NEXT,4096))
        assertNull(ownedNativeText(null,TransportOperation.NEXT,4096))
        val emptyJson = "[]".cstr.ptr
        assertEquals(emptyList(),NativeEventParser().parse(ownedNativeText(emptyJson,TransportOperation.NEXT,4096)!!))
        assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { nativeUtf8Input("a\u0000b",TransportOperation.CREATE,16) }.kind)
        assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { nativeUtf8Input("\uD800",TransportOperation.CREATE,16) }.kind)
        assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { nativeUtf8Input("🙂",TransportOperation.CREATE,3) }.kind)
        assertEquals(TransportFailureKind.RESOURCE_LIMIT,assertFailsWith<TransportFailure> { ownedNativeText("abcd".cstr.ptr,TransportOperation.NEXT,3) }.kind)
        val malformed = allocArray<ByteVar>(3)
        malformed[0]=0xC0.toByte(); malformed[1]=0x80.toByte(); malformed[2]=0
        assertEquals(TransportFailureKind.PROTOCOL,assertFailsWith<TransportFailure> { ownedNativeText(malformed,TransportOperation.NEXT,16) }.kind)
    }

    @Test fun actualNativeOpenFailureIsTypedWithoutLeakingRawPath() {
        val missing = "/__tinyasr_nonexistent_model__"
        val failed = assertFailsWith<TransportFailure> { NativeTransport.open(missing,missing) }
        assertEquals(TransportFailureKind.BACKEND,failed.kind)
        assertEquals(TransportOperation.CREATE,failed.operation)
        assertFalse(failed.message.orEmpty().contains(missing))
        assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { NativeTransport.open("\u0000",missing) }.kind)
        assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { NativeTransport.open(missing,missing,lidModel=byteArrayOf(1)) }.kind)
    }
}
