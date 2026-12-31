package io.github.ictimon.tinyasr.internal.events

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class EventProtocolException(message: String) : IllegalArgumentException(message)

internal data class TimedUnit(
    val text: String,
    val start: Duration,
    val end: Duration,
    val joinPrevious: Boolean,
)

internal data class Eou(val at: Duration, val probability: Float)

internal sealed interface NativeEvent {
    data class Commit(val units: List<TimedUnit>) : NativeEvent
    data class Partial(val open: List<TimedUnit>, val tail: List<TimedUnit>) : NativeEvent
    data class Replace(val units: List<TimedUnit>) : NativeEvent
    data class End(val notification: Eou) : NativeEvent
}

/** Bounds for one native return, not recording length or a transport queue. */
internal data class EventLimits(
    val jsonChars: Int = 4 * 1024 * 1024,
    val events: Int = 1024,
    val units: Int = 65536,
    val textChars: Int = 1024 * 1024,
    val depth: Int = 64,
) {
    init { require(jsonChars > 0 && events > 0 && units > 0 && textChars > 0 && depth in 1..128) }
}

/** Strict wire types. Unknown fields are ignored, unknown event kinds fail closed. */
internal class NativeEventParser(private val limits: EventLimits = EventLimits()) {
    private fun parseArray(raw: String): JsonArray {
        if (raw.length > limits.jsonChars) fail("event JSON exceeds size limit")
        StrictJsonSyntax(raw, limits.depth).validate()
        val root = try { Json.parseToJsonElement(raw) }
        catch (_: SerializationException) { fail("invalid event JSON") }
        return root as? JsonArray ?: fail("expected JSON array")
    }

    // C file_next returns timed-unit arrays, not live event envelopes.
    fun parseFileUnits(raw: String): List<TimedUnit> =
        UnitBudget().parseUnits(parseArray(raw))

    private inner class UnitBudget {
        private var units = 0
        private var textChars = 0
        fun parseUnits(value: JsonElement?): List<TimedUnit> {
            val arr = value as? JsonArray ?: fail("expected timed unit array")
            if (arr.size > limits.units - units) fail("too many timed units")
            units += arr.size
            return arr.map { item ->
                val obj = item as? JsonObject ?: fail("expected timed unit object")
                val text = obj.string("text")
                if (text.length > limits.textChars - textChars) fail("timed text exceeds limit")
                textChars += text.length
                val startSeconds = obj.number("start")
                val endSeconds = obj.number("end")
                if (endSeconds < startSeconds) fail("negative timed unit interval")
                val start = obj.time("start")
                val end = obj.time("end")
                val join = obj["join"]?.let { v ->
                    val p = v as? JsonPrimitive ?: fail("invalid join flag")
                    if (p.isString) fail("invalid join flag")
                    p.booleanOrNull ?: fail("invalid join flag")
                } ?: false
                TimedUnit(text, start, end, join)
            }
        }
    }

    fun parse(raw: String): List<NativeEvent> {
        val events = parseArray(raw)
        if (events.size > limits.events) fail("too many events")
        val budget = UnitBudget()
        // Validate the entire batch before the reducer sees any event.
        return events.map { value ->
            val obj = value as? JsonObject ?: fail("expected event object")
            when (obj.string("type")) {
                "commit" -> NativeEvent.Commit(budget.parseUnits(obj["words"]))
                "replace" -> NativeEvent.Replace(budget.parseUnits(obj["words"]))
                "partial" -> NativeEvent.Partial(budget.parseUnits(obj["open"]), budget.parseUnits(obj["tail"]))
                "eou" -> {
                    val p = obj.number("p")
                    if (p !in 0.0..1.0) fail("invalid EOU probability")
                    NativeEvent.End(Eou(obj.time("at"), p.toFloat()))
                }
                else -> fail("unknown native event kind")
            }
        }
    }
    private fun JsonObject.string(name: String): String {
        val v = this[name] as? JsonPrimitive ?: fail("missing string: $name")
        if (!v.isString) fail("expected string: $name")
        return v.content
    }
    private fun JsonObject.number(name: String): Double {
        val v = this[name] as? JsonPrimitive ?: fail("missing number: $name")
        if (v.isString) fail("expected number: $name")
        return v.doubleOrNull?.takeIf { it.isFinite() } ?: fail("invalid number: $name")
    }
    private fun JsonObject.time(name: String): Duration {
        val value = number(name)
        if (value < 0) fail("negative time: $name")
        return value.seconds.takeIf { it.isFinite() } ?: fail("time out of range")
    }
    private fun fail(message: String): Nothing = throw EventProtocolException(message)
}


/**
 * kotlinx.serialization's tree reader accepts some malformed lexical tokens
 * even in strict mode. Validate the RFC 8259 grammar before constructing
 * the tree, including ignored fields. One bounded pass, no token regex,
 * recursive calls limited by a hard container-depth ceiling.
 */
private class StrictJsonSyntax(private val input: String, private val maxDepth: Int) {
    private var pos = 0

    fun validate() {
        whitespace()
        value(0)
        whitespace()
        if (pos != input.length) invalid()
    }

    private fun value(depth: Int) {
        whitespace()
        when (peek()) {
            '{' -> obj(depth + 1)
            '[' -> array(depth + 1)
            '"' -> string()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            '-', in '0'..'9' -> number()
            else -> invalid()
        }
    }

    private fun obj(depth: Int) {
        checkDepth(depth)
        expect('{')
        whitespace()
        if (take('}')) return
        val keys = mutableSetOf<String>()
        while (true) {
            whitespace()
            val start = pos
            string()
            // String grammar already checked; decode just the key to detect
            // duplicate escaped spellings, before the tree reader loses them.
            val key = try {
                (Json.parseToJsonElement(input.substring(start, pos)) as JsonPrimitive).content
            } catch (_: SerializationException) { invalid() }
            if (!keys.add(key)) invalid("duplicate object key")
            whitespace()
            expect(':')
            value(depth)
            whitespace()
            if (take('}')) return
            expect(',')
        }
    }

    private fun array(depth: Int) {
        checkDepth(depth)
        expect('[')
        whitespace()
        if (take(']')) return
        while (true) {
            value(depth)
            whitespace()
            if (take(']')) return
            expect(',')
        }
    }

    private fun string() {
        expect('"')
        while (pos < input.length) {
            when (input[pos++]) {
                '"' -> return
                '\\' -> {
                    when (next()) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                        'u' -> repeat(4) {
                            val hex = next()
                            if (hex !in '0'..'9' && hex !in 'a'..'f' && hex !in 'A'..'F') invalid()
                        }
                        else -> invalid()
                    }
                }
                in '\u0000'..'\u001F' -> invalid("unescaped control in string")
                else -> Unit
            }
        }
        invalid("unterminated string")
    }

    private fun number() {
        take('-')
        when (peek()) {
            '0' -> { pos++; if (peek() in '0'..'9') invalid("leading zero") }
            in '1'..'9' -> digits()
            else -> invalid()
        }
        if (take('.')) digits()
        if (take('e') || take('E')) {
            if (!take('+')) take('-')
            digits()
        }
    }

    private fun digits() {
        if (peek() !in '0'..'9') invalid("expected digit")
        while (peek() in '0'..'9') pos++
    }

    private fun literal(word: String) {
        if (!input.startsWith(word, pos)) invalid()
        pos += word.length
    }

    private fun whitespace() {
        while (peek() == ' ' || peek() == '\t' || peek() == '\r' || peek() == '\n') pos++
    }

    private fun checkDepth(depth: Int) {
        if (depth > maxDepth) invalid("event nesting exceeds limit")
    }

    // NUL is not a legal token or whitespace; it also safely marks EOF.
    private fun peek(): Char = input.getOrNull(pos) ?: '\u0000'
    private fun next(): Char = input.getOrNull(pos++) ?: invalid()
    private fun take(expected: Char): Boolean {
        if (pos >= input.length || input[pos] != expected) return false
        pos++
        return true
    }
    private fun expect(expected: Char) { if (!take(expected)) invalid() }
    private fun invalid(message: String = "invalid JSON syntax"): Nothing =
        throw EventProtocolException(message)
}
