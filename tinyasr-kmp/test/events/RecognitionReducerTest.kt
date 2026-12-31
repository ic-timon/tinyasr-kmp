package io.github.ictimon.tinyasr.internal.events

import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

class RecognitionReducerTest {
    @Test fun actualLongGoldenReplaceAndOrderedEou() {
        val reducer = RecognitionReducer()
        val snapshots = GoldenEvents.en_repeat.flatMap(reducer::accept)
        assertTrue(snapshots.zipWithNext().all { (a, b) -> b.revision == a.revision + 1 })
        val confirmed = snapshots.last().confirmed
        assertEquals(68, confirmed.size)
        assertEquals("Although", confirmed.first().text)
        assertEquals(1.36.seconds, confirmed.first().start)
        assertEquals(1.60.seconds, confirmed.first().end)
        val events = GoldenEvents.en_repeat.flatMap(NativeEventParser()::parse)
        assertEquals(4, events.count { it is NativeEvent.Commit })
        val replace = events.filterIsInstance<NativeEvent.Replace>().single()
        val committed = events.filterIsInstance<NativeEvent.Commit>().flatMap { it.units }
        assertEquals(68, replace.units.size)
        assertEquals(committed, replace.units) // This real trace alone cannot detect ignored replace.
        assertEquals(replace.units, confirmed.toList())
        val eous = snapshots.flatMap { it.endOfUtterances }
        assertEquals(events.filterIsInstance<NativeEvent.End>().map { it.notification }, eous)
        assertEquals(9, eous.size)
        assertTrue(snapshots.all { it.completion == null })
        val final = reducer.finish(RecognitionCompletion.SPEECH)
        assertEquals(snapshots.last().revision + 1, final.revision)
        assertEquals(RecognitionCompletion.SPEECH, final.completion)
        assertFailsWith<IllegalStateException> { reducer.finish(RecognitionCompletion.SPEECH) }
        assertFailsWith<IllegalStateException> { reducer.accept("[]") }
    }

    @Test fun syntheticChangedShorterReplaceReplacesConfirmedAndClearsDraft() {
        val r = RecognitionReducer()
        val first = r.accept("""[{"type":"commit","words":[{"text":"old","start":0,"end":0.5}]}]""").single()
        val second = r.accept("""[{"type":"commit","words":[{"text":"words","start":0.5,"end":1}]}]""").single()
        val partial = r.accept("""[{"type":"partial","open":[{"text":"draft","start":1,"end":1.5}],"tail":[{"text":"tail","start":1.6,"end":2}]}]""").single()
        assertEquals("old words draft tail", partial.text)
        val replaced = r.accept("""[{"type":"replace","words":[{"text":"新","start":0.1,"end":0.7,"join":true}]}]""").single()
        assertEquals(1, replaced.confirmed.size)
        assertEquals(TimedUnit("新", 0.1.seconds, 0.7.seconds, true), replaced.confirmed.single())
        assertTrue(replaced.draft.isEmpty())
        assertEquals("新", replaced.text)
        assertEquals("old", first.text)
        assertEquals("old words", second.text)
        assertEquals("old words draft tail", partial.text)
        assertEquals(listOf(1L,2L,3L,4L), listOf(first,second,partial,replaced).map { it.revision })
        val final = r.finish(RecognitionCompletion.SPEECH)
        assertEquals(5L, final.revision)
        assertEquals("新", final.text)
        assertFailsWith<IllegalStateException> { r.finish(RecognitionCompletion.SPEECH) }
    }

    @Test fun repeatedPartialReplacesDraftAndSharesConfirmed() {
        val r = RecognitionReducer()
        val base = r.accept("""[{"type":"commit","words":[{"text":"a","start":0,"end":0.2}]}]""").single()
        val raw = """[{"type":"partial","open":[{"text":"b","start":0.2,"end":0.4}],"tail":[{"text":"c","start":0.4,"end":0.6,"join":true}]}]"""
        val x = r.accept(raw).single()
        val y = r.accept(raw).single()
        assertSame(base.confirmed, x.confirmed)
        assertSame(x.confirmed, y.confirmed)
        assertEquals("a bc", y.text)
        assertEquals(2, y.draft.size)
        assertEquals(x.revision+1, y.revision)
        assertEquals("a", base.text)
        assertEquals("a bc", x.text)
        r.abort()
        assertFailsWith<IllegalStateException> { r.finish(RecognitionCompletion.SPEECH) }
    }

    @Test fun actualMandarinAndCantoneseTimingAndJoin() {
        val z = RecognitionReducer()
        GoldenEvents.zh.forEach { z.accept(it) }
        val zh = z.finish(RecognitionCompletion.SPEECH)
        assertEquals("他称他制作了一个 WiFi 门铃。", zh.text)
        assertEquals("他", zh.confirmed.first().text)
        assertEquals(1.04.seconds, zh.confirmed.first().start)
        assertEquals(1.08.seconds, zh.confirmed.first().end)
        assertTrue(zh.confirmed[1].joinPrevious)
        assertTrue(zh.confirmed.all { it.start >= 0.seconds && it.start <= it.end })
        val y = RecognitionReducer()
        GoldenEvents.yue.forEach { y.accept(it) }
        val yue = y.finish(RecognitionCompletion.SPEECH)
        assertEquals(1, yue.confirmed.size)
        assertEquals("咖喱依據液體含量多寡而有乾或十之分。", yue.text)
        assertEquals(0.76.seconds, yue.confirmed.single().start)
        assertEquals(4.08.seconds, yue.confirmed.single().end)
    }

    @Test fun syntheticMultipleEouAndNewlinePreservesOrder() {
        val r = RecognitionReducer()
        val snapshots = r.accept("""[{"type":"commit","words":[{"text":"A","start":0,"end":0.1},{"text":"\n","start":0.1,"end":0.1,"join":true},{"text":"B","start":0.1,"end":0.3,"join":true}]},{"type":"eou","at":0.4,"p":0.2},{"type":"eou","at":0.5,"p":0.8}]""")
        assertEquals("A\nB", snapshots.last().text)
        assertEquals(listOf(Eou(0.4.seconds,0.2f),Eou(0.5.seconds,0.8f)), snapshots.flatMap { it.endOfUtterances })
        assertTrue(snapshots.all { it.completion == null })
    }

    @Test fun silenceRequiresExplicitNormalCompletionAndAbortDoesNotSucceed() {
        val r = RecognitionReducer()
        GoldenEvents.silence.forEach { r.accept(it) }
        val terminal = r.finish(RecognitionCompletion.NO_SPEECH)
        assertEquals("", terminal.text)
        assertEquals(RecognitionCompletion.NO_SPEECH, terminal.completion)
        assertFailsWith<IllegalStateException> { r.finish(RecognitionCompletion.NO_SPEECH) }
        val active = RecognitionReducer()
        active.accept("""[{"type":"commit","words":[{"text":"speech","start":0,"end":0.1}]}]""")
        assertFailsWith<IllegalStateException> { active.finish(RecognitionCompletion.NO_SPEECH) }
        active.abort()
        assertFailsWith<IllegalStateException> { active.finish(RecognitionCompletion.SPEECH) }
    }

    @Test fun malformedBatchIsAtomicUnknownFieldsAllowed() {
        val r = RecognitionReducer()
        val valid = """{"type":"commit","future":{"x":1},"words":[{"text":"x","start":0,"end":1,"future":42}]}"""
        val malformed = listOf(
            "not-json", "{}", """[{"type":"new-kind"}]""",
            """[{"type":"commit","words":[{"text":"x","start":"0","end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":-1,"end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":1,"end":0}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0.0000000001,"end":0}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0,"end":1,"join":null}]}]""",
            """[{"type":"eou","at":1,"p":"0.5"}]""",
            "[] trailing",
            """[{"type":"commit","type":"partial","words":[]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0,"\u0073tart":1,"end":2}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0,"end":1,"join":"true"}]}]""",
            """[{"type":"eou","at":1,"p":2}]""",
            """[$valid,{"type":"partial","open":[]}]""",
        )
        for (raw in malformed) assertFailsWith<EventProtocolException> { r.accept(raw) }
        val result = r.accept("[$valid]").single()
        assertEquals(1L, result.revision)
        assertEquals("x", result.text)
        assertEquals(0, r.accept("[]").size)
    }

    @Test fun strictJsonGrammarRejectsMalformedTrailingEventAtomically() {
        val first = """{"type":"commit","words":[{"text":"valid","start":0,"end":1}]}"""
        val malformed = listOf(
            """{"type":"eou","at":1,"p":0.5,"future":garbage}""",
            """{"type":"eou","at":+1,"p":0.5}""",
            """{"type":"eou","at":01,"p":0.5}""",
            """{"type":"eou","at":1,"p":.5}""",
            """{"type":"eou","at":1,"p":0.5,"future":[nullish]}""",
            """{"type":"eou","at":1,"p":0.5,"future":{"a":[truefalse]}}""",
            """{"type":"eou","at":1,"p":0.5,"future":1.}""",
            """{"type":"eou","at":1,"p":0.5,"future":1e+}""",
            """{"type":"eou","at":1,"p":0.5,"future":-01}""",
            """{"type":"eou","at":1,"p":0.5,"future":NaN}""",
            """{"type":"eou","at":1,"p":0.5,"future":True}""",
            """{"type":"eou","at":1,"p":0.5,"future":[1,]}""",
            """{"type":"eou","at":1,"p":0.5,"future":{"a":1,}}""",
            """{"type":"eou","at":1,"p":0.5,"future":[1 2]}""",
            """{"type":"eou","at":1,"p":0.5,"future":{"a" 1}}""",
            """{"type":"eou","at":1,"p":0.5,"future":{a:1}}""",
            """{"type":"eou","at":1,"p":0.5,"future":"\x"}""",
            """{"type":"eou","at":1,"p":0.5,"future":"\u12G4"}""",
            """{"type":"eou","at":1,"p":0.5,"future":'x'}""",
            """{"type":"eou","at":1,"p":0.5,"future":[1}}""",
            """{"type":"eou","at":1,"p":0.5,"future":\u000B1}""",
            """{"type":"eou","at":1,"p":0.5,"future":\u00A01}""",
        ) + (0..31).map { code ->
            """{"type":"commit","words":[{"text":"a${code.toChar()}b","start":1,"end":2}]}"""
        }
        for (bad in malformed) {
            val reducer = RecognitionReducer()
            assertFailsWith<EventProtocolException>("malformed suffix: $bad") {
                reducer.accept("[$first,$bad]")
            }
            val subsequent = reducer.accept("[$first]").single()
            assertEquals(1L, subsequent.revision, "malformed suffix: $bad")
            assertEquals("valid", subsequent.text)
            assertEquals(1, subsequent.confirmed.size)
        }

        // A failed batch also preserves history that existed before the call.
        val reducer = RecognitionReducer()
        val before = reducer.accept("[$first]").single()
        assertFailsWith<EventProtocolException> { reducer.accept("[$first,${malformed.first()}]") }
        assertEquals("valid", before.text)
        val after = reducer.accept("[$first]").single()
        assertEquals(2L, after.revision)
        assertEquals("valid valid", after.text)
    }

    @Test fun strictJsonAllowsEscapedControlsAndValidUnknownStructure() {
        val reducer = RecognitionReducer()
        val raw = """ [
            {"type":"commit","words":[{"text":"a\tb\nc\u0000d\"\\\/","start":0e0,"end":1.0E+0,
              "future":{"array":[true,false,null,-0,0.125,1e-2,-9E+1,{"escaped":"\r\f\b"}]}}]}
        ] """
        val snapshot = reducer.accept(raw).single()
        assertEquals("a\tb\nc\u0000d\"\\/", snapshot.text)
        assertEquals(1.seconds, snapshot.confirmed.single().end)
        assertEquals(1L, snapshot.revision)
    }

    @Test fun sizeEventUnitTextAndDepthLimits() {
        assertFailsWith<EventProtocolException> { NativeEventParser(EventLimits(jsonChars=2)).parse("[ ]") }
        assertFailsWith<EventProtocolException> { NativeEventParser(EventLimits(events=1)).parse("""[{"type":"eou","at":0,"p":0},{"type":"eou","at":0,"p":0}]""") }
        val raw = """[{"type":"commit","words":[{"text":"ab","start":0,"end":1},{"text":"c","start":1,"end":2}]}]"""
        assertFailsWith<EventProtocolException> { NativeEventParser(EventLimits(units=1)).parse(raw) }
        assertFailsWith<EventProtocolException> { NativeEventParser(EventLimits(textChars=1)).parse(raw) }
        assertFailsWith<EventProtocolException> { NativeEventParser(EventLimits(depth=2)).parse(raw) }
    }
}
