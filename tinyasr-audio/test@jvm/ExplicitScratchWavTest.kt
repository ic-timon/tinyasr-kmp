package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.runTest
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.test.*

/** JVM scratch test port only, not a platform file API shipped by G8-02. */
private class ScratchDestination(private val root:Path,private val fail:Boolean):WavDestination {
    val stage=root.resolve("attempt.part")
    val final=root.resolve("recording.wav")
    private val file=RandomAccessFile(stage.toFile(),"rw")
    private var fileClosed=false
    var aborts=0
    override suspend fun writeAt(position:Long,bytes:ByteArray,offset:Int,count:Int):Int {
        if(fail && position>44)error("injected scratch write failure")
        file.seek(position)
        val n=minOf(5,count)
        file.write(bytes,offset,n)
        return n
    }
    override suspend fun truncate(length:Long){file.setLength(length)}
    override suspend fun prepareCommit(){file.fd.sync();file.close();fileClosed=true}
    override fun commit(){
        check(!Files.exists(final))
        Files.move(stage,final,StandardCopyOption.ATOMIC_MOVE)
    }
    override suspend fun abort(){
        aborts++
        if(!fileClosed){file.close();fileClosed=true}
        Files.deleteIfExists(stage)
    }
}

class ExplicitScratchWavTest {
    @Test fun actualLocalScratchWavAndInterruptedStageCleanup() = runTest {
        val top=Files.createTempDirectory("tinyasr-wav-test-")
        try {
            val target=Files.createDirectory(top.resolve("success"))
            val destination=ScratchDestination(target,false)
            recordThrough(this,destination,floatArrayOf(-1f,0f,1f)){it.chunks.collect{}}
            assertFalse(Files.exists(destination.stage));assertTrue(Files.isRegularFile(destination.final))
            val bytes=Files.readAllBytes(destination.final)
            assertEquals(50,bytes.size)
            val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(42,b.getInt(4));assertEquals(16000,b.getInt(24));assertEquals(6,b.getInt(40))
            assertEquals(Short.MIN_VALUE,b.getShort(44));assertEquals(0.toShort(),b.getShort(46))
            assertEquals(Short.MAX_VALUE,b.getShort(48))
            val failed=ScratchDestination(Files.createDirectory(top.resolve("failed")),true)
            assertFailsWith<IllegalStateException> {
                recordThrough(this,failed,floatArrayOf(-1f,0f,1f,0.5f)){it.chunks.collect{}}
            }
            assertEquals(1,failed.aborts);assertFalse(Files.exists(failed.stage));assertFalse(Files.exists(failed.final))
        } finally {
            Files.walk(top).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach{Files.deleteIfExists(it)} }
        }
    }
}
