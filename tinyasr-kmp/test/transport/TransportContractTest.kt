package io.github.ictimon.tinyasr.internal.transport

import kotlin.coroutines.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import io.github.ictimon.tinyasr.internal.events.*

/** All fake implementations complete immediately; no scheduler/model/env. */
private fun runImmediate(block: suspend () -> Unit) {
    var result: Result<Unit>? = null
    block.startCoroutine(object : Continuation<Unit> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(value: Result<Unit>) { result = value }
    })
    checkNotNull(result) { "deterministic fake unexpectedly suspended" }.getOrThrow()
}

class TransportContractTest {
    private val file = TransportRequest(TransportMode.FILE, "en")
    private val live = TransportRequest(TransportMode.LIVE, "zh-Hans")
    private val pcm = floatArrayOf(0.25f, -0.5f)
    private val word = """{"text":"word","start":0,"end":0.5}"""
    private val commit = """[{"type":"commit","words":[$word]}]"""

    @Test fun fileDrainsActualBatchesAndPostFinishTail() = runImmediate {
        val batches = GoldenFilePackets.batches
        assertEquals(4, batches.size)
        val transport = ScriptedTransport(listOf(SessionScript(file, listOf(
            Step.Push(pcm), Step.Wire(batches[0]), Step.Wire(null),
            Step.Push(pcm), Step.Wire(batches[1]), Step.Wire(batches[2]), Step.Wire(null),
            Step.Finish, Step.Wire(batches[3], true), Step.Wire(null, true), Step.Close,
        ))))
        val info = transport.info()
        assertEquals(10, info.abiVersion)
        assertTrue("en" in info.languages)
        assertEquals(5120, info.preferredChunkFramesByLanguage["en"])
        assertEquals(10240, info.preferredChunkFramesByLanguage["zh-Hans"])
        val session = transport.create(file)
        assertEquals(TransportMode.FILE, session.mode)
        val words = mutableListOf<TimedUnit>()
        suspend fun drain(end: TransportRead) {
            while (true) {
                when (val packet = session.next()) {
                    is TransportRead.FileUnits -> words += packet.units
                    else -> { assertEquals(end, packet); return }
                }
            }
        }
        try {
            session.push(pcm)
            drain(TransportRead.AwaitingInput)
            assertEquals(17, words.size)
            session.push(pcm)
            drain(TransportRead.AwaitingInput)
            assertEquals(51, words.size)
            session.finish()
            drain(TransportRead.Drained)
            assertEquals(68, words.size)
            assertEquals("Although", words.first().text)
            assertEquals(1.64.seconds, words.first().end) // file, not live 1.60!
            assertEquals(35.2.seconds, words.last().end)
            assertEquals(batches.flatMap { NativeEventParser().parseFileUnits(it) }, words)
        } finally { session.close() }
        transport.assertExhausted()
        assertEquals(listOf(TransportOperation.INFO, TransportOperation.CREATE), transport.calls)
    }

    @Test fun liveEmptyPacketEouAndFinishPacketAreNotTerminal() = runImmediate {
        val finish = """[{"type":"eou","at":1,"p":0.8},{"type":"replace","words":[{"text":"新","start":0,"end":1,"join":true}]}]"""
        val t = ScriptedTransport(listOf(SessionScript(live, listOf(
            Step.Push(pcm), Step.Wire("[]"), Step.LiveEmpty(),
            Step.Push(pcm), Step.Wire(commit), Step.LiveEmpty(),
            Step.Finish, Step.Wire(finish, true), Step.LiveEmpty(true), Step.Close,
        ))))
        val s = t.create(live)
        try {
            s.push(pcm)
            assertEquals(TransportRead.LiveEvents(emptyList()), s.next())
            assertEquals(TransportRead.AwaitingInput, s.next())
            s.push(pcm)
            assertEquals(NativeEvent.Commit(listOf(TimedUnit("word",0.seconds,0.5.seconds,false))),
                assertIs<TransportRead.LiveEvents>(s.next()).events.single())
            assertEquals(TransportRead.AwaitingInput, s.next())
            s.finish()
            val events = assertIs<TransportRead.LiveEvents>(s.next()).events
            assertEquals(listOf(NativeEvent.End(Eou(1.seconds,0.8f)), NativeEvent.Replace(listOf(TimedUnit("新",0.seconds,1.seconds,true)))), events)
            assertEquals(TransportRead.Drained, s.next())
        } finally { s.close() }
        t.assertExhausted()
    }

    @Test fun fileEmptyArrayAndCrossBatchJoinArePreserved() = runImmediate {
        val joined = """[{"text":"字","start":0.5,"end":0.6,"join":true}]"""
        val t = ScriptedTransport(listOf(SessionScript(file,listOf(
            Step.Push(pcm), Step.Wire("[]"), Step.Wire("[$word]"), Step.Wire(null),
            Step.Finish, Step.Wire(joined,true), Step.Wire(null,true), Step.Close,
        ))))
        val s = t.create(file)
        s.push(pcm)
        assertEquals(TransportRead.FileUnits(emptyList()),s.next())
        assertFalse(assertIs<TransportRead.FileUnits>(s.next()).units.single().joinPrevious)
        assertEquals(TransportRead.AwaitingInput,s.next())
        s.finish()
        assertTrue(assertIs<TransportRead.FileUnits>(s.next()).units.single().joinPrevious)
        assertEquals(TransportRead.Drained,s.next())
        s.close()
        t.assertExhausted()
    }

    @Test fun separateSessionsAndCallerArrayReuse() = runImmediate {
        val other = floatArrayOf(0.75f)
        val t = ScriptedTransport(listOf(
            SessionScript(live, listOf(Step.Push(pcm.copyOf()),Step.Wire(commit),Step.LiveEmpty(),Step.Close)),
            SessionScript(file,listOf(Step.Push(other.copyOf()),Step.Wire("[$word]"),Step.Wire(null),Step.Close)),
        ))
        val a = t.create(live)
        val b = t.create(file)
        val caller = pcm.copyOf()
        a.push(caller)
        caller.fill(1f)
        b.push(other)
        other.fill(-1f)
        assertContentEquals(pcm,t.sessions[0].copiedPcm.single())
        assertContentEquals(floatArrayOf(0.75f),t.sessions[1].copiedPcm.single())
        assertIs<TransportRead.FileUnits>(b.next())
        assertIs<TransportRead.LiveEvents>(a.next())
        assertEquals(TransportRead.AwaitingInput,a.next())
        assertEquals(TransportRead.AwaitingInput,b.next())
        b.close()
        a.close()
        t.assertExhausted()
    }

    @Test fun lidNoDecisionLowConfidenceAndFailureAreDistinct() = runImmediate {
        val ordered = listOf("zh-Hant","zh-Hans","yue","en")
        val t = ScriptedTransport(lidScripts=listOf(
            LidScript(pcm,ordered,1,"yue",0.294944465f),
            LidScript(pcm,ordered,0,"",0f),
            LidScript(pcm,ordered,-1,"",0f),
            LidScript(pcm,ordered,1,"en",Float.NaN),
        ))
        assertEquals(TransportLidResult.Candidate("yue",0.294944465f), t.detectLanguage(pcm,ordered))
        assertEquals(TransportLidResult.NoDecision,t.detectLanguage(pcm,ordered))
        val fail = assertFailsWith<TransportFailure> { t.detectLanguage(pcm,ordered) }
        assertEquals(TransportOperation.DETECT_LANGUAGE,fail.operation)
        assertEquals(TransportFailureKind.BACKEND,fail.kind)
        val invalid = assertFailsWith<TransportFailure> { t.detectLanguage(pcm,ordered) }
        assertEquals(TransportFailureKind.PROTOCOL,invalid.kind)
        t.assertExhausted()
    }

    @Test fun malformedAndOversizedNativePacketsAreTypedFailureNotDrain() = runImmediate {
        for ((request, payload) in listOf(
            live to """[{"type":"eou","at":+1,"p":0.5}]""",
            file to """[{"text":"x","start":0,"end":1,"future":garbage}]""",
            file to """[{"type":"commit","words":[]}]""",
            live to "[$word]",
            live to null,
            file to """[{"text":"too long","start":0,"end":1}]""",
        )) {
            val t = ScriptedTransport(listOf(SessionScript(request,listOf(Step.Finish,Step.Wire(payload,true),Step.Close))),
                limits=EventLimits(textChars=4))
            val s = t.create(request)
            try {
                s.finish()
                val e = assertFailsWith<TransportFailure> { s.next() }
                assertEquals(TransportOperation.NEXT,e.operation)
                assertEquals(if (payload==null) TransportFailureKind.BACKEND else TransportFailureKind.PROTOCOL,e.kind)
            } finally { s.close() }
            t.assertExhausted()
        }
    }

    @Test fun createAndPushFinishNextCloseFailuresRemainTyped() = runImmediate {
        val t = ScriptedTransport(createFailure=TransportFailureKind.UNSUPPORTED)
        val create = assertFailsWith<TransportFailure> { t.create(file) }
        assertEquals(TransportOperation.CREATE,create.operation)
        assertTrue(t.sessions.isEmpty())
        for (op in listOf(TransportOperation.PUSH,TransportOperation.NEXT,TransportOperation.FINISH,TransportOperation.CLOSE)) {
            val script = if (op==TransportOperation.CLOSE) listOf(Step.Fail(op,TransportFailureKind.BACKEND))
                else listOf(Step.Fail(op,TransportFailureKind.BACKEND),Step.Close)
            val transport = ScriptedTransport(listOf(SessionScript(file,script)))
            val s = transport.create(file)
            val failure = assertFailsWith<TransportFailure> {
                when (op) {
                    TransportOperation.PUSH -> s.push(pcm)
                    TransportOperation.NEXT -> s.next()
                    TransportOperation.FINISH -> s.finish()
                    TransportOperation.CLOSE -> s.close()
                    else -> error("unexpected operation")
                }
            }
            assertEquals(op,failure.operation)
            assertEquals(TransportFailureKind.BACKEND,failure.kind)
            if (op!=TransportOperation.CLOSE) s.close()
            transport.assertExhausted()
        }
    }

    @Test fun oversizedPushFailsWithoutNativePayloadAndCloseDoesNotFinish() = runImmediate {
        val t=ScriptedTransport(listOf(SessionScript(file,listOf(Step.Close))))
        val s=t.create(file)
        val failure=assertFailsWith<TransportFailure> { s.push(FloatArray(16001)) }
        assertEquals(TransportFailureKind.RESOURCE_LIMIT,failure.kind)
        assertEquals(TransportOperation.PUSH,failure.operation)
        s.close()
        assertEquals(listOf(TransportOperation.PUSH,TransportOperation.CLOSE),t.sessions.single().calls)
        assertTrue(t.sessions.single().copiedPcm.isEmpty())
        t.assertExhausted()
    }
}
